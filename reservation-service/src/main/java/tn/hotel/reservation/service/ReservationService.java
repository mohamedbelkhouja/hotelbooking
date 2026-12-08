package tn.hotel.reservation.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tn.hotel.reservation.client.RoomGrpcClient;
import tn.hotel.reservation.client.RoomMapper;
import tn.hotel.reservation.dto.*;
import tn.hotel.reservation.entity.ReservationEntity;
import tn.hotel.reservation.events.EventPublisher;
import tn.hotel.reservation.events.EventTypes;
import tn.hotel.reservation.exception.BadRequestException;
import tn.hotel.reservation.exception.ConflictException;
import tn.hotel.reservation.exception.ResourceNotFoundException;
import tn.hotel.reservation.invoicing.InvoicingService;
import tn.hotel.reservation.repository.ClientRepository;
import tn.hotel.reservation.repository.ReservationRepository;
import tn.hotel.room.v1.CheckAvailabilityResponse;
import tn.hotel.room.v1.ReserveRoomResponse;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

@Slf4j
@Service
public class ReservationService {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();

    private final ReservationRepository reservationRepository;
    private final ClientRepository clientRepository;
    private final RoomGrpcClient roomGrpcClient;
    private final InvoicingService invoicingService;
    private final EventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;

    public ReservationService(ReservationRepository reservationRepository,
                              ClientRepository clientRepository,
                              RoomGrpcClient roomGrpcClient,
                              InvoicingService invoicingService,
                              EventPublisher eventPublisher,
                              PlatformTransactionManager transactionManager) {
        this.reservationRepository = reservationRepository;
        this.clientRepository = clientRepository;
        this.roomGrpcClient = roomGrpcClient;
        this.invoicingService = invoicingService;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Transactional
    public ReservationDto createReservation(ReservationInputDto input) {
        validateDates(input);

        if (!clientRepository.existsById(input.getClientId())) {
            throw new ResourceNotFoundException("Client not found with ID: " + input.getClientId());
        }

        // Pré-vérification gRPC CheckAvailability (deadline + retry) : refus rapide et motif clair
        CheckAvailabilityResponse availability = roomGrpcClient.checkAvailability(
                input.getRoomId(), input.getCheckIn(), input.getCheckOut());
        if (!availability.getAvailable()) {
            throw new ConflictException("Room is not available for requested period: " +
                    (availability.getReason().isEmpty() ? "already booked" : availability.getReason()));
        }

        UUID id = UUID.randomUUID();
        // Blocage atomique de la chambre ; le devis renvoyé (calculé sous verrou) est figé dans la réservation
        ReserveRoomResponse reserved = blockRoom(id, input);
        releaseRoomIfRolledBack(id);

        ReservationEntity entity = ReservationEntity.builder()
                .id(id)
                .clientId(input.getClientId())
                .roomId(input.getRoomId())
                .checkIn(input.getCheckIn())
                .checkOut(input.getCheckOut())
                .status(ReservationStatus.CREEE.name())
                .invoiceStatus(InvoiceStatus.EN_ATTENTE.name())
                .createdAt(LocalDateTime.now())
                .build();
        applyPrice(entity, reserved);

        ReservationEntity saved = reservationRepository.save(entity);
        eventPublisher.publishReservation(EventTypes.RESERVATION_CREATED, saved);
        log.info("Created reservation {} for client {} at {} /night (base {})",
                saved.getId(), saved.getClientId(), saved.getPricePerNight(), saved.getBasePricePerNight());
        return toReservationDto(saved);
    }

    @Transactional(readOnly = true)
    public ReservationDto getReservation(UUID reservationId) {
        return reservationRepository.findById(reservationId)
                .map(ReservationService::toReservationDto)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found with ID: " + reservationId));
    }

    @Transactional(readOnly = true)
    public List<ReservationDto> recentReservations(int limit) {
        int size = Math.max(1, Math.min(limit, 50));
        return reservationRepository.findAll(PageRequest.of(0, size, Sort.by(Sort.Direction.DESC, "createdAt")))
                .stream().map(ReservationService::toReservationDto).toList();
    }

    @Transactional
    public ReservationDto updateReservation(UUID reservationId, ReservationInputDto input) {
        validateDates(input);

        ReservationEntity reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found with ID: " + reservationId));

        // Une réservation confirmée n'est jamais modifiée : son prix ne peut donc pas changer rétroactivement
        if (!ReservationStatus.CREEE.name().equals(reservation.getStatus())) {
            throw new ConflictException("Reservation can only be modified when in status CREEE. Current status: " + reservation.getStatus());
        }

        if (!clientRepository.existsById(input.getClientId())) {
            throw new ResourceNotFoundException("Client not found with ID: " + input.getClientId());
        }

        // Déplace le blocage (même reservationId) vers la nouvelle période / chambre.
        // On n'utilise pas CheckAvailability ici : il verrait le blocage actuel de cette même
        // réservation comme un conflit (ex. prolongation du séjour). ReserveRoom l'exclut.
        // Le prix est recalculé, ce qui est permis tant que la réservation n'est pas confirmée.
        ReserveRoomResponse reserved = blockRoom(reservation.getId(), input);

        reservation.setClientId(input.getClientId());
        reservation.setRoomId(input.getRoomId());
        reservation.setCheckIn(input.getCheckIn());
        reservation.setCheckOut(input.getCheckOut());
        applyPrice(reservation, reserved);

        ReservationEntity updated = reservationRepository.save(reservation);
        eventPublisher.publishReservation(EventTypes.RESERVATION_UPDATED, updated);
        log.info("Updated reservation {}", updated.getId());
        return toReservationDto(updated);
    }

    @Transactional
    public ReservationDto cancelReservation(UUID reservationId) {
        ReservationEntity reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found with ID: " + reservationId));

        String currentStatus = reservation.getStatus();
        // Permitted transitions: CREEE -> ANNULEE or CONFIRMEE -> ANNULEE
        if (!ReservationStatus.CREEE.name().equals(currentStatus) &&
                !ReservationStatus.CONFIRMEE.name().equals(currentStatus)) {
            throw new ConflictException("Cannot cancel reservation in status: " + currentStatus);
        }

        // Libère la chambre côté room-service. Si room-service est indisponible,
        // l'annulation échoue (503) plutôt que de laisser la chambre bloquée à tort.
        roomGrpcClient.releaseRoom(reservation.getId().toString());

        reservation.setStatus(ReservationStatus.ANNULEE.name());
        ReservationEntity updated = reservationRepository.save(reservation);
        // Événement Kafka : la liste d'attente et le dashboard réagissent à l'annulation
        eventPublisher.publishReservation(EventTypes.RESERVATION_CANCELLED, updated);
        log.info("Cancelled reservation {}", updated.getId());
        return toReservationDto(updated);
    }

    /**
     * Confirmation en deux temps :
     * 1) transaction : statut CONFIRMEE + demande de facturation EN_ATTENTE persistée + événement ;
     * 2) après validation, tentative immédiate de facturation SOAP (circuit breaker).
     * Si billing-service est en panne, la demande reste EN_ATTENTE et sera rejouée automatiquement.
     */
    public ReservationDto confirmReservation(UUID reservationId) {
        transactionTemplate.executeWithoutResult(tx -> {
            ReservationEntity reservation = reservationRepository.findById(reservationId)
                    .orElseThrow(() -> new ResourceNotFoundException("Reservation not found with ID: " + reservationId));

            // Permitted transitions: CREEE -> CONFIRMEE only
            if (!ReservationStatus.CREEE.name().equals(reservation.getStatus())) {
                throw new ConflictException("Only reservations in status CREEE can be confirmed. Current status: " + reservation.getStatus());
            }

            reservation.setStatus(ReservationStatus.CONFIRMEE.name());
            reservation.setInvoiceStatus(InvoiceStatus.EN_ATTENTE.name());
            reservationRepository.save(reservation);
            invoicingService.registerRequest(reservation);
            eventPublisher.publishReservation(EventTypes.RESERVATION_CONFIRMED, reservation);
        });

        invoicingService.attempt(reservationId);

        ReservationDto confirmed = getReservation(reservationId);
        log.info("Confirmed reservation {} with invoiceStatus {}", reservationId, confirmed.getInvoiceStatus());
        return confirmed;
    }

    /** Bloque la chambre via gRPC ReserveRoom ; renvoie le devis figé, ou lève 409 si refusé. */
    private ReserveRoomResponse blockRoom(UUID reservationId, ReservationInputDto input) {
        ReserveRoomResponse reserved = roomGrpcClient.reserveRoom(
                reservationId.toString(), input.getRoomId(), input.getCheckIn(), input.getCheckOut());
        if (!reserved.getReserved()) {
            throw new ConflictException("Room is not available for requested period: " +
                    (reserved.getReason().isEmpty() ? "already booked" : reserved.getReason()));
        }
        return reserved;
    }

    /** Si la transaction de création échoue après le blocage, la chambre est libérée (pas de blocage orphelin). */
    private void releaseRoomIfRolledBack(UUID reservationId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    try {
                        roomGrpcClient.releaseRoom(reservationId.toString());
                        log.warn("Creation of reservation {} rolled back: room hold released", reservationId);
                    } catch (Exception e) {
                        log.error("Could not release room hold {} after rollback: {}", reservationId, e.getMessage());
                    }
                }
            }
        });
    }

    /** Fige le prix du devis dans la réservation (prix initial, prix ajusté, raisons). */
    public static void applyPrice(ReservationEntity reservation, ReserveRoomResponse reserved) {
        PricingDto pricing = RoomMapper.toPricingDto(reserved.getQuote());
        BigDecimal pricePerNight = BigDecimal.valueOf(reserved.getPricePerNight()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal basePricePerNight = pricing != null
                ? BigDecimal.valueOf(pricing.getBasePricePerNight()).setScale(2, RoundingMode.HALF_UP)
                : pricePerNight;
        long nights = ChronoUnit.DAYS.between(reservation.getCheckIn(), reservation.getCheckOut());

        reservation.setPricePerNight(pricePerNight);
        reservation.setBasePricePerNight(basePricePerNight);
        reservation.setTotalPrice(pricePerNight.multiply(BigDecimal.valueOf(nights)).setScale(2, RoundingMode.HALF_UP));
        reservation.setPricingDetails(writePricing(pricing));
        reservation.setPricedAt(LocalDateTime.now());
    }

    private void validateDates(ReservationInputDto input) {
        if (input.getCheckIn() == null || input.getCheckOut() == null) {
            throw new BadRequestException("checkIn and checkOut dates are required");
        }
        if (!input.getCheckOut().isAfter(input.getCheckIn())) {
            throw new BadRequestException("checkOut date must be strictly after checkIn date");
        }
    }

    public static String writePricing(PricingDto pricing) {
        if (pricing == null) {
            return null;
        }
        try {
            return JSON.writeValueAsString(pricing);
        } catch (Exception e) {
            return null;
        }
    }

    public static PricingDto readPricing(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return JSON.readValue(json, PricingDto.class);
        } catch (Exception e) {
            return null;
        }
    }

    /** Prix par nuit figé ; pour les réservations antérieures à la tarification dynamique, déduit du total. */
    public static BigDecimal fixedPricePerNight(ReservationEntity r) {
        if (r.getPricePerNight() != null) {
            return r.getPricePerNight();
        }
        long nights = Math.max(1, ChronoUnit.DAYS.between(r.getCheckIn(), r.getCheckOut()));
        return r.getTotalPrice().divide(BigDecimal.valueOf(nights), 2, RoundingMode.HALF_UP);
    }

    public static ReservationDto toReservationDto(ReservationEntity entity) {
        return ReservationDto.builder()
                .id(entity.getId())
                .clientId(entity.getClientId())
                .roomId(entity.getRoomId())
                .checkIn(entity.getCheckIn())
                .checkOut(entity.getCheckOut())
                .status(ReservationStatus.valueOf(entity.getStatus()))
                .totalPrice(entity.getTotalPrice() != null ? entity.getTotalPrice().doubleValue() : null)
                .basePricePerNight(entity.getBasePricePerNight() != null ? entity.getBasePricePerNight().doubleValue() : null)
                .pricePerNight(entity.getPricePerNight() != null ? entity.getPricePerNight().doubleValue() : null)
                .pricing(readPricing(entity.getPricingDetails()))
                .invoiceStatus(InvoiceStatus.valueOf(entity.getInvoiceStatus()))
                .createdAt(entity.getCreatedAt())
                .build();
    }
}

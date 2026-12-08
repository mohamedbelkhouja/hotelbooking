package tn.hotel.reservation.waitlist;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tn.hotel.reservation.client.RoomGrpcClient;
import tn.hotel.reservation.dto.*;
import tn.hotel.reservation.entity.ClientEntity;
import tn.hotel.reservation.entity.ReservationEntity;
import tn.hotel.reservation.events.EventPublisher;
import tn.hotel.reservation.events.EventTypes;
import tn.hotel.reservation.exception.BadRequestException;
import tn.hotel.reservation.exception.ConflictException;
import tn.hotel.reservation.exception.ResourceNotFoundException;
import tn.hotel.reservation.repository.ClientRepository;
import tn.hotel.reservation.repository.ReservationRepository;
import tn.hotel.reservation.service.LoyaltyService;
import tn.hotel.reservation.service.ReservationService;
import tn.hotel.room.v1.ReserveRoomResponse;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Liste d'attente intelligente (innovation 2).
 *
 * <p>Priorité : niveau de fidélité (OR > ARGENT > BRONZE), puis ancienneté d'inscription.
 * Une proposition bloque réellement la chambre dans room-service (identifiant = id de la proposition),
 * ce qui garantit la cohérence : personne d'autre ne peut prendre la chambre pendant le délai de réponse,
 * et l'acceptation crée la réservation de même identifiant sans nouvelle course.</p>
 */
@Slf4j
@Service
public class WaitlistService {

    public static final String PRIORITY_RULE =
            "Priorité : niveau de fidélité (OR > ARGENT > BRONZE), puis date d'inscription la plus ancienne";

    private static final Set<String> ACTIVE_ENTRY = Set.of(
            WaitlistEntryEntity.EN_ATTENTE, WaitlistEntryEntity.PROPOSITION_ENVOYEE);

    private final WaitlistEntryRepository entryRepository;
    private final WaitlistOfferRepository offerRepository;
    private final ClientRepository clientRepository;
    private final ReservationRepository reservationRepository;
    private final RoomGrpcClient roomGrpcClient;
    private final LoyaltyService loyaltyService;
    private final EventPublisher eventPublisher;
    private final WaitlistNotifier notifier;
    private final Duration offerTtl;

    public WaitlistService(WaitlistEntryRepository entryRepository,
                           WaitlistOfferRepository offerRepository,
                           ClientRepository clientRepository,
                           ReservationRepository reservationRepository,
                           RoomGrpcClient roomGrpcClient,
                           LoyaltyService loyaltyService,
                           EventPublisher eventPublisher,
                           WaitlistNotifier notifier,
                           @Value("${waitlist.offer-ttl-seconds:900}") long offerTtlSeconds) {
        this.entryRepository = entryRepository;
        this.offerRepository = offerRepository;
        this.clientRepository = clientRepository;
        this.reservationRepository = reservationRepository;
        this.roomGrpcClient = roomGrpcClient;
        this.loyaltyService = loyaltyService;
        this.eventPublisher = eventPublisher;
        this.notifier = notifier;
        this.offerTtl = Duration.ofSeconds(offerTtlSeconds);
    }

    // ------------------------------------------------------------------ inscription

    @Transactional
    public WaitlistEntryDto join(WaitlistJoinDto input) {
        if (!input.getCheckOut().isAfter(input.getCheckIn())) {
            throw new BadRequestException("checkOut date must be strictly after checkIn date");
        }
        if (input.getCheckIn().isBefore(LocalDate.now())) {
            throw new BadRequestException("checkIn date must not be in the past");
        }
        ClientEntity client = clientRepository.findById(input.getClientId())
                .orElseThrow(() -> new ResourceNotFoundException("Client not found with ID: " + input.getClientId()));

        // La liste d'attente n'a de sens que s'il n'existe aucune disponibilité
        List<RoomDto> available = roomGrpcClient.streamAvailableRooms(
                input.getCheckIn(), input.getCheckOut(), input.getRoomType(), input.getMinCapacity());
        if (!available.isEmpty()) {
            throw new ConflictException(available.size() + " chambre(s) disponible(s) pour cette période "
                    + "(ex. " + available.get(0).getId() + " à " + available.get(0).getPricePerNight()
                    + " €/nuit) : réservez directement au lieu de rejoindre la liste d'attente");
        }
        if (entryRepository.existsActiveForStay(
                client.getId(), input.getCheckIn(), input.getCheckOut(), ACTIVE_ENTRY)) {
            throw new ConflictException("Ce client est déjà inscrit en liste d'attente pour ces dates");
        }

        LocalDateTime now = LocalDateTime.now();
        WaitlistEntryEntity entry = entryRepository.save(WaitlistEntryEntity.builder()
                .id(UUID.randomUUID())
                .clientId(client.getId())
                .roomType(input.getRoomType() != null ? input.getRoomType().name() : null)
                .minCapacity(input.getMinCapacity())
                .checkIn(input.getCheckIn())
                .checkOut(input.getCheckOut())
                .contactEmail(input.getContactEmail() != null ? input.getContactEmail() : client.getEmail())
                .contactPhone(input.getContactPhone() != null ? input.getContactPhone() : client.getPhone())
                .status(WaitlistEntryEntity.EN_ATTENTE)
                .createdAt(now)
                .updatedAt(now)
                .build());

        Map<String, Object> data = entryData(entry);
        eventPublisher.publish(EventTypes.WAITLIST_JOINED, entry.getId().toString(), data);
        log.info("Client {} joined the waitlist ({} -> {}, type {})", client.getId(), entry.getCheckIn(),
                entry.getCheckOut(), entry.getRoomType());
        return toDto(entry);
    }

    @Transactional(readOnly = true)
    public WaitlistEntryDto get(UUID entryId) {
        return toDto(entryRepository.findById(entryId)
                .orElseThrow(() -> new ResourceNotFoundException("Waitlist entry not found with ID: " + entryId)));
    }

    @Transactional(readOnly = true)
    public List<WaitlistEntryDto> listByClient(UUID clientId) {
        if (!clientRepository.existsById(clientId)) {
            throw new ResourceNotFoundException("Client not found with ID: " + clientId);
        }
        return entryRepository.findByClientIdOrderByCreatedAtDesc(clientId).stream().map(this::toDto).toList();
    }

    /** Inscriptions actives, dans l'ordre de priorité. */
    @Transactional(readOnly = true)
    public List<WaitlistEntryDto> listActive() {
        return prioritize(entryRepository.findByStatusIn(ACTIVE_ENTRY)).stream().map(this::toDto).toList();
    }

    @Transactional
    public WaitlistEntryDto cancel(UUID entryId) {
        WaitlistEntryEntity entry = entryRepository.findById(entryId)
                .orElseThrow(() -> new ResourceNotFoundException("Waitlist entry not found with ID: " + entryId));
        if (WaitlistEntryEntity.PROPOSITION_ENVOYEE.equals(entry.getStatus())) {
            offerRepository.findFirstByEntryIdAndStatus(entryId, WaitlistOfferEntity.ENVOYEE)
                    .flatMap(o -> offerRepository.findByIdForUpdate(o.getId()))
                    .ifPresent(offer -> closeOffer(offer, entry, WaitlistOfferEntity.ANNULEE,
                            WaitlistEntryEntity.ANNULEE, EventTypes.WAITLIST_OFFER_CANCELLED));
        } else if (WaitlistEntryEntity.EN_ATTENTE.equals(entry.getStatus())) {
            entry.setStatus(WaitlistEntryEntity.ANNULEE);
            entry.setUpdatedAt(LocalDateTime.now());
        } else {
            throw new ConflictException("Waitlist entry is already closed: " + entry.getStatus());
        }
        return toDto(entryRepository.save(entry));
    }

    // ------------------------------------------------------------------ proposition (consommateur Kafka)

    /**
     * Une chambre a été libérée sur [checkIn, checkOut[ : on cherche, par ordre de priorité, le premier client
     * compatible (dates qui chevauchent, catégorie et capacité disponibles) et on lui fait UNE proposition.
     * Doit être appelée dans la transaction qui marque l'événement comme traité.
     *
     * @return la proposition créée, ou null si aucun client compatible
     */
    @Transactional
    public WaitlistOfferEntity offerFreedSlot(String freedRoomId, LocalDate freedCheckIn, LocalDate freedCheckOut,
                                              UUID triggerEventId) {
        LocalDate today = LocalDate.now();
        List<WaitlistEntryEntity> candidates = prioritize(entryRepository.findWaitingOverlapping(freedCheckIn, freedCheckOut))
                .stream().filter(e -> !e.getCheckIn().isBefore(today)).toList();
        if (candidates.isEmpty()) {
            log.info("Room {} freed ({} -> {}): no compatible client on the waitlist", freedRoomId, freedCheckIn, freedCheckOut);
            return null;
        }

        for (WaitlistEntryEntity entry : candidates) {
            List<RoomDto> rooms = roomGrpcClient.streamAvailableRooms(entry.getCheckIn(), entry.getCheckOut(),
                    entry.getRoomType() != null ? RoomType.valueOf(entry.getRoomType()) : null, entry.getMinCapacity());
            if (rooms.isEmpty()) {
                continue; // période ou catégorie du client toujours indisponible : client suivant
            }
            // On propose en priorité la chambre libérée si elle convient au client
            RoomDto room = rooms.stream().filter(r -> r.getId().equals(freedRoomId)).findFirst().orElse(rooms.get(0));

            UUID offerId = UUID.randomUUID();
            ReserveRoomResponse hold = roomGrpcClient.reserveRoom(offerId.toString(), room.getId(),
                    entry.getCheckIn(), entry.getCheckOut());
            if (!hold.getReserved()) {
                continue; // prise entre-temps : client suivant
            }
            releaseHoldIfRolledBack(offerId);

            WaitlistOfferEntity offer = createOffer(offerId, entry, room.getId(), hold, triggerEventId);
            log.info("Waitlist offer {} sent to client {} (room {}, {} -> {}, expires {})", offer.getId(),
                    entry.getClientId(), offer.getRoomId(), offer.getCheckIn(), offer.getCheckOut(), offer.getExpiresAt());
            return offer;
        }
        log.info("Room {} freed: {} waiting client(s) but none compatible with current availability", freedRoomId,
                candidates.size());
        return null;
    }

    private WaitlistOfferEntity createOffer(UUID offerId, WaitlistEntryEntity entry, String roomId,
                                            ReserveRoomResponse hold, UUID triggerEventId) {
        PricingDto pricing = tn.hotel.reservation.client.RoomMapper.toPricingDto(hold.getQuote());
        LocalDateTime now = LocalDateTime.now();
        WaitlistOfferEntity offer = offerRepository.save(WaitlistOfferEntity.builder()
                .id(offerId)
                .entryId(entry.getId())
                .roomId(roomId)
                .checkIn(entry.getCheckIn())
                .checkOut(entry.getCheckOut())
                .basePricePerNight(scale(pricing != null ? pricing.getBasePricePerNight() : hold.getPricePerNight()))
                .pricePerNight(scale(hold.getPricePerNight()))
                .pricingDetails(ReservationService.writePricing(pricing))
                .status(WaitlistOfferEntity.ENVOYEE)
                .triggerEventId(triggerEventId)
                .expiresAt(now.plus(offerTtl))
                .createdAt(now)
                .build());

        entry.setStatus(WaitlistEntryEntity.PROPOSITION_ENVOYEE);
        entry.setUpdatedAt(now);
        entryRepository.save(entry);

        eventPublisher.publish(EventTypes.WAITLIST_OFFER_CREATED, roomId, offerData(offer, entry));
        notifier.notifyOffer(entry, offer);
        return offer;
    }

    // ------------------------------------------------------------------ réponse du client

    @Transactional
    public ReservationDto accept(UUID offerId) {
        WaitlistOfferEntity offer = lockOffer(offerId);
        if (!WaitlistOfferEntity.ENVOYEE.equals(offer.getStatus())) {
            throw new ConflictException("Offer is not open anymore: " + offer.getStatus());
        }
        if (offer.getExpiresAt().isBefore(LocalDateTime.now())) {
            throw new ConflictException("Offer expired at " + offer.getExpiresAt());
        }
        WaitlistEntryEntity entry = entryRepository.findById(offer.getEntryId()).orElseThrow();

        // Confirme le blocage (idempotent : même identifiant) avant de créer la réservation
        ReserveRoomResponse hold = roomGrpcClient.reserveRoom(offer.getId().toString(), offer.getRoomId(),
                offer.getCheckIn(), offer.getCheckOut());
        if (!hold.getReserved()) {
            throw new ConflictException("Room is not held anymore: " + hold.getReason());
        }

        long nights = ChronoUnit.DAYS.between(offer.getCheckIn(), offer.getCheckOut());
        LocalDateTime now = LocalDateTime.now();
        // Le prix proposé est celui de la proposition : il est figé, comme pour une réservation directe
        ReservationEntity reservation = reservationRepository.save(ReservationEntity.builder()
                .id(offer.getId())
                .clientId(entry.getClientId())
                .roomId(offer.getRoomId())
                .checkIn(offer.getCheckIn())
                .checkOut(offer.getCheckOut())
                .status(ReservationStatus.CREEE.name())
                .basePricePerNight(offer.getBasePricePerNight())
                .pricePerNight(offer.getPricePerNight())
                .totalPrice(offer.getPricePerNight().multiply(BigDecimal.valueOf(nights)).setScale(2, RoundingMode.HALF_UP))
                .pricingDetails(offer.getPricingDetails())
                .pricedAt(offer.getCreatedAt())
                .invoiceStatus(InvoiceStatus.EN_ATTENTE.name())
                .createdAt(now)
                .build());

        offer.setStatus(WaitlistOfferEntity.ACCEPTEE);
        offer.setRespondedAt(now);
        offerRepository.save(offer);
        entry.setStatus(WaitlistEntryEntity.CONVERTIE);
        entry.setUpdatedAt(now);
        entryRepository.save(entry);

        eventPublisher.publish(EventTypes.WAITLIST_OFFER_ACCEPTED, offer.getRoomId(), offerData(offer, entry));
        eventPublisher.publishReservation(EventTypes.RESERVATION_CREATED, reservation);
        log.info("Waitlist offer {} accepted: reservation {} created", offer.getId(), reservation.getId());
        return ReservationService.toReservationDto(reservation);
    }

    @Transactional
    public WaitlistOfferDto decline(UUID offerId) {
        WaitlistOfferEntity offer = lockOffer(offerId);
        if (!WaitlistOfferEntity.ENVOYEE.equals(offer.getStatus())) {
            throw new ConflictException("Offer is not open anymore: " + offer.getStatus());
        }
        WaitlistEntryEntity entry = entryRepository.findById(offer.getEntryId()).orElseThrow();
        closeOffer(offer, entry, WaitlistOfferEntity.REFUSEE, WaitlistEntryEntity.REFUSEE, EventTypes.WAITLIST_OFFER_DECLINED);
        return toOfferDto(offer);
    }

    /** Expiration d'une proposition sans réponse (tâche planifiée). La chambre est proposée au client suivant. */
    @Transactional
    public boolean expire(UUID offerId) {
        WaitlistOfferEntity offer = lockOffer(offerId);
        if (!WaitlistOfferEntity.ENVOYEE.equals(offer.getStatus()) || offer.getExpiresAt().isAfter(LocalDateTime.now())) {
            return false; // acceptée / refusée entre-temps
        }
        WaitlistEntryEntity entry = entryRepository.findById(offer.getEntryId()).orElseThrow();
        closeOffer(offer, entry, WaitlistOfferEntity.EXPIREE, WaitlistEntryEntity.EXPIREE, EventTypes.WAITLIST_OFFER_EXPIRED);
        log.info("Waitlist offer {} expired without answer: room {} released for the next client", offerId, offer.getRoomId());
        return true;
    }

    /**
     * Clôt une proposition ouverte : libère la chambre et publie un événement « chambre libérée »,
     * que le consommateur Kafka transforme en proposition au client suivant.
     */
    private void closeOffer(WaitlistOfferEntity offer, WaitlistEntryEntity entry, String offerStatus,
                            String entryStatus, String eventType) {
        roomGrpcClient.releaseRoom(offer.getId().toString());
        LocalDateTime now = LocalDateTime.now();
        offer.setStatus(offerStatus);
        offer.setRespondedAt(now);
        offerRepository.save(offer);
        entry.setStatus(entryStatus);
        entry.setUpdatedAt(now);
        entryRepository.save(entry);
        eventPublisher.publish(eventType, offer.getRoomId(), offerData(offer, entry));
    }

    private WaitlistOfferEntity lockOffer(UUID offerId) {
        return offerRepository.findByIdForUpdate(offerId)
                .orElseThrow(() -> new ResourceNotFoundException("Waitlist offer not found with ID: " + offerId));
    }

    private void releaseHoldIfRolledBack(UUID offerId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_ROLLED_BACK) {
                    try {
                        roomGrpcClient.releaseRoom(offerId.toString());
                    } catch (Exception e) {
                        log.error("Could not release hold of rolled-back offer {}: {}", offerId, e.getMessage());
                    }
                }
            }
        });
    }

    // ------------------------------------------------------------------ priorité

    /** Trie par priorité : fidélité décroissante, puis inscription la plus ancienne. */
    List<WaitlistEntryEntity> prioritize(List<WaitlistEntryEntity> entries) {
        Map<UUID, LoyaltyService.Loyalty> loyalty = new HashMap<>();
        entries.forEach(e -> loyalty.computeIfAbsent(e.getClientId(), loyaltyService::of));
        return entries.stream().sorted(priorityOrder(e -> loyalty.get(e.getClientId()).rank())).toList();
    }

    static Comparator<WaitlistEntryEntity> priorityOrder(java.util.function.ToIntFunction<WaitlistEntryEntity> loyaltyRank) {
        return Comparator.comparingInt(loyaltyRank).reversed()
                .thenComparing(WaitlistEntryEntity::getCreatedAt)
                .thenComparing(WaitlistEntryEntity::getId);
    }

    // ------------------------------------------------------------------ mapping

    private WaitlistEntryDto toDto(WaitlistEntryEntity e) {
        Integer rank = null;
        if (WaitlistEntryEntity.EN_ATTENTE.equals(e.getStatus())) {
            List<UUID> order = prioritize(entryRepository.findByStatusIn(Set.of(WaitlistEntryEntity.EN_ATTENTE)))
                    .stream().map(WaitlistEntryEntity::getId).collect(Collectors.toList());
            rank = order.indexOf(e.getId()) + 1;
        }
        WaitlistOfferDto offer = offerRepository.findFirstByEntryIdOrderByCreatedAtDesc(e.getId())
                .map(this::toOfferDto).orElse(null);
        return WaitlistEntryDto.builder()
                .id(e.getId())
                .clientId(e.getClientId())
                .roomType(e.getRoomType())
                .minCapacity(e.getMinCapacity())
                .checkIn(e.getCheckIn())
                .checkOut(e.getCheckOut())
                .contactEmail(e.getContactEmail())
                .contactPhone(e.getContactPhone())
                .status(e.getStatus())
                .loyaltyTier(loyaltyService.of(e.getClientId()).tier())
                .priorityRank(rank)
                .priorityRule(PRIORITY_RULE)
                .createdAt(e.getCreatedAt())
                .currentOffer(offer)
                .build();
    }

    WaitlistOfferDto toOfferDto(WaitlistOfferEntity o) {
        long nights = ChronoUnit.DAYS.between(o.getCheckIn(), o.getCheckOut());
        boolean open = WaitlistOfferEntity.ENVOYEE.equals(o.getStatus());
        return WaitlistOfferDto.builder()
                .id(o.getId())
                .entryId(o.getEntryId())
                .roomId(o.getRoomId())
                .checkIn(o.getCheckIn())
                .checkOut(o.getCheckOut())
                .basePricePerNight(o.getBasePricePerNight().doubleValue())
                .pricePerNight(o.getPricePerNight().doubleValue())
                .totalPrice(o.getPricePerNight().multiply(BigDecimal.valueOf(nights)).doubleValue())
                .pricing(ReservationService.readPricing(o.getPricingDetails()))
                .status(o.getStatus())
                .expiresAt(o.getExpiresAt())
                .secondsRemaining(open ? Math.max(0, Duration.between(LocalDateTime.now(), o.getExpiresAt()).toSeconds()) : null)
                .createdAt(o.getCreatedAt())
                .respondedAt(o.getRespondedAt())
                .acceptUrl(open ? "/api/v1/waitlist/offers/" + o.getId() + "/accept" : null)
                .declineUrl(open ? "/api/v1/waitlist/offers/" + o.getId() + "/decline" : null)
                .build();
    }

    private static Map<String, Object> entryData(WaitlistEntryEntity e) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("waitlistEntryId", e.getId().toString());
        data.put("clientId", e.getClientId().toString());
        data.put("roomType", e.getRoomType());
        data.put("checkIn", e.getCheckIn().toString());
        data.put("checkOut", e.getCheckOut().toString());
        return data;
    }

    private static Map<String, Object> offerData(WaitlistOfferEntity o, WaitlistEntryEntity e) {
        Map<String, Object> data = entryData(e);
        data.put("offerId", o.getId().toString());
        data.put("roomId", o.getRoomId());
        data.put("checkIn", o.getCheckIn().toString());
        data.put("checkOut", o.getCheckOut().toString());
        data.put("pricePerNight", o.getPricePerNight());
        data.put("status", o.getStatus());
        data.put("expiresAt", o.getExpiresAt().toString());
        return data;
    }

    private static BigDecimal scale(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }
}

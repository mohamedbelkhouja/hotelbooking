package tn.hotel.reservation.invoicing;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tn.hotel.reservation.client.BillingSoapClient;
import tn.hotel.reservation.dto.InvoiceDto;
import tn.hotel.reservation.dto.InvoiceRequestDto;
import tn.hotel.reservation.dto.InvoiceStatus;
import tn.hotel.reservation.entity.ReservationEntity;
import tn.hotel.reservation.events.EventPublisher;
import tn.hotel.reservation.events.EventTypes;
import tn.hotel.reservation.repository.ReservationRepository;
import tn.hotel.reservation.service.ReservationService;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Facturation résiliente (innovation 5).
 *
 * <ul>
 *   <li>La demande est persistée EN_ATTENTE (PENDING) avant tout appel : jamais perdue.</li>
 *   <li>Chaque tentative passe par le circuit breaker ; un échec reprogramme la demande avec un
 *       délai exponentiel borné (5 s, 10 s, 20 s, 40 s, puis 60 s max).</li>
 *   <li>Le statut ne passe à EMISE que lorsque billing-service renvoie réellement la facture.</li>
 *   <li>Pas de doublon : une tentative à la fois par demande (bail), billing-service idempotent par
 *       réservation, et contrainte d'unicité sur invoices.reservation_id côté MySQL.</li>
 * </ul>
 */
@Slf4j
@Service
public class InvoicingService {

    private final InvoiceRequestRepository invoiceRequestRepository;
    private final ReservationRepository reservationRepository;
    private final BillingSoapClient billingSoapClient;
    private final EventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;
    private final long baseBackoffSeconds;
    private final long maxBackoffSeconds;
    private final long leaseSeconds;

    public InvoicingService(InvoiceRequestRepository invoiceRequestRepository,
                            ReservationRepository reservationRepository,
                            BillingSoapClient billingSoapClient,
                            EventPublisher eventPublisher,
                            PlatformTransactionManager transactionManager,
                            @Value("${billing.retry.base-backoff-seconds:5}") long baseBackoffSeconds,
                            @Value("${billing.retry.max-backoff-seconds:60}") long maxBackoffSeconds,
                            @Value("${billing.retry.lease-seconds:30}") long leaseSeconds) {
        this.invoiceRequestRepository = invoiceRequestRepository;
        this.reservationRepository = reservationRepository;
        this.billingSoapClient = billingSoapClient;
        this.eventPublisher = eventPublisher;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.baseBackoffSeconds = baseBackoffSeconds;
        this.maxBackoffSeconds = maxBackoffSeconds;
        this.leaseSeconds = leaseSeconds;
    }

    /** Enregistre la demande EN_ATTENTE dans la transaction de confirmation (idempotent). */
    @Transactional(propagation = Propagation.MANDATORY)
    public void registerRequest(ReservationEntity reservation) {
        if (invoiceRequestRepository.existsById(reservation.getId())) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        invoiceRequestRepository.save(InvoiceRequestEntity.builder()
                .reservationId(reservation.getId())
                .clientId(reservation.getClientId())
                .nights((int) Math.max(1, ChronoUnit.DAYS.between(reservation.getCheckIn(), reservation.getCheckOut())))
                .pricePerNight(ReservationService.fixedPricePerNight(reservation))
                .status(InvoiceStatus.EN_ATTENTE.name())
                .attempts(0)
                .nextAttemptAt(now)
                .createdAt(now)
                .updatedAt(now)
                .build());
    }

    /**
     * Une tentative de facturation, si la demande est due et non déjà en cours.
     * Appelée juste après la confirmation, puis par {@link InvoiceRetryJob}.
     *
     * @return true si la facture a été réellement émise par billing-service
     */
    public boolean attempt(UUID reservationId) {
        LocalDateTime now = LocalDateTime.now();
        if (invoiceRequestRepository.claim(reservationId, now, now.plusSeconds(leaseSeconds)) == 0) {
            return false; // déjà émise, pas encore due, ou tentative en cours ailleurs
        }
        InvoiceRequestEntity request = invoiceRequestRepository.findById(reservationId).orElseThrow();
        try {
            InvoiceDto invoice = billingSoapClient.generateInvoice(
                    reservationId.toString(), request.getClientId().toString(),
                    request.getNights(), request.getPricePerNight());

            if (invoice.getStatus() == InvoiceStatus.EMISE || invoice.getStatus() == InvoiceStatus.PAYEE) {
                markIssued(reservationId, invoice);
                return true;
            }
            markFailed(reservationId, "Statut inattendu renvoyé par billing-service : " + invoice.getStatus());
        } catch (CallNotPermittedException e) {
            markFailed(reservationId, "Circuit breaker ouvert : billing-service considéré indisponible");
        } catch (Exception e) {
            markFailed(reservationId, e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName());
        }
        return false;
    }

    /** Demandes dues, pour la tâche de reprise. */
    public List<UUID> dueRequests(int max) {
        return invoiceRequestRepository.findDue(LocalDateTime.now(), PageRequest.of(0, max)).stream()
                .map(InvoiceRequestEntity::getReservationId).toList();
    }

    public Optional<InvoiceRequestDto> findRequest(UUID reservationId) {
        return invoiceRequestRepository.findById(reservationId).map(InvoicingService::toDto);
    }

    public List<InvoiceRequestDto> pendingRequests() {
        return invoiceRequestRepository.findByStatusOrderByCreatedAtAsc(InvoiceStatus.EN_ATTENTE.name()).stream()
                .map(InvoicingService::toDto).toList();
    }

    private void markIssued(UUID reservationId, InvoiceDto invoice) {
        transactionTemplate.executeWithoutResult(tx -> {
            InvoiceRequestEntity request = invoiceRequestRepository.findById(reservationId).orElseThrow();
            request.setStatus(InvoiceStatus.EMISE.name());
            request.setInvoiceId(invoice.getInvoiceId());
            request.setAttempts(request.getAttempts() + 1);
            request.setLastError(null);
            request.setUpdatedAt(LocalDateTime.now());
            invoiceRequestRepository.save(request);
            // mise à jour ciblée : n'écrase pas une annulation concurrente de la réservation
            reservationRepository.updateInvoiceStatus(reservationId, InvoiceStatus.EN_ATTENTE.name(), InvoiceStatus.EMISE.name());

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("reservationId", reservationId.toString());
            data.put("invoiceId", invoice.getInvoiceId());
            data.put("amountTTC", invoice.getAmountTTC());
            data.put("attempts", request.getAttempts());
            eventPublisher.publish(EventTypes.INVOICE_ISSUED, reservationId.toString(), data);
        });
        log.info("Invoice {} issued for reservation {}", invoice.getInvoiceId(), reservationId);
    }

    private void markFailed(UUID reservationId, String error) {
        transactionTemplate.executeWithoutResult(tx -> {
            InvoiceRequestEntity request = invoiceRequestRepository.findById(reservationId).orElseThrow();
            int attempts = request.getAttempts() + 1;
            long delay = backoffSeconds(attempts, baseBackoffSeconds, maxBackoffSeconds);
            request.setAttempts(attempts);
            request.setLastError(error.length() > 500 ? error.substring(0, 500) : error);
            request.setNextAttemptAt(LocalDateTime.now().plusSeconds(delay));
            request.setUpdatedAt(LocalDateTime.now());
            invoiceRequestRepository.save(request);

            if (attempts == 1) {
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("reservationId", reservationId.toString());
                data.put("reason", request.getLastError());
                eventPublisher.publish(EventTypes.INVOICE_PENDING, reservationId.toString(), data);
            }
            log.warn("Invoice for reservation {} still pending (attempt {}), next try in {} s: {}",
                    reservationId, attempts, delay, request.getLastError());
        });
    }

    /** Délai exponentiel borné : base x 2^(tentatives-1), plafonné à max. */
    public static long backoffSeconds(int attempts, long base, long max) {
        int exponent = Math.max(0, Math.min(attempts - 1, 20));
        return Math.min(max, base * (1L << exponent));
    }

    private static InvoiceRequestDto toDto(InvoiceRequestEntity r) {
        boolean pending = InvoiceStatus.EN_ATTENTE.name().equals(r.getStatus());
        return InvoiceRequestDto.builder()
                .reservationId(r.getReservationId())
                .status(InvoiceStatus.valueOf(r.getStatus()))
                .attempts(r.getAttempts())
                .lastError(r.getLastError())
                .nextAttemptAt(pending ? r.getNextAttemptAt() : null)
                .invoiceId(r.getInvoiceId())
                .createdAt(r.getCreatedAt())
                .updatedAt(r.getUpdatedAt())
                .message(pending
                        ? "Facture en attente : billing-service n'a pas encore confirmé l'émission ; nouvelle tentative automatique."
                        : "Facture émise par billing-service.")
                .build();
    }
}

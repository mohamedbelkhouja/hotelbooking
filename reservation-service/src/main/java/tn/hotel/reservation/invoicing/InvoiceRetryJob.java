package tn.hotel.reservation.invoicing;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

/**
 * Reprise automatique des factures EN_ATTENTE.
 * Détection de l'indisponibilité : tant que le circuit breaker « billing » est OUVERT, aucune
 * tentative n'est faite (pas d'appels inutiles). Il passe seul en DEMI-OUVERT après le délai
 * configuré ; les tentatives reprennent alors et, dès que billing répond, le circuit se referme.
 */
@Slf4j
@Component
public class InvoiceRetryJob {

    private final InvoicingService invoicingService;
    private final CircuitBreaker circuitBreaker;

    public InvoiceRetryJob(InvoicingService invoicingService, CircuitBreakerRegistry circuitBreakerRegistry) {
        this.invoicingService = invoicingService;
        this.circuitBreaker = circuitBreakerRegistry.circuitBreaker("billing");
    }

    @Scheduled(initialDelayString = "${billing.retry.initial-delay-ms:5000}",
            fixedDelayString = "${billing.retry.interval-ms:5000}")
    public void retryPendingInvoices() {
        if (circuitBreaker.getState() == CircuitBreaker.State.OPEN) {
            log.debug("Circuit breaker billing OPEN: invoice retries postponed");
            return;
        }
        List<UUID> due = invoicingService.dueRequests(20);
        if (due.isEmpty()) {
            return;
        }
        log.info("Retrying {} pending invoice request(s) (circuit {})", due.size(), circuitBreaker.getState());
        int issued = 0;
        for (UUID reservationId : due) {
            if (invoicingService.attempt(reservationId)) {
                issued++;
            } else if (circuitBreaker.getState() == CircuitBreaker.State.OPEN) {
                break; // billing à nouveau détecté indisponible : inutile d'insister
            }
        }
        log.info("Invoice retry pass finished: {}/{} issued", issued, due.size());
    }
}

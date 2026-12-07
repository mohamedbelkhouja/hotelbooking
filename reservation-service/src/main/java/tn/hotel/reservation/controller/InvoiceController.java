package tn.hotel.reservation.controller;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.hotel.reservation.dto.InvoiceRequestDto;
import tn.hotel.reservation.invoicing.InvoicingService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@Tag(name = "Billing", description = "Suivi de la facturation résiliente")
public class InvoiceController {

    private final InvoicingService invoicingService;
    private final CircuitBreaker circuitBreaker;

    public InvoiceController(InvoicingService invoicingService, CircuitBreakerRegistry registry) {
        this.invoicingService = invoicingService;
        this.circuitBreaker = registry.circuitBreaker("billing");
    }

    @GetMapping("/api/v1/invoices/pending")
    @Operation(summary = "Demandes de facturation EN_ATTENTE (PENDING) et état du circuit breaker billing")
    public Map<String, Object> pending() {
        List<InvoiceRequestDto> pending = invoicingService.pendingRequests();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("circuitBreakerState", circuitBreaker.getState().name());
        body.put("failureRate", circuitBreaker.getMetrics().getFailureRate());
        body.put("pendingCount", pending.size());
        body.put("pending", pending);
        return body;
    }
}

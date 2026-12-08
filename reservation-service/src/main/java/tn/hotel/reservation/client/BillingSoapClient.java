package tn.hotel.reservation.client;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.timelimiter.TimeLimiter;
import io.github.resilience4j.timelimiter.TimeLimiterRegistry;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.soap.client.SoapFaultClientException;
import tn.hotel.reservation.dto.InvoiceDto;
import tn.hotel.reservation.dto.InvoiceStatus;
import tn.hotel.reservation.exception.ResourceNotFoundException;
import tn.hotel.reservation.exception.ServiceUnavailableException;
import tn.hotel.reservation.soap.model.*;

import javax.xml.datatype.XMLGregorianCalendar;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeoutException;

@Slf4j
@Component
public class BillingSoapClient {

    private final WebServiceTemplate billingWebServiceTemplate;
    /** Instance « billing » de resilience4j.timelimiter (timeout-duration dans application.yml). */
    private final TimeLimiter timeLimiter;
    private final ExecutorService soapExecutor = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "billing-soap-call");
        t.setDaemon(true);
        return t;
    });

    @Value("${billing.soap-uri:http://billing-service:8083/ws}")
    private String billingSoapUri;

    public BillingSoapClient(WebServiceTemplate billingWebServiceTemplate, TimeLimiterRegistry timeLimiterRegistry) {
        this.billingWebServiceTemplate = billingWebServiceTemplate;
        this.timeLimiter = timeLimiterRegistry.timeLimiter("billing");
    }

    /**
     * Envoie la requête SOAP en appliquant le TimeLimiter « billing » : au-delà du délai,
     * une TimeoutException est levée (comptée comme échec par le circuit breaker -> repli).
     * L'annotation @TimeLimiter ne s'applique qu'aux méthodes asynchrones, d'où cet appel explicite.
     */
    private Object sendWithTimeout(Object request) {
        try {
            return timeLimiter.executeFutureSupplier(() -> CompletableFuture.supplyAsync(
                    () -> billingWebServiceTemplate.marshalSendAndReceive(billingSoapUri, request),
                    soapExecutor));
        } catch (TimeoutException e) {
            throw new ServiceUnavailableException("billing-service did not answer within "
                    + timeLimiter.getTimeLimiterConfig().getTimeoutDuration().toMillis() + " ms");
        } catch (ExecutionException | CompletionException e) {
            throw unwrap(e.getCause() != null ? e.getCause() : e);
        } catch (RuntimeException e) {
            throw unwrap(e);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static RuntimeException unwrap(Throwable t) {
        while ((t instanceof CompletionException || t instanceof ExecutionException) && t.getCause() != null) {
            t = t.getCause();
        }
        return t instanceof RuntimeException re ? re : new IllegalStateException(t);
    }

    @PreDestroy
    public void shutdown() {
        soapExecutor.shutdownNow();
    }

    /**
     * Appel SOAP protégé par le circuit breaker « billing » et le TimeLimiter (3 s).
     * Toute erreur est propagée : c'est InvoicingService qui applique le repli
     * (la demande reste EN_ATTENTE et sera rejouée). Circuit ouvert : CallNotPermittedException immédiate.
     */
    @CircuitBreaker(name = "billing")
    public InvoiceDto generateInvoice(String reservationId, String clientId, int nights, BigDecimal pricePerNight) {
        log.info("Calling SOAP billing-service generateInvoice for reservation: {}", reservationId);

        GenerateInvoiceRequest request = new GenerateInvoiceRequest();
        request.setReservationId(reservationId);
        request.setClientId(clientId);
        request.setNights(BigInteger.valueOf(nights));
        request.setPricePerNight(pricePerNight);

        GenerateInvoiceResponse response = (GenerateInvoiceResponse) sendWithTimeout(request);

        if (response != null && response.getInvoice() != null) {
            return toInvoiceDto(response.getInvoice());
        }

        throw new RuntimeException("Empty response received from SOAP billing service");
    }

    public InvoiceDto getInvoice(String reservationId) {
        log.info("Calling SOAP billing-service getInvoice for reservation: {}", reservationId);

        GetInvoiceRequest request = new GetInvoiceRequest();
        request.setReservationId(reservationId);

        try {
            GetInvoiceResponse response = (GetInvoiceResponse) sendWithTimeout(request);

            if (response != null && response.getInvoice() != null) {
                return toInvoiceDto(response.getInvoice());
            }
            throw new ResourceNotFoundException("Invoice not found for reservation ID: " + reservationId);
        } catch (SoapFaultClientException e) {
            log.warn("SOAP Fault received: {}", e.getMessage());
            throw new ResourceNotFoundException("Invoice not found for reservation ID: " + reservationId + " (SOAP Fault)");
        } catch (ResourceNotFoundException e) {
            throw e;
        } catch (Exception e) {
            // billing-service injoignable ou trop lent : ce n'est pas une facture absente (404) mais une indisponibilité
            log.error("Error communicating with SOAP billing-service: {}", e.getMessage());
            throw new ServiceUnavailableException("billing-service is unavailable: " + e.getMessage());
        }
    }

    private InvoiceDto toInvoiceDto(Invoice soapInvoice) {
        LocalDate issueDate = null;
        XMLGregorianCalendar xmlDate = soapInvoice.getIssueDate();
        if (xmlDate != null) {
            issueDate = LocalDate.of(xmlDate.getYear(), xmlDate.getMonth(), xmlDate.getDay());
        }

        return InvoiceDto.builder()
                .invoiceId(soapInvoice.getInvoiceId())
                .reservationId(UUID.fromString(soapInvoice.getReservationId()))
                .amountHT(soapInvoice.getAmountHT() != null ? soapInvoice.getAmountHT().doubleValue() : null)
                .tva(soapInvoice.getTva() != null ? soapInvoice.getTva().doubleValue() : null)
                .amountTTC(soapInvoice.getAmountTTC() != null ? soapInvoice.getAmountTTC().doubleValue() : null)
                .issueDate(issueDate)
                .status(soapInvoice.getStatus() != null ? InvoiceStatus.valueOf(soapInvoice.getStatus().value()) : InvoiceStatus.EN_ATTENTE)
                .build();
    }
}

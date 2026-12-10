package tn.hotel.dashboard;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;
import java.util.Map;

/** Données réelles de reservation-service (appel interne, hors gateway, avec jeton de service). */
@Component
public class ReservationApiClient {

    private final RestClient client;

    public ReservationApiClient(@Value("${reservation.api-url}") String baseUrl, ServiceTokenProvider tokens) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(3000);
        this.client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory)
                .requestInterceptor((request, body, execution) -> {
                    request.getHeaders().setBearerAuth(tokens.token());
                    return execution.execute(request, body);
                })
                .build();
    }

    public List<Map<String, Object>> recentReservations(int limit) {
        return client.get().uri("/api/v1/reservations?limit={limit}", limit).retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
    }

    public List<Map<String, Object>> activeWaitlist() {
        return client.get().uri("/api/v1/waitlist").retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
    }

    public Map<String, Object> pendingInvoices() {
        return client.get().uri("/api/v1/invoices/pending").retrieve()
                .body(new ParameterizedTypeReference<>() {
                });
    }
}

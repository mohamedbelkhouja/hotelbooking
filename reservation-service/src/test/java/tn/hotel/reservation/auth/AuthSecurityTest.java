package tn.hotel.reservation.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tn.hotel.reservation.client.BillingSoapClient;
import tn.hotel.reservation.controller.ClientController;
import tn.hotel.reservation.controller.InvoiceController;
import tn.hotel.reservation.controller.ReservationController;
import tn.hotel.reservation.dto.ReservationDto;
import tn.hotel.reservation.entity.ReservationEntity;
import tn.hotel.reservation.invoicing.InvoicingService;
import tn.hotel.reservation.repository.ReservationRepository;
import tn.hotel.reservation.service.ClientService;
import tn.hotel.reservation.service.ReservationService;
import tn.hotel.reservation.waitlist.WaitlistEntryRepository;
import tn.hotel.reservation.waitlist.WaitlistOfferRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Règles d'accès par acteur : anonyme, CLIENT (ses données seulement), RECEPTIONNISTE, ADMIN. */
@WebMvcTest(controllers = {AuthController.class, ReservationController.class, ClientController.class,
        InvoiceController.class})
@Import({SecurityConfig.class, AccessGuard.class, JwtService.class})
@TestPropertySource(properties = "auth.jwt.secret=" + AuthSecurityTest.SECRET)
class AuthSecurityTest {

    static final String SECRET = "test-secret-for-unit-tests-only-0123456789";

    @Autowired MockMvc mvc;
    @Autowired JwtService jwtService;
    @Autowired JwtDecoder jwtDecoder;
    @Autowired ObjectMapper mapper;

    @MockBean AuthService authService;
    @MockBean ReservationService reservationService;
    @MockBean ClientService clientService;
    @MockBean InvoicingService invoicingService;
    @MockBean BillingSoapClient billingSoapClient;
    @MockBean ReservationRepository reservationRepository;
    @MockBean WaitlistEntryRepository entryRepository;
    @MockBean WaitlistOfferRepository offerRepository;
    @MockBean CircuitBreakerRegistry circuitBreakerRegistry;

    final UUID aliceClient = UUID.randomUUID();
    final UUID bobClient = UUID.randomUUID();
    final UUID aliceReservation = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        when(reservationRepository.findById(aliceReservation)).thenReturn(Optional.of(
                ReservationEntity.builder().id(aliceReservation).clientId(aliceClient).build()));
        when(reservationService.getReservation(any())).thenReturn(ReservationDto.builder().id(aliceReservation).build());
        when(reservationService.recentReservations(anyInt())).thenReturn(List.of());
    }

    private String token(Role role, UUID clientId) {
        return "Bearer " + jwtService.issue(UserEntity.builder()
                .id(UUID.randomUUID()).username(role.name().toLowerCase()).role(role).clientId(clientId).build());
    }

    @Test
    void anonymousIsRejectedWith401() throws Exception {
        mvc.perform(get("/api/v1/reservations/" + aliceReservation)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/reservations")).andExpect(status().isUnauthorized());
    }

    @Test
    void loginIsPublic() throws Exception {
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"whatever\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void invalidTokenIsRejected() throws Exception {
        mvc.perform(get("/api/v1/reservations/" + aliceReservation).header("Authorization", "Bearer abc.def.ghi"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void clientSeesOnlyOwnReservation() throws Exception {
        mvc.perform(get("/api/v1/reservations/" + aliceReservation).header("Authorization", token(Role.CLIENT, aliceClient)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/reservations/" + aliceReservation).header("Authorization", token(Role.CLIENT, bobClient)))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/api/v1/reservations/" + aliceReservation).header("Authorization", token(Role.CLIENT, bobClient)))
                .andExpect(status().isForbidden());
    }

    @Test
    void clientCannotBookForAnotherClient() throws Exception {
        String body = mapper.writeValueAsString(Map.of("clientId", aliceClient, "roomId", "r-101",
                "checkIn", "2030-01-10", "checkOut", "2030-01-12"));
        mvc.perform(post("/api/v1/reservations").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header("Authorization", token(Role.CLIENT, bobClient)))
                .andExpect(status().isForbidden());
    }

    @Test
    void clientCannotReadAnotherClientProfile() throws Exception {
        mvc.perform(get("/api/v1/clients/" + aliceClient).header("Authorization", token(Role.CLIENT, bobClient)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/clients/" + aliceClient).header("Authorization", token(Role.CLIENT, aliceClient)))
                .andExpect(status().isOk());
    }

    @Test
    void staffOnlyViews() throws Exception {
        mvc.perform(get("/api/v1/reservations").header("Authorization", token(Role.CLIENT, aliceClient)))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/reservations").header("Authorization", token(Role.RECEPTIONNISTE, null)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/reservations").header("Authorization", token(Role.ADMIN, null)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/invoices/pending").header("Authorization", token(Role.CLIENT, aliceClient)))
                .andExpect(status().isForbidden());
    }

    @Test
    void receptionistManagesAnyReservation() throws Exception {
        mvc.perform(get("/api/v1/reservations/" + aliceReservation).header("Authorization", token(Role.RECEPTIONNISTE, null)))
                .andExpect(status().isOk());
    }

    @Test
    void issuedTokenCarriesRoleAndClient() {
        var jwt = jwtDecoder.decode(token(Role.CLIENT, aliceClient).substring(7));
        assertThat(jwt.getClaimAsString(JwtService.CLAIM_ROLE)).isEqualTo("CLIENT");
        assertThat(jwt.getClaimAsString(JwtService.CLAIM_CLIENT_ID)).isEqualTo(aliceClient.toString());
        assertThat(jwt.getClaimAsString("iss")).isEqualTo(JwtService.ISSUER);
    }

    /** Même format que ServiceTokenProvider (dashboard-service) : le jeton de service doit être accepté. */
    @Test
    void dashboardServiceTokenIsAccepted() throws Exception {
        long now = Instant.now().getEpochSecond();
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String header = b64.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = b64.encodeToString(mapper.writeValueAsBytes(Map.of(
                "iss", "hotelbooking", "sub", "dashboard-service", "uid", "00000000-0000-0000-0000-00000000da5b",
                "role", "RECEPTIONNISTE", "iat", now, "exp", now + 300)));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = b64.encodeToString(mac.doFinal((header + "." + payload).getBytes(StandardCharsets.US_ASCII)));
        mvc.perform(get("/api/v1/reservations").header("Authorization", "Bearer " + header + "." + payload + "." + sig))
                .andExpect(status().isOk());
    }
}

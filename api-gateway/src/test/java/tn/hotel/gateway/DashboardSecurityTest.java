package tn.hotel.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.reactive.server.WebTestClient;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

/** Le dashboard est réservé au personnel ; la page de login reste publique. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.data.redis.host=localhost",
        "spring.data.redis.port=6379",
        "DASHBOARD_SERVICE_URL=http://localhost:1",
        "auth.jwt.secret=" + DashboardSecurityTest.SECRET
})
@AutoConfigureWebTestClient
class DashboardSecurityTest {

    static final String SECRET = "test-secret-for-unit-tests-only-0123456789";

    @Autowired WebTestClient client;

    @Test
    void loginPageIsPublic() {
        client.get().uri("/login.html").exchange().expectStatus().isOk();
    }

    @Test
    void anonymousIsRedirectedToLogin() {
        client.get().uri("/dashboard/").exchange()
                .expectStatus().isFound()
                .expectHeader().valueEquals("Location", "/login.html?next=/dashboard/");
    }

    @Test
    void clientRoleIsDenied() throws Exception {
        client.get().uri("/dashboard/api/snapshot").cookie("HB_TOKEN", token("CLIENT")).exchange()
                .expectStatus().isFound()
                .expectHeader().valueEquals("Location", "/login.html?denied=1");
    }

    @Test
    void staffPassesTheGateway() throws Exception {
        // dashboard-service n'est pas démarré : on vérifie seulement que la gateway laisse passer (pas de 302/401/403)
        for (String role : new String[]{"RECEPTIONNISTE", "ADMIN"}) {
            client.get().uri("/dashboard/api/snapshot").cookie("HB_TOKEN", token(role)).exchange()
                    .expectStatus().is5xxServerError();
        }
        client.get().uri("/dashboard/api/snapshot").header("Authorization", "Bearer " + token("ADMIN")).exchange()
                .expectStatus().is5xxServerError();
    }

    private static String token(String role) throws Exception {
        long now = Instant.now().getEpochSecond();
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String header = b64.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
        String payload = b64.encodeToString(("{\"iss\":\"hotelbooking\",\"sub\":\"t\",\"role\":\"" + role
                + "\",\"iat\":" + now + ",\"exp\":" + (now + 300) + "}").getBytes(StandardCharsets.UTF_8));
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = b64.encodeToString(mac.doFinal((header + "." + payload).getBytes(StandardCharsets.US_ASCII)));
        return header + "." + payload + "." + sig;
    }
}

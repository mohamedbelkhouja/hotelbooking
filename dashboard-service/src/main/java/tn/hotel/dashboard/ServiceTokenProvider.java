package tn.hotel.dashboard;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Jeton de service (JWT HS256, secret partagé JWT_SECRET) pour les appels internes du dashboard
 * vers reservation-service. Rôle RECEPTIONNISTE : lecture des vues globales, rien de plus.
 */
@Component
public class ServiceTokenProvider {

    private static final long TTL_SECONDS = 300;
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private final byte[] secret;
    private final ObjectMapper mapper = new ObjectMapper();
    private String token;
    private long expiresAt;

    public ServiceTokenProvider(@Value("${auth.jwt.secret}") String secret) {
        this.secret = secret.getBytes(StandardCharsets.UTF_8);
        if (this.secret.length < 32) {
            throw new IllegalStateException("auth.jwt.secret (JWT_SECRET) must be at least 32 bytes");
        }
    }

    /** Jeton en cache, renouvelé une minute avant expiration. */
    public synchronized String token() {
        long now = Instant.now().getEpochSecond();
        if (token == null || now > expiresAt - 60) {
            expiresAt = now + TTL_SECONDS;
            token = sign(now, expiresAt);
        }
        return token;
    }

    private String sign(long iat, long exp) {
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("iss", "hotelbooking");
        claims.put("sub", "dashboard-service");
        claims.put("uid", "00000000-0000-0000-0000-00000000da5b");
        claims.put("role", "RECEPTIONNISTE");
        claims.put("iat", iat);
        claims.put("exp", exp);
        try {
            String header = B64.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
            String payload = B64.encodeToString(mapper.writeValueAsBytes(claims));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            String signature = B64.encodeToString(mac.doFinal((header + "." + payload).getBytes(StandardCharsets.US_ASCII)));
            return header + "." + payload + "." + signature;
        } catch (JsonProcessingException | GeneralSecurityException e) {
            throw new IllegalStateException("Unable to sign service token", e);
        }
    }
}

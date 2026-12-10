package tn.hotel.reservation.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import tn.hotel.reservation.dto.ErrorDto;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Sécurité de reservation-service : API sans état protégée par jeton JWT (Authorization: Bearer ...).
 * Règles par rôle ici ; le contrôle « un client ne voit que ses données » est fait par {@link AccessGuard}.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final String STAFF_ROLE_RECEPTION = Role.RECEPTIONNISTE.name();
    private static final String STAFF_ROLE_ADMIN = Role.ADMIN.name();

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, ObjectMapper mapper) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Public : login, inscription client, consultation des chambres, documentation, santé
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/login", "/api/v1/auth/register").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/rooms/**").permitAll()
                        .requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs/**").permitAll()
                        .requestMatchers("/actuator/health/**", "/actuator/info").permitAll()
                        .requestMatchers("/error").permitAll()
                        // Personnel uniquement (vues globales et supervision)
                        .requestMatchers(HttpMethod.GET, "/api/v1/reservations").hasAnyRole(STAFF_ROLE_RECEPTION, STAFF_ROLE_ADMIN)
                        .requestMatchers(HttpMethod.GET, "/api/v1/waitlist").hasAnyRole(STAFF_ROLE_RECEPTION, STAFF_ROLE_ADMIN)
                        .requestMatchers("/api/v1/invoices/**").hasAnyRole(STAFF_ROLE_RECEPTION, STAFF_ROLE_ADMIN)
                        .requestMatchers(HttpMethod.POST, "/api/v1/clients").hasAnyRole(STAFF_ROLE_RECEPTION, STAFF_ROLE_ADMIN)
                        .requestMatchers("/api/v1/auth/users/**", "/api/v1/auth/users").hasAnyRole(STAFF_ROLE_RECEPTION, STAFF_ROLE_ADMIN)
                        .requestMatchers("/actuator/**").hasRole(STAFF_ROLE_ADMIN)
                        // Le reste : tout utilisateur connecté (propriété vérifiée par AccessGuard)
                        .anyRequest().authenticated())
                .oauth2ResourceServer(oauth -> oauth
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(roleConverter()))
                        .authenticationEntryPoint((req, res, ex) ->
                                writeError(mapper, res, HttpStatus.UNAUTHORIZED,
                                        "Authentication required: log in via POST /api/v1/auth/login", req.getRequestURI()))
                        .accessDeniedHandler((req, res, ex) ->
                                writeError(mapper, res, HttpStatus.FORBIDDEN,
                                        "Access denied for your role", req.getRequestURI())));
        return http.build();
    }

    /** Le claim « role » du jeton devient l'autorité ROLE_xxx. */
    private JwtAuthenticationConverter roleConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            String role = jwt.getClaimAsString(JwtService.CLAIM_ROLE);
            return role == null ? List.of() : List.of(new SimpleGrantedAuthority("ROLE_" + role));
        });
        return converter;
    }

    @Bean
    public SecretKey jwtSecretKey(@Value("${auth.jwt.secret}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException("auth.jwt.secret (JWT_SECRET) must be at least 32 bytes for HS256");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean
    public JwtEncoder jwtEncoder(SecretKey key) {
        return new NimbusJwtEncoder(new ImmutableSecret<>(key));
    }

    @Bean
    public JwtDecoder jwtDecoder(SecretKey key) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(JwtService.ISSUER)));
        return decoder;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    private static void writeError(ObjectMapper mapper, jakarta.servlet.http.HttpServletResponse res,
                                   HttpStatus status, String message, String path) throws IOException {
        ErrorDto body = ErrorDto.builder()
                .timestamp(LocalDateTime.now())
                .status(status.value())
                .error(status.getReasonPhrase())
                .message(message)
                .path(path)
                .build();
        res.setStatus(status.value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        mapper.writeValue(res.getOutputStream(), body);
    }
}

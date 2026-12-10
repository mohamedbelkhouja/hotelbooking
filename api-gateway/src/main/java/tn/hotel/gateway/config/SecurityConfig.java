package tn.hotel.gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpCookie;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.BearerTokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.ReactiveJwtAuthenticationConverterAdapter;
import org.springframework.security.oauth2.server.resource.web.server.authentication.ServerBearerTokenAuthenticationConverter;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.authentication.ServerAuthenticationConverter;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;
import reactor.core.publisher.Mono;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Sécurité de la gateway.
 * <ul>
 *   <li>/dashboard/** : réservé au personnel (RECEPTIONNISTE, ADMIN). Jeton lu dans l'en-tête
 *       Authorization ou dans le cookie HB_TOKEN posé par /login.html (EventSource n'envoie pas d'en-tête).</li>
 *   <li>/api/v1/** : transmis tel quel ; reservation-service vérifie le jeton et les droits de chaque acteur.</li>
 * </ul>
 */
@Configuration
@EnableWebFluxSecurity
public class SecurityConfig {

    public static final String TOKEN_COOKIE = "HB_TOKEN";
    private static final String ISSUER = "hotelbooking";

    @Bean
    @Order(1)
    public SecurityWebFilterChain dashboardChain(ServerHttpSecurity http, ReactiveJwtDecoder decoder) {
        return http
                .securityMatcher(ServerWebExchangeMatchers.pathMatchers("/dashboard", "/dashboard/**"))
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .authorizeExchange(ex -> ex
                        .pathMatchers("/dashboard/actuator/health/**").permitAll()
                        .anyExchange().hasAnyRole("RECEPTIONNISTE", "ADMIN"))
                .oauth2ResourceServer(oauth -> oauth
                        .bearerTokenConverter(headerOrCookie())
                        .jwt(jwt -> jwt.jwtDecoder(decoder).jwtAuthenticationConverter(roleConverter()))
                        // non connecté ou jeton expiré : retour à la page de login
                        .authenticationEntryPoint((exchange, e) -> redirect(exchange, "/login.html?next=/dashboard/"))
                        .accessDeniedHandler((exchange, e) -> redirect(exchange, "/login.html?denied=1")))
                .build();
    }

    @Bean
    @Order(2)
    public SecurityWebFilterChain defaultChain(ServerHttpSecurity http) {
        return http
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .httpBasic(ServerHttpSecurity.HttpBasicSpec::disable)
                .formLogin(ServerHttpSecurity.FormLoginSpec::disable)
                .authorizeExchange(ex -> ex.anyExchange().permitAll())
                .build();
    }

    @Bean
    public ReactiveJwtDecoder reactiveJwtDecoder(@Value("${auth.jwt.secret}") String secret) {
        byte[] bytes = secret.getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) {
            throw new IllegalStateException("auth.jwt.secret (JWT_SECRET) must be at least 32 bytes for HS256");
        }
        SecretKey key = new SecretKeySpec(bytes, "HmacSHA256");
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withSecretKey(key)
                .macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(ISSUER)));
        return decoder;
    }

    private static ServerAuthenticationConverter headerOrCookie() {
        ServerBearerTokenAuthenticationConverter header = new ServerBearerTokenAuthenticationConverter();
        return exchange -> header.convert(exchange)
                .switchIfEmpty(Mono.defer(() -> {
                    HttpCookie cookie = exchange.getRequest().getCookies().getFirst(TOKEN_COOKIE);
                    return cookie == null || cookie.getValue().isBlank()
                            ? Mono.empty()
                            : Mono.just(new BearerTokenAuthenticationToken(cookie.getValue()));
                }));
    }

    private static ReactiveJwtAuthenticationConverterAdapter roleConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(jwt -> {
            String role = jwt.getClaimAsString("role");
            return role == null ? List.of() : List.of(new SimpleGrantedAuthority("ROLE_" + role));
        });
        return new ReactiveJwtAuthenticationConverterAdapter(converter);
    }

    private static Mono<Void> redirect(org.springframework.web.server.ServerWebExchange exchange, String location) {
        exchange.getResponse().setStatusCode(HttpStatus.FOUND);
        exchange.getResponse().getHeaders().setLocation(URI.create(location));
        return exchange.getResponse().setComplete();
    }
}

package tn.hotel.reservation.auth;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.hotel.reservation.auth.AuthDtos.*;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
@Tag(name = "Auth", description = "Login par acteur (CLIENT, RECEPTIONNISTE, ADMIN) et gestion des comptes")
public class AuthController {

    private final AuthService authService;

    @PostMapping("/login")
    @SecurityRequirements
    @Operation(summary = "Se connecter : renvoie un jeton JWT à passer dans Authorization: Bearer <jeton>")
    public TokenResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    @PostMapping("/register")
    @SecurityRequirements
    @Operation(summary = "Inscription d'un client : crée le client et son compte, puis renvoie un jeton")
    public ResponseEntity<TokenResponse> register(@Valid @RequestBody RegisterRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.register(request));
    }

    @GetMapping("/me")
    @Operation(summary = "Compte connecté (rôle, client associé)")
    public UserDto me() {
        return authService.me();
    }

    @PutMapping("/me/password")
    @Operation(summary = "Changer son mot de passe")
    public ResponseEntity<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request) {
        authService.changePassword(request);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/users")
    @Operation(summary = "Créer un compte (ADMIN : tout rôle ; RECEPTIONNISTE : compte CLIENT d'un client existant)")
    public ResponseEntity<UserDto> createUser(@Valid @RequestBody CreateUserRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(authService.createUser(request));
    }

    @GetMapping("/users")
    @Operation(summary = "Lister les comptes (ADMIN)")
    public List<UserDto> listUsers() {
        return authService.listUsers();
    }

    @PutMapping("/users/{userId}/enabled")
    @Operation(summary = "Activer / désactiver un compte (ADMIN)")
    public UserDto setEnabled(@PathVariable("userId") UUID userId, @RequestParam("value") boolean enabled) {
        return authService.setEnabled(userId, enabled);
    }
}

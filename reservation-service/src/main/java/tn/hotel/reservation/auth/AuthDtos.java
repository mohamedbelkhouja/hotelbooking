package tn.hotel.reservation.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;
import java.util.UUID;

/** Objets échangés par l'API d'authentification (/api/v1/auth). */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record LoginRequest(
            @NotBlank(message = "username is required") String username,
            @NotBlank(message = "password is required") String password) {
    }

    /** Inscription en ligne d'un client : crée le client et son compte CLIENT. */
    public record RegisterRequest(
            @NotBlank(message = "firstName is required")
            @Size(max = 80, message = "firstName must not exceed 80 characters") String firstName,
            @NotBlank(message = "lastName is required")
            @Size(max = 80, message = "lastName must not exceed 80 characters") String lastName,
            @NotBlank(message = "email is required")
            @Email(message = "email must be valid") String email,
            String phone,
            @NotBlank(message = "password is required")
            @Size(min = 8, max = 72, message = "password must be 8 to 72 characters") String password) {
    }

    /**
     * Création d'un compte par le personnel. ADMIN : tout rôle. RECEPTIONNISTE : compte CLIENT seulement,
     * pour un client déjà enregistré (clientId obligatoire pour le rôle CLIENT, interdit sinon).
     */
    public record CreateUserRequest(
            @NotBlank(message = "username is required")
            @Size(max = 150, message = "username must not exceed 150 characters") String username,
            @NotBlank(message = "password is required")
            @Size(min = 8, max = 72, message = "password must be 8 to 72 characters") String password,
            @NotNull(message = "role is required") Role role,
            UUID clientId) {
    }

    public record ChangePasswordRequest(
            @NotBlank(message = "currentPassword is required") String currentPassword,
            @NotBlank(message = "newPassword is required")
            @Size(min = 8, max = 72, message = "newPassword must be 8 to 72 characters") String newPassword) {
    }

    public record TokenResponse(
            String accessToken,
            String tokenType,
            long expiresIn,
            UserDto user) {
    }

    public record UserDto(
            UUID id,
            String username,
            Role role,
            UUID clientId,
            boolean enabled,
            LocalDateTime createdAt,
            LocalDateTime lastLoginAt) {

        static UserDto of(UserEntity u) {
            return new UserDto(u.getId(), u.getUsername(), u.getRole(), u.getClientId(), u.isEnabled(),
                    u.getCreatedAt(), u.getLastLoginAt());
        }
    }
}

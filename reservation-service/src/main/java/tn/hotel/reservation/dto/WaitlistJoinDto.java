package tn.hotel.reservation.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class WaitlistJoinDto {
    @NotNull(message = "clientId is required")
    private UUID clientId;
    /** Catégorie préférée ; absente = indifférent. */
    private RoomType roomType;
    @Min(value = 1, message = "minCapacity must be at least 1")
    private Integer minCapacity;
    @NotNull(message = "checkIn is required")
    private LocalDate checkIn;
    @NotNull(message = "checkOut is required")
    private LocalDate checkOut;
    /** Coordonnées de contact ; par défaut celles du client. */
    @Email(message = "contactEmail must be valid")
    private String contactEmail;
    private String contactPhone;
}

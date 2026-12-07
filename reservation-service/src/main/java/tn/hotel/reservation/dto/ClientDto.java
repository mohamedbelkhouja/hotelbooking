package tn.hotel.reservation.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.UUID;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ClientDto {
    private UUID id;
    private String firstName;
    private String lastName;
    private String email;
    private String phone;
    /** BRONZE, ARGENT, OR : calculé à partir des séjours confirmés. */
    private String loyaltyTier;
    private Long confirmedStays;
}

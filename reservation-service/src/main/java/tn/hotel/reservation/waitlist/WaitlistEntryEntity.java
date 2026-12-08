package tn.hotel.reservation.waitlist;

import jakarta.persistence.*;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "waitlist_entries")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WaitlistEntryEntity {

    public static final String EN_ATTENTE = "EN_ATTENTE";
    public static final String PROPOSITION_ENVOYEE = "PROPOSITION_ENVOYEE";
    public static final String CONVERTIE = "CONVERTIE";
    public static final String REFUSEE = "REFUSEE";
    public static final String EXPIREE = "EXPIREE";
    public static final String ANNULEE = "ANNULEE";

    @Id
    private UUID id;

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    /** Catégorie préférée (SIMPLE, DOUBLE, SUITE) ; null = indifférent. */
    @Column(name = "room_type", length = 20)
    private String roomType;

    @Column(name = "min_capacity")
    private Integer minCapacity;

    @Column(name = "check_in", nullable = false)
    private LocalDate checkIn;

    @Column(name = "check_out", nullable = false)
    private LocalDate checkOut;

    @Column(name = "contact_email", nullable = false, length = 150)
    private String contactEmail;

    @Column(name = "contact_phone", length = 30)
    private String contactPhone;

    @Column(nullable = false, length = 30)
    private String status;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt;
}

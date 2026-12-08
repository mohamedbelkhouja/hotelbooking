package tn.hotel.reservation.waitlist;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

/**
 * Proposition de réservation faite à un client en liste d'attente.
 * La chambre est bloquée dans room-service sous l'identifiant de la proposition ;
 * si elle est acceptée, la réservation créée reprend ce même identifiant (blocage conservé).
 */
@Entity
@Table(name = "waitlist_offers")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WaitlistOfferEntity {

    public static final String ENVOYEE = "ENVOYEE";
    public static final String ACCEPTEE = "ACCEPTEE";
    public static final String REFUSEE = "REFUSEE";
    public static final String EXPIREE = "EXPIREE";
    public static final String ANNULEE = "ANNULEE";

    @Id
    private UUID id;

    @Column(name = "entry_id", nullable = false)
    private UUID entryId;

    @Column(name = "room_id", nullable = false, length = 36)
    private String roomId;

    @Column(name = "check_in", nullable = false)
    private LocalDate checkIn;

    @Column(name = "check_out", nullable = false)
    private LocalDate checkOut;

    @Column(name = "base_price_per_night", nullable = false, precision = 10, scale = 2)
    private BigDecimal basePricePerNight;

    @Column(name = "price_per_night", nullable = false, precision = 10, scale = 2)
    private BigDecimal pricePerNight;

    @Column(name = "pricing_details", length = 4000)
    private String pricingDetails;

    @Column(nullable = false, length = 20)
    private String status;

    @Column(name = "trigger_event_id")
    private UUID triggerEventId;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "responded_at")
    private LocalDateTime respondedAt;
}

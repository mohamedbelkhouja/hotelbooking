package tn.hotel.reservation.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

@Entity
@Table(name = "reservations")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ReservationEntity {

    /**
     * Identifiant attribué par l'application (et non par la base) : il sert aussi d'identifiant
     * de blocage dans room-service, et une proposition de liste d'attente acceptée devient la
     * réservation de même identifiant.
     */
    @Id
    private UUID id;

    @Column(name = "client_id", nullable = false)
    private UUID clientId;

    @Column(name = "room_id", nullable = false, length = 36)
    private String roomId;

    @Column(name = "check_in", nullable = false)
    private LocalDate checkIn;

    @Column(name = "check_out", nullable = false)
    private LocalDate checkOut;

    @Column(nullable = false, length = 20)
    private String status; // CREEE, CONFIRMEE, ANNULEE

    @Column(name = "total_price", nullable = false, precision = 10, scale = 2)
    private BigDecimal totalPrice;

    /** Tarif catalogue au moment de la réservation. */
    @Column(name = "base_price_per_night", precision = 10, scale = 2)
    private BigDecimal basePricePerNight;

    /** Prix ajusté figé au moment de la réservation : jamais recalculé après confirmation. */
    @Column(name = "price_per_night", precision = 10, scale = 2)
    private BigDecimal pricePerNight;

    /** Devis complet (JSON) : prix initial, ajusté, raisons. */
    @Column(name = "pricing_details", length = 4000)
    private String pricingDetails;

    @Column(name = "priced_at")
    private LocalDateTime pricedAt;

    @Column(name = "invoice_status", nullable = false, length = 20)
    private String invoiceStatus; // EN_ATTENTE, EMISE, PAYEE

    @Column(name = "created_at", updatable = false)
    private LocalDateTime createdAt;
}

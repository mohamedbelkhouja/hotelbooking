package tn.hotel.room.entity;

import jakarta.persistence.*;
import lombok.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

@Entity
@Table(name = "rooms")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class RoomEntity {

    @Id
    @Column(length = 36)
    private String id;

    @Column(nullable = false, unique = true, length = 20)
    private String number;

    @Column(nullable = false, length = 20)
    private String type;

    @Column(nullable = false)
    private Integer capacity;

    /** Tarif catalogue (base de la tarification dynamique). */
    @Column(name = "price_per_night", nullable = false, precision = 10, scale = 2)
    private BigDecimal pricePerNight;

    /** MER, PISCINE, JARDIN, VILLE */
    @Column(name = "room_view", nullable = false, length = 20)
    private String view;

    @Column(name = "floor_number", nullable = false)
    private Integer floor;

    /** Liste séparée par des virgules (WIFI,CLIM,TV,...). */
    @Column(nullable = false, length = 255)
    private String amenities;

    @Column(name = "created_at", insertable = false, updatable = false)
    private LocalDateTime createdAt;

    public List<String> getAmenityList() {
        if (amenities == null || amenities.isBlank()) {
            return List.of();
        }
        return Arrays.stream(amenities.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }
}

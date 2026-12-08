package tn.hotel.reservation.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RoomDto {
    private String id;
    private String number;
    private RoomType type;
    private Integer capacity;
    /** Prix ajusté (tarification dynamique) pour la période demandée. */
    private Double pricePerNight;
    /** Tarif catalogue. */
    private Double basePricePerNight;
    private String view;
    private Integer floor;
    private List<String> amenities;
    private PricingDto pricing;
}

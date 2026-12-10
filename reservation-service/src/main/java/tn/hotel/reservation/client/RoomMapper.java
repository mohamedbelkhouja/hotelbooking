package tn.hotel.reservation.client;

import tn.hotel.reservation.dto.PriceAdjustmentDto;
import tn.hotel.reservation.dto.PricingDto;
import tn.hotel.reservation.dto.RoomDto;
import tn.hotel.reservation.dto.RoomType;
import tn.hotel.room.v1.PriceQuote;
import tn.hotel.room.v1.Room;

/** Conversion des messages gRPC de room-service vers les DTO REST. */
public final class RoomMapper {

    private RoomMapper() {
    }

    public static PricingDto toPricingDto(PriceQuote q) {
        if (q == null || q.equals(PriceQuote.getDefaultInstance())) {
            return null;
        }
        return PricingDto.builder()
                .basePricePerNight(q.getBasePricePerNight())
                .adjustedPricePerNight(q.getAdjustedPricePerNight())
                .totalAdjustmentPercent(q.getTotalAdjustmentPercent())
                .rawAdjustmentPercent(q.getRawAdjustmentPercent())
                .capped(q.getCapped())
                .adjustments(q.getAdjustmentsList().stream()
                        .map(a -> PriceAdjustmentDto.builder()
                                .code(a.getCode())
                                .label(a.getLabel())
                                .percent(a.getPercent())
                                .build())
                        .toList())
                .computedAt(q.getComputedAt())
                .build();
    }

    public static RoomDto toRoomDto(Room r) {
        return RoomDto.builder()
                .id(r.getId())
                .number(r.getNumber())
                .type(RoomType.valueOf(r.getType()))
                .capacity(r.getCapacity())
                .pricePerNight(r.getPricePerNight())
                .basePricePerNight(r.hasQuote() ? r.getQuote().getBasePricePerNight() : r.getPricePerNight())
                .view(r.getView())
                .floor(r.getFloor())
                .amenities(r.getAmenitiesList())
                .pricing(r.hasQuote() ? toPricingDto(r.getQuote()) : null)
                .build();
    }
}

package tn.hotel.room.pricing;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tn.hotel.room.entity.RoomBookingEntity;
import tn.hotel.room.entity.RoomEntity;
import tn.hotel.room.pricing.PricingModel.PricingInput;
import tn.hotel.room.pricing.PricingModel.Quote;
import tn.hotel.room.repository.RoomBookingRepository;
import tn.hotel.room.repository.RoomRepository;
import tn.hotel.room.v1.PriceAdjustment;
import tn.hotel.room.v1.PriceQuote;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Alimente le moteur de tarification avec les données réelles :
 * taux d'occupation de l'hôtel et de chaque catégorie, calculés à partir des blocages actifs.
 */
@Service
@RequiredArgsConstructor
public class PricingService {

    private final RoomRepository roomRepository;
    private final RoomBookingRepository roomBookingRepository;
    private final PricingEngine pricingEngine;
    private final Clock clock;

    /** Occupation sur une période, calculée une fois puis réutilisée pour chaque chambre. */
    public record PeriodContext(LocalDate checkIn, LocalDate checkOut, double hotelOccupancyRate,
                                Map<String, Double> categoryOccupancyRates) {
    }

    /**
     * @param excludedBookingId blocage à ignorer (celui de la réservation en cours de modification), peut être null
     */
    public PeriodContext context(LocalDate checkIn, LocalDate checkOut, String excludedBookingId) {
        List<RoomEntity> rooms = roomRepository.findAll();
        Map<String, String> typeByRoom = rooms.stream()
                .collect(Collectors.toMap(RoomEntity::getId, RoomEntity::getType));
        Map<String, Long> roomsByType = rooms.stream()
                .collect(Collectors.groupingBy(RoomEntity::getType, Collectors.counting()));

        long nights = ChronoUnit.DAYS.between(checkIn, checkOut);
        Map<String, Long> bookedNightsByType = new HashMap<>();
        long bookedNights = 0;
        for (RoomBookingEntity b : roomBookingRepository.findActiveOverlapping(checkIn, checkOut)) {
            if (Objects.equals(b.getId(), excludedBookingId)) {
                continue;
            }
            LocalDate from = b.getCheckIn().isAfter(checkIn) ? b.getCheckIn() : checkIn;
            LocalDate to = b.getCheckOut().isBefore(checkOut) ? b.getCheckOut() : checkOut;
            long overlap = Math.max(0, ChronoUnit.DAYS.between(from, to));
            bookedNights += overlap;
            bookedNightsByType.merge(typeByRoom.getOrDefault(b.getRoomId(), "?"), overlap, Long::sum);
        }

        double hotelRate = rooms.isEmpty() ? 0 : (double) bookedNights / (rooms.size() * nights);
        Map<String, Double> typeRates = roomsByType.keySet().stream().collect(Collectors.toMap(Function.identity(),
                type -> (double) bookedNightsByType.getOrDefault(type, 0L) / (roomsByType.get(type) * nights)));

        return new PeriodContext(checkIn, checkOut, Math.min(1.0, hotelRate), typeRates);
    }

    public Quote quote(RoomEntity room, PeriodContext ctx) {
        return pricingEngine.quote(new PricingInput(
                room.getPricePerNight(),
                room.getType(),
                ctx.checkIn(),
                ctx.checkOut(),
                LocalDate.now(clock),
                ctx.hotelOccupancyRate(),
                Math.min(1.0, ctx.categoryOccupancyRates().getOrDefault(room.getType(), 0.0))));
    }

    public PriceQuote toProto(Quote q) {
        return PriceQuote.newBuilder()
                .setBasePricePerNight(q.basePricePerNight().doubleValue())
                .setAdjustedPricePerNight(q.adjustedPricePerNight().doubleValue())
                .setTotalAdjustmentPercent(q.totalAdjustmentPercent())
                .setRawAdjustmentPercent(q.rawAdjustmentPercent())
                .setCapped(q.capped())
                .addAllAdjustments(q.adjustments().stream()
                        .map(a -> PriceAdjustment.newBuilder()
                                .setCode(a.code())
                                .setLabel(a.label())
                                .setPercent(a.percent())
                                .build())
                        .toList())
                .setComputedAt(OffsetDateTime.now(clock).toString())
                .build();
    }
}

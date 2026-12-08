package tn.hotel.room.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tn.hotel.room.entity.RoomBookingEntity;
import tn.hotel.room.entity.RoomEntity;
import tn.hotel.room.pricing.PricingModel.Quote;
import tn.hotel.room.pricing.PricingService;
import tn.hotel.room.repository.RoomBookingRepository;
import tn.hotel.room.repository.RoomRepository;

import java.time.LocalDate;
import java.util.Optional;

/**
 * Blocage et libération des chambres.
 * Le verrou pessimiste sur la ligne de la chambre garantit qu'entre la vérification
 * des chevauchements et l'insertion du blocage, aucune autre transaction ne peut
 * bloquer la même chambre (pas de double réservation, même en concurrence).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RoomBookingService {

    public static final String ACTIVE = "ACTIVE";
    public static final String CANCELLED = "CANCELLED";

    private final RoomRepository roomRepository;
    private final RoomBookingRepository roomBookingRepository;
    private final PricingService pricingService;

    /** quote est null si la chambre n'existe pas ou si les dates sont invalides. */
    public record ReserveResult(boolean reserved, Quote quote, String reason) {
        static ReserveResult refused(Quote quote, String reason) {
            return new ReserveResult(false, quote, reason);
        }
    }

    @Transactional
    public ReserveResult reserve(String reservationId, String roomId, LocalDate checkIn, LocalDate checkOut) {
        if (reservationId == null || reservationId.isBlank()) {
            return ReserveResult.refused(null, "reservation_id is required");
        }
        if (!checkOut.isAfter(checkIn)) {
            return ReserveResult.refused(null, "checkOut date must be after checkIn date");
        }

        Optional<RoomEntity> optionalRoom = roomRepository.findByIdForUpdate(roomId);
        if (optionalRoom.isEmpty()) {
            return ReserveResult.refused(null, "Room not found with id: " + roomId);
        }
        RoomEntity room = optionalRoom.get();
        // Prix dynamique calculé sous le verrou, en ignorant le blocage de cette même réservation :
        // c'est ce devis qui sera figé dans la réservation.
        Quote quote = pricingService.quote(room, pricingService.context(checkIn, checkOut, reservationId));

        // On exclut le blocage de cette même réservation (cas d'une modification de dates)
        boolean overlaps = !roomBookingRepository
                .findOverlappingBookingsExcluding(roomId, checkIn, checkOut, reservationId)
                .isEmpty();
        if (overlaps) {
            return ReserveResult.refused(quote, "Room is already booked for the selected period");
        }

        RoomBookingEntity booking = roomBookingRepository.findById(reservationId)
                .orElseGet(() -> RoomBookingEntity.builder().id(reservationId).build());
        booking.setRoomId(roomId);
        booking.setCheckIn(checkIn);
        booking.setCheckOut(checkOut);
        booking.setStatus(ACTIVE);
        roomBookingRepository.save(booking);

        log.info("Room {} blocked for reservation {} ({} -> {})", roomId, reservationId, checkIn, checkOut);
        return new ReserveResult(true, quote, "");
    }

    @Transactional
    public boolean release(String reservationId) {
        return roomBookingRepository.findById(reservationId)
                .filter(b -> ACTIVE.equals(b.getStatus()))
                .map(b -> {
                    b.setStatus(CANCELLED);
                    roomBookingRepository.save(b);
                    log.info("Room {} released for reservation {}", b.getRoomId(), reservationId);
                    return true;
                })
                .orElse(false);
    }
}

package tn.hotel.room.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tn.hotel.room.entity.RoomBookingEntity;
import tn.hotel.room.entity.RoomEntity;
import tn.hotel.room.repository.RoomBookingRepository;
import tn.hotel.room.repository.RoomRepository;
import tn.hotel.room.v1.DailyOccupancy;
import tn.hotel.room.v1.OccupancyResponse;
import tn.hotel.room.v1.TypeOccupancy;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Occupation réelle de l'hôtel, calculée à partir des blocages actifs (room_bookings).
 * Une chambre est « occupée » pour une nuit si un blocage actif couvre cette nuit.
 */
@Service
@RequiredArgsConstructor
public class OccupancyService {

    private final RoomRepository roomRepository;
    private final RoomBookingRepository roomBookingRepository;
    private final Clock clock;

    @Transactional(readOnly = true)
    public OccupancyResponse occupancy(LocalDate requestedDate, int requestedDays) {
        LocalDate date = requestedDate != null ? requestedDate : LocalDate.now(clock);
        int days = requestedDays > 0 ? Math.min(requestedDays, 90) : 14;
        LocalDate horizonEnd = date.plusDays(days);

        List<RoomEntity> rooms = roomRepository.findAll();
        List<RoomBookingEntity> bookings = roomBookingRepository.findActiveOverlapping(date, horizonEnd);
        int total = rooms.size();

        Set<String> occupiedTonight = roomsBookedOn(bookings, date);
        Set<String> upcoming = bookings.stream()
                .filter(b -> b.getCheckIn().isAfter(date) && !occupiedTonight.contains(b.getRoomId()))
                .map(RoomBookingEntity::getRoomId)
                .collect(Collectors.toSet());

        OccupancyResponse.Builder out = OccupancyResponse.newBuilder()
                .setDate(date.toString())
                .setTotalRooms(total)
                .setOccupiedRooms(occupiedTonight.size())
                .setAvailableRooms(total - occupiedTonight.size())
                .setUpcomingReservedRooms(upcoming.size())
                .setOccupancyRate(total == 0 ? 0 : (double) occupiedTonight.size() / total)
                .setComputedAt(OffsetDateTime.now(clock).toString());

        for (LocalDate d = date; d.isBefore(horizonEnd); d = d.plusDays(1)) {
            int booked = roomsBookedOn(bookings, d).size();
            out.addDaily(DailyOccupancy.newBuilder()
                    .setDate(d.toString())
                    .setBookedRooms(booked)
                    .setAvailableRooms(total - booked)
                    .setOccupancyRate(total == 0 ? 0 : (double) booked / total)
                    .build());
        }

        Map<String, List<RoomEntity>> byType = rooms.stream()
                .collect(Collectors.groupingBy(RoomEntity::getType, TreeMap::new, Collectors.toList()));
        byType.forEach((type, list) -> out.addByType(TypeOccupancy.newBuilder()
                .setType(type)
                .setTotalRooms(list.size())
                .setOccupiedRooms((int) list.stream().filter(r -> occupiedTonight.contains(r.getId())).count())
                .build()));

        return out.build();
    }

    private static Set<String> roomsBookedOn(List<RoomBookingEntity> bookings, LocalDate night) {
        Set<String> ids = new HashSet<>();
        for (RoomBookingEntity b : bookings) {
            if (!b.getCheckIn().isAfter(night) && b.getCheckOut().isAfter(night)) {
                ids.add(b.getRoomId());
            }
        }
        return ids;
    }
}

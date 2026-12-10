package tn.hotel.reservation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.hotel.reservation.auth.AccessGuard;
import tn.hotel.reservation.client.RoomGrpcClient;
import tn.hotel.reservation.dto.RecommendationsDto;
import tn.hotel.reservation.dto.RoomDto;
import tn.hotel.reservation.dto.RoomType;
import tn.hotel.reservation.exception.BadRequestException;
import tn.hotel.reservation.service.RecommendationService;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/rooms")
@RequiredArgsConstructor
@Tag(name = "Rooms", description = "Consultation des chambres via gRPC (prix dynamique, recommandation)")
public class RoomController {

    private final RoomGrpcClient roomGrpcClient;
    private final RecommendationService recommendationService;
    private final AccessGuard accessGuard;

    @GetMapping("/available")
    @Operation(summary = "Chambres disponibles sur une période, avec prix initial, prix ajusté et raisons")
    public ResponseEntity<List<RoomDto>> listAvailableRooms(
            @RequestParam("checkIn") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam("checkOut") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut,
            @RequestParam(name = "type", required = false) RoomType type,
            @RequestParam(name = "minCapacity", required = false) Integer minCapacity) {

        if (!checkOut.isAfter(checkIn)) {
            throw new BadRequestException("checkOut date must be strictly after checkIn date");
        }

        List<RoomDto> rooms = roomGrpcClient.streamAvailableRooms(checkIn, checkOut, type, minCapacity);
        return ResponseEntity.ok(rooms);
    }

    @GetMapping("/recommendations")
    @Operation(summary = "Recommandation de chambres : score pondéré /100 et explication par critère (gRPC RecommendRooms)")
    public RecommendationsDto recommend(
            @RequestParam("checkIn") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam("checkOut") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut,
            @RequestParam(name = "clientId", required = false) UUID clientId,
            @RequestParam(name = "guests", required = false) Integer guests,
            @RequestParam(name = "budget", required = false) Double budgetPerNight,
            @RequestParam(name = "view", required = false) String view,
            @RequestParam(name = "floor", required = false) Integer floor,
            @RequestParam(name = "amenities", required = false) List<String> amenities,
            @RequestParam(name = "type", required = false) RoomType type,
            @RequestParam(name = "limit", required = false) Integer limit) {

        if (!checkOut.isAfter(checkIn)) {
            throw new BadRequestException("checkOut date must be strictly after checkIn date");
        }
        if (clientId != null) {
            // l'historique d'un client n'est utilisé que par lui-même ou par le personnel
            accessGuard.requireClient(clientId);
        }
        return recommendationService.recommend(checkIn, checkOut, clientId, guests, budgetPerNight, view, floor,
                amenities, type, limit);
    }
}

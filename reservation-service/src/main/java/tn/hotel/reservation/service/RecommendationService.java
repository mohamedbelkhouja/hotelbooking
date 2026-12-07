package tn.hotel.reservation.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tn.hotel.reservation.client.RoomGrpcClient;
import tn.hotel.reservation.client.RoomMapper;
import tn.hotel.reservation.dto.*;
import tn.hotel.reservation.entity.ReservationEntity;
import tn.hotel.reservation.exception.ResourceNotFoundException;
import tn.hotel.reservation.repository.ClientRepository;
import tn.hotel.reservation.repository.ReservationRepository;
import tn.hotel.room.v1.RecommendationRequest;
import tn.hotel.room.v1.RecommendationResponse;
import tn.hotel.room.v1.RoomRecommendation;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Recommandation : reservation-service fournit l'historique réel du client (chambres de ses séjours
 * non annulés) et délègue le scoring à room-service via gRPC RecommendRooms.
 */
@Service
@RequiredArgsConstructor
public class RecommendationService {

    private final RoomGrpcClient roomGrpcClient;
    private final ClientRepository clientRepository;
    private final ReservationRepository reservationRepository;

    @Transactional(readOnly = true)
    public RecommendationsDto recommend(LocalDate checkIn, LocalDate checkOut, UUID clientId, Integer guests,
                                        Double budget, String view, Integer floor, List<String> amenities,
                                        RoomType type, Integer limit) {
        RecommendationRequest.Builder request = RecommendationRequest.newBuilder()
                .setCheckIn(checkIn.toString())
                .setCheckOut(checkOut.toString());
        if (guests != null) request.setGuests(guests);
        if (budget != null) request.setBudgetPerNight(budget);
        if (view != null && !view.isBlank()) request.setPreferredView(view.trim().toUpperCase(Locale.ROOT));
        if (floor != null) request.setPreferredFloor(floor);
        if (type != null) request.setRoomType(type.name());
        if (limit != null) request.setLimit(limit);
        if (amenities != null) {
            amenities.stream().map(a -> a.trim().toUpperCase(Locale.ROOT)).filter(a -> !a.isEmpty())
                    .forEach(request::addRequiredAmenities);
        }
        if (clientId != null) {
            if (!clientRepository.existsById(clientId)) {
                throw new ResourceNotFoundException("Client not found with ID: " + clientId);
            }
            reservationRepository.findByClientId(clientId).stream()
                    .filter(r -> !ReservationStatus.ANNULEE.name().equals(r.getStatus()))
                    .map(ReservationEntity::getRoomId)
                    .forEach(request::addHistoryRoomIds);
        }

        RecommendationResponse response = roomGrpcClient.recommendRooms(request.build());
        List<RoomRecommendationDto> recs = new ArrayList<>();
        int rank = 1;
        for (RoomRecommendation r : response.getRecommendationsList()) {
            recs.add(RoomRecommendationDto.builder()
                    .rank(rank++)
                    .score(r.getScore())
                    .scoreLabel(r.getScore() + "/100")
                    .summary(r.getSummary())
                    .room(RoomMapper.toRoomDto(r.getRoom()))
                    .details(r.getDetailsList().stream().map(d -> ScoreDetailDto.builder()
                            .criterion(d.getCriterion())
                            .weight(d.getWeight())
                            .points(d.getPoints())
                            .applicable(d.getApplicable())
                            .explanation(d.getExplanation())
                            .build()).toList())
                    .build());
        }
        return RecommendationsDto.builder()
                .profileSummary(response.getProfileSummary())
                .candidatesEvaluated(response.getCandidatesEvaluated())
                .recommendations(recs)
                .build();
    }
}

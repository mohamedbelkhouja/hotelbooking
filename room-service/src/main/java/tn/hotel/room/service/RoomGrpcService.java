package tn.hotel.room.service;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.devh.boot.grpc.server.service.GrpcService;
import tn.hotel.room.entity.RoomEntity;
import tn.hotel.room.pricing.PricingModel.Quote;
import tn.hotel.room.pricing.PricingService;
import tn.hotel.room.recommendation.RecommendationEngine;
import tn.hotel.room.recommendation.RecommendationEngine.Candidate;
import tn.hotel.room.recommendation.RecommendationEngine.History;
import tn.hotel.room.recommendation.RecommendationEngine.Preferences;
import tn.hotel.room.repository.RoomBookingRepository;
import tn.hotel.room.repository.RoomRepository;
import tn.hotel.room.v1.*;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@GrpcService
@RequiredArgsConstructor
public class RoomGrpcService extends RoomServiceGrpc.RoomServiceImplBase {

    private final RoomRepository roomRepository;
    private final RoomBookingRepository roomBookingRepository;
    private final RoomBookingService roomBookingService;
    private final PricingService pricingService;
    private final RecommendationEngine recommendationEngine;
    private final OccupancyService occupancyService;

    @Override
    public void checkAvailability(CheckAvailabilityRequest request,
                                  StreamObserver<CheckAvailabilityResponse> responseObserver) {
        log.info("Received checkAvailability request for room_id: {}, period: {} to {}",
                request.getRoomId(), request.getCheckIn(), request.getCheckOut());
        try {
            LocalDate checkIn = LocalDate.parse(request.getCheckIn());
            LocalDate checkOut = LocalDate.parse(request.getCheckOut());

            if (!checkOut.isAfter(checkIn)) {
                reply(responseObserver, unavailable("checkOut date must be after checkIn date"));
                return;
            }

            Optional<RoomEntity> optionalRoom = roomRepository.findById(request.getRoomId());
            if (optionalRoom.isEmpty()) {
                reply(responseObserver, unavailable("Room not found with id: " + request.getRoomId()));
                return;
            }

            RoomEntity room = optionalRoom.get();
            Quote quote = pricingService.quote(room, pricingService.context(checkIn, checkOut, null));
            boolean booked = !roomBookingRepository.findOverlappingBookings(room.getId(), checkIn, checkOut).isEmpty();

            reply(responseObserver, CheckAvailabilityResponse.newBuilder()
                    .setAvailable(!booked)
                    .setPricePerNight(quote.adjustedPricePerNight().doubleValue())
                    .setReason(booked ? "Room is already booked for the selected period" : "")
                    .setQuote(pricingService.toProto(quote))
                    .build());
        } catch (DateTimeParseException e) {
            log.error("Date format error in checkAvailability: {}", e.getMessage());
            reply(responseObserver, unavailable("Invalid date format. Expected yyyy-MM-dd"));
        } catch (Exception e) {
            log.error("Error processing checkAvailability", e);
            responseObserver.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void reserveRoom(ReserveRoomRequest request,
                            StreamObserver<ReserveRoomResponse> responseObserver) {
        log.info("Received reserveRoom request: reservation {}, room {}, period {} to {}",
                request.getReservationId(), request.getRoomId(), request.getCheckIn(), request.getCheckOut());
        try {
            RoomBookingService.ReserveResult result = roomBookingService.reserve(
                    request.getReservationId(),
                    request.getRoomId(),
                    LocalDate.parse(request.getCheckIn()),
                    LocalDate.parse(request.getCheckOut()));

            ReserveRoomResponse.Builder response = ReserveRoomResponse.newBuilder()
                    .setReserved(result.reserved())
                    .setReason(result.reason());
            if (result.quote() != null) {
                response.setPricePerNight(result.quote().adjustedPricePerNight().doubleValue())
                        .setQuote(pricingService.toProto(result.quote()));
            }
            reply(responseObserver, response.build());
        } catch (DateTimeParseException e) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("Invalid date format. Expected yyyy-MM-dd")
                    .asRuntimeException());
        } catch (Exception e) {
            log.error("Error processing reserveRoom", e);
            responseObserver.onError(Status.INTERNAL
                    .withDescription("reserveRoom failed: " + e.getMessage())
                    .asRuntimeException());
        }
    }

    @Override
    public void releaseRoom(ReleaseRoomRequest request,
                            StreamObserver<ReleaseRoomResponse> responseObserver) {
        log.info("Received releaseRoom request for reservation {}", request.getReservationId());
        try {
            boolean released = roomBookingService.release(request.getReservationId());
            reply(responseObserver, ReleaseRoomResponse.newBuilder().setReleased(released).build());
        } catch (Exception e) {
            log.error("Error processing releaseRoom", e);
            responseObserver.onError(Status.INTERNAL
                    .withDescription("releaseRoom failed: " + e.getMessage())
                    .asRuntimeException());
        }
    }

    @Override
    public void streamAvailableRooms(AvailableRoomsRequest request,
                                     StreamObserver<Room> responseObserver) {
        log.info("Received streamAvailableRooms request for period: {} to {}, type: {}, min_capacity: {}",
                request.getCheckIn(), request.getCheckOut(), request.getType(), request.getMinCapacity());
        try {
            LocalDate checkIn = LocalDate.parse(request.getCheckIn());
            LocalDate checkOut = LocalDate.parse(request.getCheckOut());
            if (!checkOut.isAfter(checkIn)) {
                responseObserver.onError(Status.INVALID_ARGUMENT
                        .withDescription("checkOut date must be after checkIn date").asRuntimeException());
                return;
            }

            String type = request.getType().isBlank() ? null : request.getType();
            Integer minCapacity = request.getMinCapacity() > 0 ? request.getMinCapacity() : null;

            List<RoomEntity> availableRooms = roomRepository.findAvailableRooms(checkIn, checkOut, type, minCapacity);
            PricingService.PeriodContext ctx = pricingService.context(checkIn, checkOut, null);

            for (RoomEntity r : availableRooms) {
                responseObserver.onNext(toProto(r, pricingService.quote(r, ctx)));
            }
            responseObserver.onCompleted();
            log.info("Streamed {} available rooms successfully", availableRooms.size());
        } catch (DateTimeParseException e) {
            log.error("Date format error in streamAvailableRooms: {}", e.getMessage());
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("Invalid date format. Expected yyyy-MM-dd")
                    .asRuntimeException());
        } catch (Exception e) {
            log.error("Error streaming available rooms", e);
            responseObserver.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void recommendRooms(RecommendationRequest request,
                               StreamObserver<RecommendationResponse> responseObserver) {
        log.info("Received recommendRooms request: {} -> {}, guests {}, budget {}, view '{}', floor {}, amenities {}, history {}",
                request.getCheckIn(), request.getCheckOut(), request.getGuests(), request.getBudgetPerNight(),
                request.getPreferredView(), request.getPreferredFloor(), request.getRequiredAmenitiesList(),
                request.getHistoryRoomIdsCount());
        try {
            LocalDate checkIn = LocalDate.parse(request.getCheckIn());
            LocalDate checkOut = LocalDate.parse(request.getCheckOut());
            if (!checkOut.isAfter(checkIn)) {
                responseObserver.onError(Status.INVALID_ARGUMENT
                        .withDescription("checkOut date must be after checkIn date").asRuntimeException());
                return;
            }

            // Disponibilité : filtre éliminatoire
            List<RoomEntity> available = roomRepository.findAvailableRooms(checkIn, checkOut, null, null);
            PricingService.PeriodContext ctx = pricingService.context(checkIn, checkOut, null);
            Map<String, Quote> quotes = available.stream()
                    .collect(Collectors.toMap(RoomEntity::getId, r -> pricingService.quote(r, ctx)));
            Map<String, RoomEntity> roomsById = available.stream()
                    .collect(Collectors.toMap(RoomEntity::getId, Function.identity()));

            List<Candidate> candidates = available.stream()
                    .map(r -> toCandidate(r, quotes.get(r.getId()).adjustedPricePerNight().doubleValue()))
                    .toList();

            // Historique : chambres des séjours précédents (une entrée par séjour)
            Map<String, RoomEntity> allRooms = roomRepository.findAll().stream()
                    .collect(Collectors.toMap(RoomEntity::getId, Function.identity()));
            History history = new History(request.getHistoryRoomIdsList().stream()
                    .map(allRooms::get)
                    .filter(r -> r != null)
                    .map(r -> toCandidate(r, r.getPricePerNight().doubleValue()))
                    .toList());

            Preferences prefs = new Preferences(
                    request.getGuests() > 0 ? request.getGuests() : null,
                    request.getBudgetPerNight() > 0 ? request.getBudgetPerNight() : null,
                    request.getPreferredView().isBlank() ? null : request.getPreferredView(),
                    request.getPreferredFloor() > 0 ? request.getPreferredFloor() : null,
                    new HashSet<>(request.getRequiredAmenitiesList()),
                    request.getRoomType().isBlank() ? null : request.getRoomType());

            List<RecommendationEngine.Recommendation> results =
                    recommendationEngine.recommend(candidates, prefs, history, request.getLimit());

            RecommendationResponse.Builder response = RecommendationResponse.newBuilder()
                    .setProfileSummary(recommendationEngine.profileSummary(history))
                    .setCandidatesEvaluated(candidates.size());
            for (RecommendationEngine.Recommendation rec : results) {
                RoomEntity room = roomsById.get(rec.room().id());
                response.addRecommendations(RoomRecommendation.newBuilder()
                        .setRoom(toProto(room, quotes.get(room.getId())))
                        .setScore(rec.score())
                        .setSummary(rec.summary())
                        .addAllDetails(rec.details().stream().map(d -> ScoreDetail.newBuilder()
                                .setCriterion(d.criterion())
                                .setWeight(d.weight())
                                .setPoints(d.points())
                                .setApplicable(d.applicable())
                                .setExplanation(d.explanation())
                                .build()).toList())
                        .build());
            }
            reply(responseObserver, response.build());
        } catch (DateTimeParseException e) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("Invalid date format. Expected yyyy-MM-dd").asRuntimeException());
        } catch (Exception e) {
            log.error("Error processing recommendRooms", e);
            responseObserver.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    @Override
    public void getOccupancy(OccupancyRequest request, StreamObserver<OccupancyResponse> responseObserver) {
        try {
            LocalDate date = request.getDate().isBlank() ? null : LocalDate.parse(request.getDate());
            reply(responseObserver, occupancyService.occupancy(date, request.getDays()));
        } catch (DateTimeParseException e) {
            responseObserver.onError(Status.INVALID_ARGUMENT
                    .withDescription("Invalid date format. Expected yyyy-MM-dd").asRuntimeException());
        } catch (Exception e) {
            log.error("Error processing getOccupancy", e);
            responseObserver.onError(Status.INTERNAL.withDescription(e.getMessage()).asRuntimeException());
        }
    }

    private Room toProto(RoomEntity r, Quote quote) {
        return Room.newBuilder()
                .setId(r.getId())
                .setNumber(r.getNumber())
                .setType(r.getType())
                .setCapacity(r.getCapacity())
                .setPricePerNight(quote.adjustedPricePerNight().doubleValue())
                .setView(r.getView())
                .setFloor(r.getFloor())
                .addAllAmenities(r.getAmenityList())
                .setQuote(pricingService.toProto(quote))
                .build();
    }

    private static Candidate toCandidate(RoomEntity r, double price) {
        return new Candidate(r.getId(), r.getNumber(), r.getType(), r.getCapacity(),
                r.getView().toUpperCase(Locale.ROOT), r.getFloor(),
                r.getAmenityList().stream().map(a -> a.toUpperCase(Locale.ROOT)).collect(Collectors.toSet()),
                price);
    }

    private static CheckAvailabilityResponse unavailable(String reason) {
        return CheckAvailabilityResponse.newBuilder()
                .setAvailable(false)
                .setPricePerNight(0.0)
                .setReason(reason)
                .build();
    }

    private static <T> void reply(StreamObserver<T> observer, T value) {
        observer.onNext(value);
        observer.onCompleted();
    }
}

package tn.hotel.reservation.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tn.hotel.reservation.dto.ReservationStatus;
import tn.hotel.reservation.repository.ReservationRepository;

import java.util.UUID;

/**
 * Niveau de fidélité calculé à partir des données réelles : nombre de séjours confirmés.
 * BRONZE (< argent), ARGENT (>= loyalty.silver-min-stays), OR (>= loyalty.gold-min-stays).
 */
@Service
public class LoyaltyService {

    public record Loyalty(String tier, int rank, long confirmedStays) {
    }

    private final ReservationRepository reservationRepository;
    private final int silverMinStays;
    private final int goldMinStays;

    public LoyaltyService(ReservationRepository reservationRepository,
                          @Value("${loyalty.silver-min-stays:2}") int silverMinStays,
                          @Value("${loyalty.gold-min-stays:5}") int goldMinStays) {
        this.reservationRepository = reservationRepository;
        this.silverMinStays = silverMinStays;
        this.goldMinStays = goldMinStays;
    }

    public Loyalty of(UUID clientId) {
        long stays = reservationRepository.countByClientIdAndStatus(clientId, ReservationStatus.CONFIRMEE.name());
        return tierFor(stays, silverMinStays, goldMinStays);
    }

    public static Loyalty tierFor(long confirmedStays, int silverMinStays, int goldMinStays) {
        if (confirmedStays >= goldMinStays) {
            return new Loyalty("OR", 3, confirmedStays);
        }
        if (confirmedStays >= silverMinStays) {
            return new Loyalty("ARGENT", 2, confirmedStays);
        }
        return new Loyalty("BRONZE", 1, confirmedStays);
    }
}

package tn.hotel.reservation.waitlist;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.UUID;

/** Expire les propositions sans réponse : la chambre est libérée et proposée au client suivant. */
@Slf4j
@Component
@RequiredArgsConstructor
public class WaitlistExpiryJob {

    private final WaitlistOfferRepository offerRepository;
    private final WaitlistService waitlistService;

    @Scheduled(fixedDelayString = "${waitlist.expiry-check-interval-ms:5000}")
    public void expireOffers() {
        for (UUID offerId : offerRepository.findExpiredIds(LocalDateTime.now())) {
            try {
                waitlistService.expire(offerId); // une transaction par proposition
            } catch (Exception e) {
                log.warn("Could not expire offer {} (will retry): {}", offerId, e.getMessage());
            }
        }
    }
}

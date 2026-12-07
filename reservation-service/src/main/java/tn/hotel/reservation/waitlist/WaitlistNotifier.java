package tn.hotel.reservation.waitlist;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Envoi de la proposition au client.
 * Aucun serveur SMTP / SMS n'est configuré dans ce projet : la notification est journalisée
 * (et l'événement WAITLIST_OFFER_CREATED est publié sur Kafka, prêt à être consommé par un
 * service de notification réel). Le client consulte et répond via l'API /api/v1/waitlist.
 */
@Slf4j
@Component
public class WaitlistNotifier {

    public void notifyOffer(WaitlistEntryEntity entry, WaitlistOfferEntity offer) {
        log.info("[NOTIFICATION -> {} / {}] Une chambre est disponible pour vous : chambre {} du {} au {} à {} €/nuit. "
                        + "Proposition valable jusqu'au {}. Accepter : POST /api/v1/waitlist/offers/{}/accept — "
                        + "Refuser : POST /api/v1/waitlist/offers/{}/decline",
                entry.getContactEmail(), entry.getContactPhone() != null ? entry.getContactPhone() : "-",
                offer.getRoomId(), offer.getCheckIn(), offer.getCheckOut(), offer.getPricePerNight(),
                offer.getExpiresAt(), offer.getId(), offer.getId());
    }
}

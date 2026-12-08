package tn.hotel.reservation.events;

import java.util.Set;

/** Événements métier publiés sur le topic Kafka hotel.events. */
public final class EventTypes {

    public static final String TOPIC = "hotel.events";

    public static final String RESERVATION_CREATED = "RESERVATION_CREATED";
    public static final String RESERVATION_UPDATED = "RESERVATION_UPDATED";
    public static final String RESERVATION_CONFIRMED = "RESERVATION_CONFIRMED";
    public static final String RESERVATION_CANCELLED = "RESERVATION_CANCELLED";

    public static final String INVOICE_PENDING = "INVOICE_PENDING";
    public static final String INVOICE_ISSUED = "INVOICE_ISSUED";

    public static final String WAITLIST_JOINED = "WAITLIST_JOINED";
    public static final String WAITLIST_OFFER_CREATED = "WAITLIST_OFFER_CREATED";
    public static final String WAITLIST_OFFER_ACCEPTED = "WAITLIST_OFFER_ACCEPTED";
    public static final String WAITLIST_OFFER_DECLINED = "WAITLIST_OFFER_DECLINED";
    public static final String WAITLIST_OFFER_EXPIRED = "WAITLIST_OFFER_EXPIRED";
    public static final String WAITLIST_OFFER_CANCELLED = "WAITLIST_OFFER_CANCELLED";

    /** Événements qui libèrent une chambre sur une période : la liste d'attente doit réagir. */
    public static final Set<String> ROOM_FREED = Set.of(
            RESERVATION_CANCELLED, WAITLIST_OFFER_DECLINED, WAITLIST_OFFER_EXPIRED, WAITLIST_OFFER_CANCELLED);

    private EventTypes() {
    }
}

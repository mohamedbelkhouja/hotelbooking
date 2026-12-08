package tn.hotel.dashboard;

import com.fasterxml.jackson.databind.JsonNode;

/** Libellé lisible d'un événement métier pour le flux du dashboard. */
final class EventSummary {

    private EventSummary() {
    }

    static String of(JsonNode e) {
        String room = e.path("roomId").asText("?");
        String period = e.path("checkIn").asText("") + " → " + e.path("checkOut").asText("");
        return switch (e.path("eventType").asText()) {
            case "RESERVATION_CREATED" -> "Réservation créée, chambre " + room + " (" + period + ")";
            case "RESERVATION_UPDATED" -> "Réservation modifiée, chambre " + room + " (" + period + ")";
            case "RESERVATION_CONFIRMED" -> "Réservation confirmée, chambre " + room;
            case "RESERVATION_CANCELLED" -> "Réservation annulée : chambre " + room + " libérée (" + period + ")";
            case "INVOICE_PENDING" -> "Facture en attente : billing indisponible";
            case "INVOICE_ISSUED" -> "Facture émise " + e.path("invoiceId").asText("");
            case "WAITLIST_JOINED" -> "Inscription en liste d'attente (" + period + ")";
            case "WAITLIST_OFFER_CREATED" -> "Proposition envoyée : chambre " + room + " (" + period + ")";
            case "WAITLIST_OFFER_ACCEPTED" -> "Proposition acceptée : chambre " + room;
            case "WAITLIST_OFFER_DECLINED" -> "Proposition refusée : chambre " + room + " remise en jeu";
            case "WAITLIST_OFFER_EXPIRED" -> "Proposition expirée : chambre " + room + " remise en jeu";
            case "WAITLIST_OFFER_CANCELLED" -> "Proposition annulée : chambre " + room + " remise en jeu";
            default -> e.path("eventType").asText();
        };
    }
}

package tn.hotel.reservation.auth;

/** Acteurs du système. */
public enum Role {
    /** Client de l'hôtel : n'accède qu'à ses propres données. */
    CLIENT,
    /** Personnel de réception : gère tous les clients et toutes les réservations. */
    RECEPTIONNISTE,
    /** Administrateur : droits du réceptionniste + gestion des comptes. */
    ADMIN;

    public boolean isStaff() {
        return this == RECEPTIONNISTE || this == ADMIN;
    }
}

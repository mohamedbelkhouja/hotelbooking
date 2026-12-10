package tn.hotel.reservation.exception;

/** Identifiants invalides ou utilisateur non connecté (HTTP 401). */
public class UnauthorizedException extends RuntimeException {
    public UnauthorizedException(String message) {
        super(message);
    }
}

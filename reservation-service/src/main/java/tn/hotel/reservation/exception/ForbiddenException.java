package tn.hotel.reservation.exception;

/** L'utilisateur connecté n'a pas le droit d'accéder à cette ressource (HTTP 403). */
public class ForbiddenException extends RuntimeException {
    public ForbiddenException(String message) {
        super(message);
    }
}

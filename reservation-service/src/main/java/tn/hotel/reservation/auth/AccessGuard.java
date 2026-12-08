package tn.hotel.reservation.auth;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tn.hotel.reservation.exception.ForbiddenException;
import tn.hotel.reservation.exception.UnauthorizedException;
import tn.hotel.reservation.repository.ReservationRepository;
import tn.hotel.reservation.waitlist.WaitlistEntryRepository;
import tn.hotel.reservation.waitlist.WaitlistOfferRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Contrôle de propriété : le personnel (RECEPTIONNISTE, ADMIN) accède à tout,
 * un CLIENT uniquement à ses propres données (client, réservations, liste d'attente, propositions).
 * Une ressource inexistante n'est pas refusée ici : le service métier renverra 404.
 */
@Component
@RequiredArgsConstructor
public class AccessGuard {

    private final ReservationRepository reservationRepository;
    private final WaitlistEntryRepository entryRepository;
    private final WaitlistOfferRepository offerRepository;

    /** Utilisateur connecté, lu dans le jeton JWT. */
    public record CurrentUser(UUID userId, String username, Role role, UUID clientId) {
        public boolean isStaff() {
            return role.isStaff();
        }
    }

    public static Optional<CurrentUser> current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (!(auth instanceof JwtAuthenticationToken token)) {
            return Optional.empty();
        }
        var jwt = token.getToken();
        String role = jwt.getClaimAsString(JwtService.CLAIM_ROLE);
        String uid = jwt.getClaimAsString(JwtService.CLAIM_USER_ID);
        String clientId = jwt.getClaimAsString(JwtService.CLAIM_CLIENT_ID);
        if (role == null || uid == null) {
            return Optional.empty();
        }
        return Optional.of(new CurrentUser(UUID.fromString(uid), jwt.getSubject(), Role.valueOf(role),
                clientId == null ? null : UUID.fromString(clientId)));
    }

    public static CurrentUser requireUser() {
        return current().orElseThrow(() -> new UnauthorizedException(
                "Authentication required: log in via POST /api/v1/auth/login"));
    }

    public void requireStaff() {
        if (!requireUser().isStaff()) {
            throw new ForbiddenException("Reserved to hotel staff (RECEPTIONNISTE, ADMIN)");
        }
    }

    public void requireClient(UUID clientId) {
        CurrentUser user = requireUser();
        if (user.isStaff()) {
            return;
        }
        if (clientId == null || !clientId.equals(user.clientId())) {
            throw new ForbiddenException("You can only access your own client data");
        }
    }

    @Transactional(readOnly = true)
    public void requireReservation(UUID reservationId) {
        if (requireUser().isStaff()) {
            return;
        }
        reservationRepository.findById(reservationId).ifPresent(r -> requireClient(r.getClientId()));
    }

    @Transactional(readOnly = true)
    public void requireWaitlistEntry(UUID entryId) {
        if (requireUser().isStaff()) {
            return;
        }
        entryRepository.findById(entryId).ifPresent(e -> requireClient(e.getClientId()));
    }

    @Transactional(readOnly = true)
    public void requireWaitlistOffer(UUID offerId) {
        if (requireUser().isStaff()) {
            return;
        }
        offerRepository.findById(offerId).ifPresent(o -> requireWaitlistEntry(o.getEntryId()));
    }
}

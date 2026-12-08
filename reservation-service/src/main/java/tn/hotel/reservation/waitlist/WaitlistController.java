package tn.hotel.reservation.waitlist;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.hotel.reservation.auth.AccessGuard;
import tn.hotel.reservation.dto.ReservationDto;
import tn.hotel.reservation.dto.WaitlistEntryDto;
import tn.hotel.reservation.dto.WaitlistJoinDto;
import tn.hotel.reservation.dto.WaitlistOfferDto;

import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@Tag(name = "Waitlist", description = "Liste d'attente intelligente (Kafka)")
public class WaitlistController {

    private final WaitlistService waitlistService;
    private final AccessGuard accessGuard;

    @PostMapping("/api/v1/waitlist")
    @Operation(summary = "Rejoindre la liste d'attente (seulement si aucune chambre n'est disponible)")
    public ResponseEntity<WaitlistEntryDto> join(@Valid @RequestBody WaitlistJoinDto input) {
        accessGuard.requireClient(input.getClientId());
        return ResponseEntity.status(HttpStatus.CREATED).body(waitlistService.join(input));
    }

    @GetMapping("/api/v1/waitlist")
    @Operation(summary = "Inscriptions actives, par ordre de priorité - personnel")
    public List<WaitlistEntryDto> listActive() {
        return waitlistService.listActive();
    }

    @GetMapping("/api/v1/waitlist/{entryId}")
    @Operation(summary = "Consulter une inscription (rang de priorité, proposition en cours)")
    public WaitlistEntryDto get(@PathVariable("entryId") UUID entryId) {
        accessGuard.requireWaitlistEntry(entryId);
        return waitlistService.get(entryId);
    }

    @DeleteMapping("/api/v1/waitlist/{entryId}")
    @Operation(summary = "Quitter la liste d'attente (libère la chambre proposée le cas échéant)")
    public WaitlistEntryDto cancel(@PathVariable("entryId") UUID entryId) {
        accessGuard.requireWaitlistEntry(entryId);
        return waitlistService.cancel(entryId);
    }

    @GetMapping("/api/v1/clients/{clientId}/waitlist")
    @Operation(summary = "Inscriptions d'un client")
    public List<WaitlistEntryDto> byClient(@PathVariable("clientId") UUID clientId) {
        accessGuard.requireClient(clientId);
        return waitlistService.listByClient(clientId);
    }

    @PostMapping("/api/v1/waitlist/offers/{offerId}/accept")
    @Operation(summary = "Accepter une proposition : crée la réservation (statut CREEE) au prix proposé")
    public ResponseEntity<ReservationDto> accept(@PathVariable("offerId") UUID offerId) {
        accessGuard.requireWaitlistOffer(offerId);
        return ResponseEntity.status(HttpStatus.CREATED).body(waitlistService.accept(offerId));
    }

    @PostMapping("/api/v1/waitlist/offers/{offerId}/decline")
    @Operation(summary = "Refuser une proposition : la chambre est proposée au client suivant")
    public WaitlistOfferDto decline(@PathVariable("offerId") UUID offerId) {
        accessGuard.requireWaitlistOffer(offerId);
        return waitlistService.decline(offerId);
    }
}

package tn.hotel.reservation.controller;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;
import tn.hotel.reservation.auth.AccessGuard;
import tn.hotel.reservation.dto.InvoiceDto;
import tn.hotel.reservation.dto.ReservationDto;
import tn.hotel.reservation.dto.ReservationInputDto;
import tn.hotel.reservation.dto.InvoiceRequestDto;
import tn.hotel.reservation.dto.InvoiceStatus;
import tn.hotel.reservation.invoicing.InvoicingService;
import tn.hotel.reservation.service.ReservationService;
import tn.hotel.reservation.client.BillingSoapClient;
import org.springframework.http.HttpStatus;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reservations")
@RequiredArgsConstructor
@Tag(name = "Reservations", description = "Gestion du cycle de vie des réservations")
public class ReservationController {

    private final ReservationService reservationService;
    private final InvoicingService invoicingService;
    private final BillingSoapClient billingSoapClient;
    private final AccessGuard accessGuard;

    @GetMapping
    @Operation(summary = "Réservations les plus récentes (toutes, par date de création décroissante) - personnel")
    public List<ReservationDto> recentReservations(@RequestParam(name = "limit", defaultValue = "10") int limit) {
        return reservationService.recentReservations(limit);
    }

    @PostMapping
    @Operation(summary = "Créer une réservation (vérifie la disponibilité via gRPC) - statut CREEE")
    public ResponseEntity<ReservationDto> createReservation(@Valid @RequestBody ReservationInputDto input) {
        accessGuard.requireClient(input.getClientId());
        ReservationDto created = reservationService.createReservation(input);
        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.getId())
                .toUri();
        return ResponseEntity.created(location).body(created);
    }

    @GetMapping("/{reservationId}")
    @Operation(summary = "Consulter une réservation")
    public ResponseEntity<ReservationDto> getReservation(@PathVariable("reservationId") UUID reservationId) {
        accessGuard.requireReservation(reservationId);
        return ResponseEntity.ok(reservationService.getReservation(reservationId));
    }

    @PutMapping("/{reservationId}")
    @Operation(summary = "Modifier dates / chambre (statut CREEE uniquement)")
    public ResponseEntity<ReservationDto> updateReservation(
            @PathVariable("reservationId") UUID reservationId,
            @Valid @RequestBody ReservationInputDto input) {
        accessGuard.requireReservation(reservationId);
        accessGuard.requireClient(input.getClientId());
        return ResponseEntity.ok(reservationService.updateReservation(reservationId, input));
    }

    @DeleteMapping("/{reservationId}")
    @Operation(summary = "Annuler une réservation (suppression logique, statut ANNULEE)")
    public ResponseEntity<ReservationDto> cancelReservation(@PathVariable("reservationId") UUID reservationId) {
        accessGuard.requireReservation(reservationId);
        return ResponseEntity.ok(reservationService.cancelReservation(reservationId));
    }

    @PostMapping("/{reservationId}/confirm")
    @Operation(summary = "Confirmer une réservation et déclencher la facturation SOAP (circuit breaker)")
    public ResponseEntity<ReservationDto> confirmReservation(@PathVariable("reservationId") UUID reservationId) {
        accessGuard.requireReservation(reservationId);
        return ResponseEntity.ok(reservationService.confirmReservation(reservationId));
    }

    @GetMapping("/{reservationId}/invoice")
    @Operation(summary = "Facture d'une réservation : 200 si émise par billing-service (SOAP getInvoice), "
            + "202 avec l'état de la demande tant qu'elle est EN_ATTENTE")
    public ResponseEntity<?> getReservationInvoice(@PathVariable("reservationId") UUID reservationId) {
        accessGuard.requireReservation(reservationId);
        reservationService.getReservation(reservationId); // 404 si inconnue
        Optional<InvoiceRequestDto> request = invoicingService.findRequest(reservationId);
        if (request.isPresent() && request.get().getStatus() == InvoiceStatus.EN_ATTENTE) {
            return ResponseEntity.status(HttpStatus.ACCEPTED).body(request.get());
        }
        return ResponseEntity.ok(billingSoapClient.getInvoice(reservationId.toString()));
    }
}

package tn.hotel.reservation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.PlatformTransactionManager;
import tn.hotel.reservation.client.RoomGrpcClient;
import tn.hotel.reservation.dto.PricingDto;
import tn.hotel.reservation.dto.ReservationInputDto;
import tn.hotel.reservation.entity.ReservationEntity;
import tn.hotel.reservation.events.EventPublisher;
import tn.hotel.reservation.exception.ConflictException;
import tn.hotel.reservation.invoicing.InvoicingService;
import tn.hotel.reservation.repository.ClientRepository;
import tn.hotel.reservation.repository.ReservationRepository;
import tn.hotel.reservation.service.LoyaltyService;
import tn.hotel.reservation.service.ReservationService;
import tn.hotel.reservation.waitlist.WaitlistEntryEntity;
import tn.hotel.room.v1.PriceAdjustment;
import tn.hotel.room.v1.PriceQuote;
import tn.hotel.room.v1.ReserveRoomResponse;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.ToIntFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

/** Tests unitaires des règles métier de reservation-service (sans base, sans Kafka, sans gRPC). */
class BusinessRulesTest {

    // ------------------------------------------------------------------ Innovation 1 : prix figé

    @Test
    @DisplayName("Une réservation confirmée n'est jamais modifiée : son prix ne change pas rétroactivement")
    void confirmedReservationPriceIsNeverRecomputed() {
        ReservationRepository repo = mock(ReservationRepository.class);
        RoomGrpcClient room = mock(RoomGrpcClient.class);
        UUID id = UUID.randomUUID();
        ReservationEntity confirmed = ReservationEntity.builder()
                .id(id).clientId(UUID.randomUUID()).roomId("r-201")
                .checkIn(LocalDate.of(2027, 5, 1)).checkOut(LocalDate.of(2027, 5, 3))
                .status("CONFIRMEE").invoiceStatus("EMISE")
                .pricePerNight(new BigDecimal("155.25")).basePricePerNight(new BigDecimal("135.00"))
                .totalPrice(new BigDecimal("310.50")).build();
        when(repo.findById(id)).thenReturn(Optional.of(confirmed));

        ReservationService service = new ReservationService(repo, mock(ClientRepository.class), room,
                mock(InvoicingService.class), mock(EventPublisher.class), mock(PlatformTransactionManager.class));

        ReservationInputDto change = new ReservationInputDto(confirmed.getClientId(), "r-201",
                LocalDate.of(2027, 5, 1), LocalDate.of(2027, 5, 4));
        assertThatThrownBy(() -> service.updateReservation(id, change)).isInstanceOf(ConflictException.class);

        verifyNoInteractions(room);                 // aucun nouveau devis demandé
        verify(repo, never()).save(any());          // rien n'est réécrit
        assertThat(confirmed.getPricePerNight()).isEqualByComparingTo("155.25");
        assertThat(confirmed.getTotalPrice()).isEqualByComparingTo("310.50");
    }

    @Test
    @DisplayName("Le devis est figé dans la réservation : prix initial, prix ajusté, total et raisons")
    void quoteIsFrozenInReservation() {
        ReservationEntity r = ReservationEntity.builder()
                .checkIn(LocalDate.of(2027, 7, 16)).checkOut(LocalDate.of(2027, 7, 19)).build();
        ReserveRoomResponse reserved = ReserveRoomResponse.newBuilder()
                .setReserved(true)
                .setPricePerNight(115.0)
                .setQuote(PriceQuote.newBuilder()
                        .setBasePricePerNight(100.0).setAdjustedPricePerNight(115.0)
                        .setTotalAdjustmentPercent(15).setRawAdjustmentPercent(15)
                        .addAdjustments(PriceAdjustment.newBuilder().setCode("OCCUPATION_ELEVEE")
                                .setLabel("Occupation élevée (80 %)").setPercent(15))
                        .build())
                .build();

        ReservationService.applyPrice(r, reserved);

        assertThat(r.getBasePricePerNight()).isEqualByComparingTo("100.00");
        assertThat(r.getPricePerNight()).isEqualByComparingTo("115.00");
        assertThat(r.getTotalPrice()).isEqualByComparingTo("345.00");
        PricingDto pricing = ReservationService.readPricing(r.getPricingDetails());
        assertThat(pricing.getAdjustments()).singleElement()
                .satisfies(a -> assertThat(a.getLabel()).contains("Occupation élevée"));
        assertThat(r.getPricedAt()).isNotNull();
    }

    // ------------------------------------------------------------------ Innovation 5 : reprise

    @Test
    @DisplayName("Reprise de facturation : délai exponentiel 5, 10, 20, 40 s puis plafonné à 60 s")
    void invoiceRetryBackoff() {
        List<Long> delays = new ArrayList<>();
        for (int attempt = 1; attempt <= 7; attempt++) {
            delays.add(InvoicingService.backoffSeconds(attempt, 5, 60));
        }
        assertThat(delays).containsExactly(5L, 10L, 20L, 40L, 60L, 60L, 60L);
        assertThat(InvoicingService.backoffSeconds(1000, 5, 60)).isEqualTo(60L); // pas de dépassement
    }

    // ------------------------------------------------------------------ Innovation 2 : priorité

    @Test
    @DisplayName("Fidélité : BRONZE < 2 séjours confirmés <= ARGENT < 5 <= OR")
    void loyaltyTiers() {
        assertThat(LoyaltyService.tierFor(0, 2, 5).tier()).isEqualTo("BRONZE");
        assertThat(LoyaltyService.tierFor(2, 2, 5).tier()).isEqualTo("ARGENT");
        assertThat(LoyaltyService.tierFor(4, 2, 5).tier()).isEqualTo("ARGENT");
        assertThat(LoyaltyService.tierFor(5, 2, 5).tier()).isEqualTo("OR");
    }

    @Test
    @DisplayName("Priorité liste d'attente : fidélité d'abord, puis date d'inscription")
    @SuppressWarnings("unchecked")
    void waitlistPriority() throws Exception {
        LocalDateTime t0 = LocalDateTime.of(2027, 1, 1, 10, 0);
        WaitlistEntryEntity bronzeOld = entry("bronze-ancien", t0);
        WaitlistEntryEntity bronzeNew = entry("bronze-recent", t0.plusHours(5));
        WaitlistEntryEntity goldNew = entry("or-recent", t0.plusDays(2));
        WaitlistEntryEntity silver = entry("argent", t0.plusDays(1));
        Map<UUID, Integer> rank = Map.of(bronzeOld.getClientId(), 1, bronzeNew.getClientId(), 1,
                goldNew.getClientId(), 3, silver.getClientId(), 2);

        Method m = Class.forName("tn.hotel.reservation.waitlist.WaitlistService")
                .getDeclaredMethod("priorityOrder", ToIntFunction.class);
        m.setAccessible(true);
        Comparator<WaitlistEntryEntity> order = (Comparator<WaitlistEntryEntity>) m.invoke(null,
                (ToIntFunction<WaitlistEntryEntity>) e -> rank.get(e.getClientId()));

        List<WaitlistEntryEntity> sorted = new ArrayList<>(List.of(bronzeNew, silver, bronzeOld, goldNew));
        sorted.sort(order);
        assertThat(sorted).extracting(WaitlistEntryEntity::getContactEmail)
                .containsExactly("or-recent", "argent", "bronze-ancien", "bronze-recent");
    }

    private static WaitlistEntryEntity entry(String label, LocalDateTime createdAt) {
        return WaitlistEntryEntity.builder().id(UUID.randomUUID()).clientId(UUID.randomUUID())
                .contactEmail(label).createdAt(createdAt).build();
    }
}

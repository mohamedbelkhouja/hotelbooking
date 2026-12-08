-- =====================================================================
-- Innovation 1 : prix figé au moment de la réservation (jamais recalculé
-- après confirmation) + détail transparent de l'ajustement
-- =====================================================================
ALTER TABLE reservations ADD COLUMN IF NOT EXISTS base_price_per_night NUMERIC(10, 2);
ALTER TABLE reservations ADD COLUMN IF NOT EXISTS price_per_night NUMERIC(10, 2);
ALTER TABLE reservations ADD COLUMN IF NOT EXISTS pricing_details VARCHAR(4000);
ALTER TABLE reservations ADD COLUMN IF NOT EXISTS priced_at TIMESTAMP;

-- Réservations existantes : prix par nuit déduit du total (pas de détail d'ajustement connu)
UPDATE reservations
SET price_per_night      = ROUND(total_price / GREATEST(check_out - check_in, 1), 2),
    base_price_per_night = ROUND(total_price / GREATEST(check_out - check_in, 1), 2)
WHERE price_per_night IS NULL;

-- =====================================================================
-- Kafka : outbox transactionnelle (aucun événement perdu si Kafka est
-- indisponible) et déduplication côté consommateur
-- =====================================================================
CREATE TABLE IF NOT EXISTS outbox_events (
    id           UUID PRIMARY KEY,
    topic        VARCHAR(100) NOT NULL,
    event_key    VARCHAR(100) NOT NULL,
    event_type   VARCHAR(50)  NOT NULL,
    payload      VARCHAR(8000) NOT NULL,
    created_at   TIMESTAMP    NOT NULL,
    published_at TIMESTAMP,
    attempts     INT          NOT NULL DEFAULT 0,
    last_error   VARCHAR(500)
);
CREATE INDEX IF NOT EXISTS idx_outbox_pending ON outbox_events (created_at) WHERE published_at IS NULL;

CREATE TABLE IF NOT EXISTS processed_events (
    event_key    VARCHAR(100) PRIMARY KEY, -- <consommateur>:<eventId>
    processed_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

-- =====================================================================
-- Innovation 5 : demande de facturation persistée AVANT l'appel SOAP
-- =====================================================================
CREATE TABLE IF NOT EXISTS invoice_requests (
    reservation_id  UUID PRIMARY KEY REFERENCES reservations (id),
    client_id       UUID          NOT NULL,
    nights          INT           NOT NULL,
    price_per_night NUMERIC(10, 2) NOT NULL,
    status          VARCHAR(20)   NOT NULL, -- EN_ATTENTE (PENDING) puis EMISE (confirmée par billing)
    attempts        INT           NOT NULL DEFAULT 0,
    last_error      VARCHAR(500),
    next_attempt_at TIMESTAMP     NOT NULL,
    invoice_id      VARCHAR(64),
    created_at      TIMESTAMP     NOT NULL,
    updated_at      TIMESTAMP     NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_invoice_requests_due ON invoice_requests (status, next_attempt_at);

-- Reprise des réservations confirmées dont la facture est encore en attente
INSERT INTO invoice_requests (reservation_id, client_id, nights, price_per_night, status, attempts,
                              next_attempt_at, created_at, updated_at)
SELECT id, client_id, GREATEST(check_out - check_in, 1), price_per_night, 'EN_ATTENTE', 0,
       CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
FROM reservations
WHERE status = 'CONFIRMEE' AND invoice_status = 'EN_ATTENTE'
ON CONFLICT (reservation_id) DO NOTHING;

-- =====================================================================
-- Innovation 2 : liste d'attente et propositions
-- =====================================================================
CREATE TABLE IF NOT EXISTS waitlist_entries (
    id            UUID PRIMARY KEY,
    client_id     UUID        NOT NULL REFERENCES clients (id),
    room_type     VARCHAR(20),            -- catégorie préférée (null = indifférent)
    min_capacity  INT,
    check_in      DATE        NOT NULL,
    check_out     DATE        NOT NULL,
    contact_email VARCHAR(150) NOT NULL,
    contact_phone VARCHAR(30),
    status        VARCHAR(30) NOT NULL,   -- EN_ATTENTE, PROPOSITION_ENVOYEE, CONVERTIE, REFUSEE, EXPIREE, ANNULEE
    created_at    TIMESTAMP   NOT NULL,
    updated_at    TIMESTAMP   NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_waitlist_status_period ON waitlist_entries (status, check_in, check_out);

CREATE TABLE IF NOT EXISTS waitlist_offers (
    id                   UUID PRIMARY KEY,  -- devient l'id de la réservation si la proposition est acceptée
    entry_id             UUID           NOT NULL REFERENCES waitlist_entries (id),
    room_id              VARCHAR(36)    NOT NULL,
    check_in             DATE           NOT NULL,
    check_out            DATE           NOT NULL,
    base_price_per_night NUMERIC(10, 2) NOT NULL,
    price_per_night      NUMERIC(10, 2) NOT NULL,
    pricing_details      VARCHAR(4000),
    status               VARCHAR(20)    NOT NULL, -- ENVOYEE, ACCEPTEE, REFUSEE, EXPIREE, ANNULEE
    trigger_event_id     UUID,
    expires_at           TIMESTAMP      NOT NULL,
    created_at           TIMESTAMP      NOT NULL,
    responded_at         TIMESTAMP
);
-- Une seule proposition en cours par inscription
CREATE UNIQUE INDEX IF NOT EXISTS uq_waitlist_offer_open ON waitlist_offers (entry_id) WHERE status = 'ENVOYEE';
CREATE INDEX IF NOT EXISTS idx_waitlist_offers_expiry ON waitlist_offers (status, expires_at);

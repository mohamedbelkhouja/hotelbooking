-- Innovation 5 : une seule facture par réservation, garanti par la base
-- (protège contre les doublons même en cas de requêtes SOAP concurrentes ou rejouées).
-- Nettoyage préalable d'éventuels doublons : on garde la première facture émise.
DELETE i1 FROM invoices i1
JOIN invoices i2 ON i1.reservation_id = i2.reservation_id AND i1.id > i2.id;

ALTER TABLE invoices ADD CONSTRAINT uq_invoices_reservation UNIQUE (reservation_id);

-- Innovation 3 (recommandation) : attributs descriptifs des chambres
ALTER TABLE rooms ADD COLUMN IF NOT EXISTS room_view VARCHAR(20) NOT NULL DEFAULT 'VILLE';
ALTER TABLE rooms ADD COLUMN IF NOT EXISTS floor_number INT NOT NULL DEFAULT 1;
ALTER TABLE rooms ADD COLUMN IF NOT EXISTS amenities VARCHAR(255) NOT NULL DEFAULT '';

UPDATE rooms SET room_view = 'JARDIN',  floor_number = 1, amenities = 'WIFI,CLIM' WHERE id = 'r-101';
UPDATE rooms SET room_view = 'VILLE',   floor_number = 1, amenities = 'WIFI,CLIM,TV' WHERE id = 'r-102';
UPDATE rooms SET room_view = 'MER',     floor_number = 2, amenities = 'WIFI,CLIM,TV,BALCON' WHERE id = 'r-201';
UPDATE rooms SET room_view = 'PISCINE', floor_number = 2, amenities = 'WIFI,CLIM,TV,MINIBAR' WHERE id = 'r-202';
UPDATE rooms SET room_view = 'MER',     floor_number = 3, amenities = 'WIFI,CLIM,TV,BALCON,MINIBAR,JACUZZI' WHERE id = 'r-301';
UPDATE rooms SET room_view = 'MER',     floor_number = 3, amenities = 'WIFI,CLIM,TV,BALCON,MINIBAR,JACUZZI,TERRASSE' WHERE id = 'r-302';

-- Catalogue étendu (10 chambres) pour des taux d'occupation et des recommandations significatifs
INSERT INTO rooms (id, number, type, capacity, price_per_night, room_view, floor_number, amenities) VALUES
('r-103', '103', 'SIMPLE', 1,  85.00, 'JARDIN',  1, 'WIFI,CLIM,TV'),
('r-203', '203', 'DOUBLE', 3, 150.00, 'MER',     2, 'WIFI,CLIM,TV,BALCON,MINIBAR'),
('r-303', '303', 'SUITE',  4, 280.00, 'PISCINE', 3, 'WIFI,CLIM,TV,MINIBAR,JACUZZI'),
('r-401', '401', 'SUITE',  6, 400.00, 'MER',     4, 'WIFI,CLIM,TV,BALCON,MINIBAR,JACUZZI,TERRASSE,CUISINE')
ON CONFLICT (id) DO NOTHING;

CREATE INDEX IF NOT EXISTS idx_room_bookings_period ON room_bookings (status, check_in, check_out);

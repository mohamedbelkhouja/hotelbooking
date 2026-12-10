-- =====================================================================
-- Authentification : un compte de connexion par acteur
--   CLIENT         : lié à une ligne de la table clients (ses propres données)
--   RECEPTIONNISTE : personnel de l'hôtel (toutes les réservations, confirmation, supervision)
--   ADMIN          : comme le réceptionniste + gestion des comptes du personnel
-- Les mots de passe sont stockés hachés (BCrypt). Les comptes par défaut sont créés
-- au démarrage par AuthBootstrap (mots de passe lus dans les variables d'environnement).
-- =====================================================================
CREATE TABLE IF NOT EXISTS users (
    id            UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    username      VARCHAR(150) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    role          VARCHAR(20)  NOT NULL,
    client_id     UUID UNIQUE REFERENCES clients (id) ON DELETE CASCADE,
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    last_login_at TIMESTAMP,
    CONSTRAINT ck_users_role CHECK (role IN ('CLIENT', 'RECEPTIONNISTE', 'ADMIN')),
    -- un compte CLIENT est toujours rattaché à un client, un compte du personnel jamais
    CONSTRAINT ck_users_client_link CHECK ((role = 'CLIENT') = (client_id IS NOT NULL))
);

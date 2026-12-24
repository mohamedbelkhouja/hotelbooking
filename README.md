# 🏨 HotelBooking - Mini-Projet Architecture SOA & Services Web

> **Système distribué de gestion et de réservation d'hôtel basé sur une architecture microservices polyglotte en protocoles : REST (OpenAPI 3), gRPC (Protobuf v3), SOAP (Contract-First XSD/WSDL) et événements Kafka.**  
> *3ème année Licence Génie Logiciel et SI - Architecture SOA & Services Web.*

---

## 📑 Table des matières
1. [Vue d'ensemble et Architecture](#-vue-densemble-et-architecture)
2. [Découpage des Services et Justification](#-découpage-des-services-et-justification)
3. [Cycle de vie d'une réservation](#-cycle-de-vie-dune-réservation)
4. [Socle Technique & Prérequis](#-socle-technique--prérequis)
5. [Structure du Projet](#-structure-du-projet)
6. [Configuration et Lancement Rapide (Docker Compose)](#-configuration-et-lancement-rapide-docker-compose)
7. [Contrats d'interface & Spécifications](#-contrats-dinterface--spécifications)
   - [REST (OpenAPI 3)](#contrat-rest-openapi-3---reservation-service)
   - [gRPC (room.proto)](#contrat-grpc-roomproto---room-service)
   - [SOAP (billing.xsd & billing.wsdl)](#contrat-soap-billingxsd--billingwsdl---billing-service)
8. [Authentification & Rôles (Login JWT)](#-authentification--rôles-login-jwt)
9. [Résilience & Gestion des Défaillances (Resilience4j)](#-résilience--gestion-des-défaillances-resilience4j)
10. [Scénario de Test de Bout en Bout](#-scénario-de-test-de-bout-en-bout)
11. [Endpoints & Outils de Diagnostic](#-endpoints--outils-de-diagnostic)
12. [Innovations](#-innovations)

---

## 🏛 Vue d'ensemble et Architecture

Le système permet aux clients de consulter les chambres disponibles, d'obtenir des recommandations et un devis dynamique, de réserver, de suivre leurs réservations, de s'inscrire sur une liste d'attente et de recevoir une facture officielle. Le personnel dispose d'un espace de pilotage en temps réel.  
La disponibilité est vérifiée en temps réel, le cycle de vie des réservations est strictement contrôlé, et chaque microservice possède sa propre base de données dédiée (**Database per Service**, aucune base partagée).

```text
                      +-----------------------------------+
                      |   frontend :3000 (Lumière)        |
                      |   React 19 / Vite / Nginx         |
                      +-----------------------------------+
                                       | /api/v1, /dashboard (SSE)
                                       v
                      +-----------------------------------+       +-------------------+
                      |       api-gateway :8080           | <---> |    Redis 7        |
                      |  Routage, JWT dashboard, RateLim  |       |  Rate Limiting    |
                      +-----------------------------------+       +-------------------+
                           /                         \
        REST /api/v1      /                           \  /dashboard/** (SSE)
                         v                             v
      +-----------------------------+       +-----------------------------+
      |  reservation-service :8081  | <---- |   dashboard-service :8084   |
      |  REST OpenAPI, JWT, Outbox  | REST  |   SSE, suivi temps réel     |
      +-----------------------------+       +-----------------------------+
          |            |            \                  /        ^
          |            |             \ Kafka          / gRPC    | Kafka
          |            |              v              /          |
          |            |     +-------------------------+        |
          |            |     |     kafka :9092/9094    |--------+
          |            |     |  Topic: hotel.events    |
          |            |     +-------------------------+
          |            |
   gRPC + deadline     | SOAP + Circuit Breaker
   + retry backoff     | (Resilience4j)
          v            v
+-------------------------+       +-------------------------+
|   room-service :9090    |       |  billing-service :8083  |
|   HTTP :8082 | gRPC     |       |  SOAP - Facturation     |
+-------------------------+       +-------------------------+
          |                                   |
          v                                   v
+-------------------------+       +-------------------------+
|  DB chambres (PG 16)    |       |  DB factures (MySQL 8)  |
+-------------------------+       +-------------------------+

  +-------------------------+
  | DB reservations (PG 16) |  <---> reservation-service :8081
  +-------------------------+
```

---

## 🧩 Découpage des Services et Justification

| Service | Port | Responsabilités / Ressources | Protocole / Style | Justification | Base de Données |
| :--- | :---: | :--- | :--- | :--- | :--- |
| **`frontend`** | `3000` | Interface web **Lumière** (vitrine, réservation, recommandations, liste d'attente, facturation, clients, équipe, tableau de bord temps réel). | React 19 / Vite 6 / Chakra UI v3 / Nginx | Offre une expérience client et personnel unifiée ; Nginx relaie `/api/v1` et `/dashboard` (SSE) vers l'API Gateway. | — |
| **`api-gateway`** | `8080` | Point d'entrée unique, routage `/api/v1/**` et `/dashboard/**`, sécurité JWT du dashboard, limitation de débit (*RequestRateLimiter* Redis). | Spring Cloud Gateway | Masque le découpage interne, protège l'infrastructure contre les surcharges et centralise le routage SSE. | Redis 7 (Cache / Rate limit) |
| **`reservation-service`** | `8081` | Gestion des clients, authentification JWT/BCrypt, cycle de vie des réservations (`CREEE`, `CONFIRMEE`, `ANNULEE`), liste d'attente, outbox Kafka, reprise de facturation. | REST (OpenAPI 3, `/api/v1`) | Exposé aux clients web et mobiles : JSON lisible, cache HTTP, API publique standard. | PostgreSQL 16 (`reservations`) |
| **`room-service`** | `9090` (gRPC)<br>`8082` (HTTP) | Catalogue des chambres, tarification dynamique, recommandation explicable, occupation et calcul de disponibilité atomique. | gRPC (`room.proto`) | Échanges internes fréquents et performants : `CheckAvailability`, `StreamAvailableRooms`, `ReserveRoom`, `ReleaseRoom`, `RecommendRooms`, `GetOccupancy`. | PostgreSQL 16 (`chambres`) |
| **`billing-service`** | `8083` | Génération et consultation idempotentes des factures comptables. | SOAP Contract-First (`billing.xsd`, `billing.wsdl`) | Simule l'interopérabilité avec un système comptable ou financier hérité imposant un contrat XML/SOAP strict avec SOAP Faults. | MySQL 8.4 (`factures`) |
| **`dashboard-service`** | `8084` | Supervision en temps réel : occupation, disponibilités sur 14 nuits, réservations récentes, liste d'attente, factures en attente et flux d'événements. | SSE (`/dashboard/stream`) + REST + gRPC + Kafka | Découple la supervision temps réel de la couche transactionnelle grâce aux événements Kafka et aux flux SSE. | — (état calculé en direct) |

---

## 🔄 Cycle de vie d'une réservation

Le cycle de vie d'une réservation est soumis aux règles de transition d'états suivantes :

| Transition | Déclencheur HTTP | Statut Résultat | Action déclenchée |
| :--- | :--- | :---: | :--- |
| **`CREEE → CONFIRMEE`** | `POST /api/v1/reservations/{id}/confirm` | `CONFIRMEE` | Appel SOAP vers `billing-service` pour générer la facture (statut facture `EMISE`). En cas de panne SOAP, demande enregistrée `EN_ATTENTE` avec reprise automatique. |
| **`CREEE → ANNULEE`** | `DELETE /api/v1/reservations/{id}` | `ANNULEE` | Annulation logique de la réservation, libération gRPC de la chambre et publication `RESERVATION_CANCELLED` sur Kafka. |
| **`CONFIRMEE → ANNULEE`** | `DELETE /api/v1/reservations/{id}` | `ANNULEE` | Annulation logique d'une réservation confirmée, libération gRPC de la chambre et déclenchement éventuel de la liste d'attente. |
| **`Toute autre transition`** | Requête invalide (ex: modifier une annulée) | **409 Conflict** | Rejet automatique avec message explicite. |

> **Règle de modification (`PUT /api/v1/reservations/{id}`)** : Autorisée **exclusivement** lorsque la réservation est au statut `CREEE`. Toute tentative sur une réservation confirmée ou annulée renvoie un code **409 Conflict**.

---

## 🛠 Socle Technique & Prérequis

- **Backend** : Java 17 LTS, Spring Boot 3.3.5, Spring Cloud 2023.0.3, gRPC 1.63.0 / Protobuf 3.25.5
- **Frontend** : React 19, TypeScript 5.7, Vite 6, Chakra UI v3, Lucide React, Nginx
- **Messagerie & Temps réel** : Apache Kafka 3.8.0 (mode KRaft, topic `hotel.events`), Outbox transactionnel, Server-Sent Events (SSE)
- **Sécurité** : JWT (HS256) + hachage BCrypt
- **Bases de données** : PostgreSQL 16 (`reservations`, `chambres`), MySQL 8.4 (`factures`)
- **Cache / Rate limiting** : Redis 7 (Alpine)
- **Migrations de schéma** : Flyway (intégré au démarrage de chaque service)
- **Résilience** : Resilience4j 2.2.0 (Circuit Breaker, TimeLimiter)
- **Conteneurisation & Build** : Docker, Docker Compose v2+, Maven 3.9+
- **CI / CD** : Workflow GitHub Actions (`.github/workflows/ci.yml`)

---

## 📁 Structure du Projet

```text
hotelbooking/
├── .env.example                        # Modèle des variables d'environnement locales
├── docker-compose.yml                  # 11 conteneurs (frontend, 5 microservices, Kafka, 3 DB, Redis)
├── pom.xml                             # Parent POM multi-modules Maven (5 modules backend)
├── test-scenario.ps1                   # Script automatisé de test de bout en bout (PowerShell)
├── test-scenario.sh                    # Script automatisé de test de bout en bout (Bash)
├── demo-panne-billing.ps1              # Démonstration de résilience (panne & reprise billing-service)
├── run-build.ps1                       # Script utilitaire local de build Maven (PowerShell)
├── run-docker.ps1                      # Script utilitaire local de lancement Docker Compose
├── .github/
│   └── workflows/ci.yml                # Pipeline CI d'intégration continue
├── frontend/
│   ├── Dockerfile                      # Build Vite + serveur Nginx
│   ├── nginx.conf                      # Reverse proxy /api/v1 et /dashboard (SSE)
│   ├── index.html                      # Point d'entrée HTML (thème Lumière)
│   ├── package.json                    # Dépendances React 19, Vite 6, Chakra UI v3, Lucide
│   ├── vite.config.ts                  # Proxy dev vers http://localhost:8080
│   ├── public/images/                  # Visuels éditoriaux Lumière (hero & collections)
│   └── src/                            # App.tsx, pages.tsx, api.ts, ui.tsx, types.ts, styles.css
├── api-gateway/
│   ├── Dockerfile
│   ├── pom.xml
│   └── src/main/
│       ├── java/tn/hotel/gateway/      # Spring Cloud Gateway, RateLimiterConfig, SecurityConfig
│       └── resources/
│           ├── application.yml         # Routage /api/v1 & /dashboard + Redis RequestRateLimiter
│           └── static/login.html
├── reservation-service/
│   ├── Dockerfile
│   ├── openapi.yaml                    # Contrat OpenAPI 3 officiel
│   ├── pom.xml
│   └── src/main/
│       ├── proto/room.proto            # Contrat gRPC pour génération client
│       ├── resources/
│       │   ├── application.yml         # Client gRPC, Kafka, JWT, Resilience4j
│       │   ├── xsd/billing.xsd         # Contrat SOAP pour génération WebServiceTemplate
│       │   └── db/migration/           # V1__init_reservations, V2__innovations, V3__auth_users
│       └── java/tn/hotel/reservation/  # auth, client, controller, events, invoicing, service, waitlist
├── room-service/
│   ├── Dockerfile
│   ├── pom.xml
│   └── src/main/
│       ├── proto/room.proto            # Contrat gRPC (disponibilité, recommandation, occupation)
│       ├── resources/
│       │   ├── application.yml         # Configuration pricing & recommendation
│       │   └── db/migration/           # V1__init_rooms, V2__room_attributes
│       └── java/tn/hotel/room/         # pricing, recommendation, service (gRPC), entity, repository
├── billing-service/
│   ├── Dockerfile
│   ├── pom.xml
│   └── src/main/
│       ├── resources/
│       │   ├── xsd/billing.xsd         # Schéma XML contrat-first (types Invoice, Fault)
│       │   ├── wsdl/billing.wsdl       # Contrat WSDL officiel avec SOAP Fault
│       │   ├── application.yml
│       │   └── db/migration/           # V1__init_invoices, V2__increase_invoice_id_length, V3__unique_invoice_per_reservation
│       └── java/tn/hotel/billing/      # Endpoint Spring-WS, gestion SOAP Faults
└── dashboard-service/
    ├── Dockerfile
    ├── pom.xml
    └── src/main/
        ├── proto/room.proto            # Contrat gRPC (GetOccupancy)
        ├── resources/
        │   ├── application.yml
        │   └── static/index.html       # Interface de supervision temps réel autonome
        └── java/tn/hotel/dashboard/    # SSE, listener Kafka, clients REST/gRPC, ServiceTokenProvider
```

---

## 🚀 Configuration et Lancement Rapide (Docker Compose)

### 1. Variables d'environnement (`.env`)
Le fichier `.env` local n'est pas versionné. Créez-le depuis le modèle, puis remplacez le secret JWT et renseignez les trois mots de passe des comptes de démonstration :
```powershell
Copy-Item .env.example .env
```
Dans `.env`, configurez `JWT_SECRET` avec une valeur privée d'au moins 32 caractères, ainsi que `AUTH_ADMIN_PASSWORD`, `AUTH_RECEPTION_PASSWORD` et `AUTH_DEMO_CLIENT_PASSWORD`. Sans mot de passe, le backend ne crée pas le compte correspondant. Les identifiants par défaut sont `admin`, `reception` et `foulen@example.tn` (à saisir manuellement dans la fenêtre de connexion Lumière). Le bootstrap ne crée que les comptes absents et ne remplace pas le mot de passe d'un compte déjà présent.

Variables optionnelles prises en charge par `docker-compose.yml` :
- `JWT_TTL_MINUTES` (défaut : `120`) — durée de validité des jetons JWT.
- `WAITLIST_OFFER_TTL_SECONDS` (défaut : `900`) — durée d'expiration d'une offre de liste d'attente.

Les autres variables du modèle règlent les bases PostgreSQL et MySQL. Les valeurs `change-me` conviennent uniquement à un environnement local isolé. Ne déployez pas ces valeurs d'exemple.

### 2. Démarrage complet en une seule commande
Exécutez dans le répertoire du projet :
```bash
mvn clean package -DskipTests      # les Dockerfiles copient les jars de target/
docker compose up --build
```
Docker Compose construira les cinq services backend et le frontend React (**Lumière**), puis démarrera l'ensemble des 11 conteneurs avec vérification des *healthchecks* :
- **Frontend React (Lumière)** sur `http://localhost:3000` (vitrine, espace client et espace personnel)
- `api-gateway` sur `http://localhost:8080`
- `reservation-service` sur `http://localhost:8081`
- `room-service` sur `http://localhost:8082` (Actuator) et port `9090` (gRPC)
- `billing-service` sur `http://localhost:8083` (SOAP `/ws`)
- `dashboard-service` sur `http://localhost:8084/dashboard/` (aussi via la gateway : `http://localhost:8080/dashboard/`)
- `kafka` (KRaft, un nœud) : `kafka:9092` dans le réseau Docker, `localhost:9094` depuis l'hôte
- `reservation-db` sur le port `5432`
- `room-db` sur le port `5433`
- `billing-db` sur le port `3306`
- `redis` sur le port `6379`

Pour arrêter le système :
```bash
docker compose down
```

Pour développer le frontend hors Docker, démarrez d’abord les services backend puis exécutez :
```powershell
cd frontend
npm install
npm run dev
```
Ouvrez `http://localhost:5173` ; le serveur Vite relaie `/api/v1` et `/dashboard` vers la gateway sur le port `8080`.

---

## 📜 Contrats d'interface & Spécifications

### Contrat REST (OpenAPI 3) - `reservation-service`
Exposé via l'API Gateway : `http://localhost:8080/api/v1`

| Méthode | Chemin | Description | Codes Réponse |
| :--- | :--- | :--- | :--- |
| `GET` | `/rooms/available` | Consulter les chambres disponibles sur une période (`checkIn`, `checkOut`, `type`, `minCapacity`). Délègue à `room-service` via **gRPC StreamAvailableRooms**. | 200, 400, 503 |
| `POST` | `/auth/login` | Se connecter (tous les acteurs) : renvoie un jeton JWT. | 200, 400, 401 |
| `POST` | `/auth/register` | Inscription d'un client (client + compte CLIENT) : renvoie un jeton JWT. | 201, 400, 409 |
| `GET` | `/auth/me` | Compte connecté. | 200, 401 |
| `POST` / `GET` | `/auth/users` | Créer un compte (ADMIN ; RECEPTIONNISTE pour un CLIENT) / lister les comptes (ADMIN). | 201, 200, 403, 409 |
| `POST` | `/clients` | Créer un client (personnel). | 201, 400, 403, 409 |
| `GET` | `/clients/{clientId}` | Consulter un client par son UUID. | 200, 404 |
| `PUT` | `/clients/{clientId}` | Modifier les informations d'un client. | 200, 400, 404 |
| `GET` | `/clients/{clientId}/reservations` | Suivre les réservations d'un client (filtre optionnel `status`). | 200, 404 |
| `POST` | `/reservations` | Créer une réservation. Vérifie la disponibilité via **gRPC CheckAvailability** (deadline 2s, retry backoff). Statut initial `CREEE`. | 201, 400, 404, 409, 503 |
| `GET` | `/reservations/{id}` | Consulter une réservation. | 200, 404 |
| `PUT` | `/reservations/{id}` | Modifier dates / chambre (statut `CREEE` uniquement). | 200, 400, 404, 409 |
| `DELETE` | `/reservations/{id}` | Annuler une réservation (suppression logique, statut `ANNULEE`). | 200, 404, 409 |
| `POST` | `/reservations/{id}/confirm` | Confirmer la réservation et déclencher la facturation via **SOAP generateInvoice** (Circuit Breaker). | 200, 404, 409 |
| `GET` | `/reservations/{id}/invoice` | Obtenir la facture via **SOAP getInvoice** ; `202` + état de la demande tant qu'elle est `EN_ATTENTE`. | 200, 202, 404 |
| `GET` | `/reservations?limit=` | Réservations les plus récentes (utilisé par le dashboard). | 200 |
| `GET` | `/rooms/recommendations` | Recommandation explicable (**gRPC RecommendRooms**) : `checkIn`, `checkOut`, `guests`, `budget`, `view`, `floor`, `amenities`, `type`, `clientId`, `limit`. | 200, 400, 503 |
| `POST` | `/waitlist` | S'inscrire sur la liste d'attente (seulement si aucune chambre compatible n'est libre). | 201, 400, 404, 409 |
| `GET` | `/waitlist` | Inscriptions actives. | 200 |
| `GET` / `DELETE` | `/waitlist/{entryId}` | Consulter une inscription (avec la proposition en cours) / se désinscrire. | 200, 404 |
| `GET` | `/clients/{clientId}/waitlist` | Inscriptions d'un client. | 200, 404 |
| `POST` | `/waitlist/offers/{offerId}/accept` | Accepter une proposition : crée la réservation au prix proposé. | 201, 404, 409 |
| `POST` | `/waitlist/offers/{offerId}/decline` | Refuser une proposition : elle passe au client suivant. | 200, 404, 409 |
| `GET` | `/invoices/pending` | Factures `EN_ATTENTE` et état du circuit breaker `billing`. | 200 |

La spécification complète est dans [`reservation-service/openapi.yaml`](reservation-service/openapi.yaml), et la version générée est sur Swagger UI (`http://localhost:8081/swagger-ui.html`).

---

### Contrat gRPC (`room.proto`) - `room-service`
```protobuf
syntax = "proto3";
package hotel.room.v1;
option java_multiple_files = true;
option java_package = "tn.hotel.room.v1";

service RoomService {
  // RPC unaire
  rpc CheckAvailability (CheckAvailabilityRequest) returns (CheckAvailabilityResponse);
  // RPC streaming serveur
  rpc StreamAvailableRooms (AvailableRoomsRequest) returns (stream Room);
  // Blocage atomique de la chambre (verrou pessimiste, idempotent par reservation_id)
  rpc ReserveRoom (ReserveRoomRequest) returns (ReserveRoomResponse);
  // Libération de la chambre à l'annulation
  rpc ReleaseRoom (ReleaseRoomRequest) returns (ReleaseRoomResponse);
  // Innovation 3 : recommandation pondérée et explicable
  rpc RecommendRooms (RecommendationRequest) returns (RecommendationResponse);
  // Innovation 4 : occupation réelle (ce soir, série journalière, par catégorie)
  rpc GetOccupancy (OccupancyRequest) returns (OccupancyResponse);
}
```

Les messages `Room`, `CheckAvailabilityResponse` et `ReserveRoomResponse` portent aussi un `PriceQuote` (prix initial, prix ajusté, raisons) : c'est l'innovation 1.

`reservation-service` appelle `CheckAvailability` puis `ReserveRoom` à la création, `ReserveRoom` (même `reservation_id`) à la modification et `ReleaseRoom` à l'annulation : une chambre ne peut pas être réservée deux fois sur la même période, même en cas de requêtes simultanées.

---

### Contrat SOAP (`billing.xsd` & `billing.wsdl`) - `billing-service`
Le service SOAP est accessible sur `http://localhost:8083/ws`.  
Le contrat WSDL est généré dynamiquement et disponible sur `http://localhost:8083/ws/billing.wsdl`.

Exemple d'enveloppe SOAP pour `generateInvoiceRequest` :
```xml
<soapenv:Envelope xmlns:soapenv="http://schemas.xmlsoap.org/soap/envelope/"
                  xmlns:bil="http://hotel.tn/billing">
   <soapenv:Header/>
   <soapenv:Body>
      <bil:generateInvoiceRequest>
         <bil:reservationId>a0000000-0000-0000-0000-000000000001</bil:reservationId>
         <bil:clientId>c0000000-0000-0000-0000-000000000001</bil:clientId>
         <bil:nights>4</bil:nights>
         <bil:pricePerNight>120.00</bil:pricePerNight>
      </bil:generateInvoiceRequest>
   </soapenv:Body>
</soapenv:Envelope>
```

En cas de demande d'une facture pour une réservation inexistante via `getInvoiceRequest`, le service génère un **SOAP Fault** typé :
```xml
<SOAP-ENV:Fault>
    <faultcode>SOAP-ENV:Client</faultcode>
    <faultstring>No invoice found for reservation ID: 99999999</faultstring>
    <detail>
        <bil:ReservationNotFoundFault xmlns:bil="http://hotel.tn/billing">
            <bil:reservationId>99999999</bil:reservationId>
        </bil:ReservationNotFoundFault>
    </detail>
</SOAP-ENV:Fault>
```

---

## 🔐 Authentification & Rôles (Login JWT)

Chaque acteur se connecte avec `POST /api/v1/auth/login` (`{"username", "password"}`) et reçoit un **jeton JWT** (HS256, 2 h par défaut) à envoyer dans l'en-tête `Authorization: Bearer <jeton>`. Les comptes sont stockés dans la table `users` de la base `reservations` (migration `V3__auth_users.sql`, mots de passe hachés en **BCrypt**).

| Acteur | Connexion | Droits |
| :--- | :--- | :--- |
| **CLIENT** | e-mail + mot de passe. Inscription libre : `POST /api/v1/auth/register` | Ses propres données uniquement : profil, réservations (créer, modifier, confirmer, annuler), facture, liste d'attente et propositions. Accéder aux données d'un autre client renvoie **403**. |
| **RECEPTIONNISTE** | compte créé par un admin (`reception` par défaut) | Tous les clients et toutes les réservations, création de clients au comptoir, comptes CLIENT pour un client existant, factures en attente, liste d'attente globale, **dashboard**. |
| **ADMIN** | `admin` par défaut | Droits du réceptionniste + création des comptes du personnel (`POST /api/v1/auth/users`), liste et activation/désactivation des comptes, endpoints Actuator détaillés. |

- **Public** (sans jeton) : vitrine Lumière (`/`), `POST /auth/login`, `POST /auth/register`, `GET /rooms/available`, `GET /rooms/recommendations` (sans `clientId`), Swagger UI, `/actuator/health`.
- **Connexion frontend** : `http://localhost:3000`. Les clients peuvent s'inscrire et gérer leurs séjours ; les comptes réceptionniste et admin accèdent aux fonctions de gestion et au tableau de bord après connexion.
- **Comptes par défaut** : créés au démarrage par `AuthBootstrap` s'ils n'existent pas (`admin`, `reception`, et `foulen@example.tn` pour le client de démonstration). Les mots de passe sont lus dans `.env` (`AUTH_ADMIN_PASSWORD`, `AUTH_RECEPTION_PASSWORD`, `AUTH_DEMO_CLIENT_PASSWORD`) ; une valeur vide désactive la création.
- **Secret partagé** : `JWT_SECRET` (au moins 32 octets) est utilisé par `reservation-service` (émission et vérification), `api-gateway` (accès au dashboard) et `dashboard-service`, qui signe un jeton de service RECEPTIONNISTE pour ses appels internes.
- **Swagger UI** : bouton *Authorize*, puis coller le jeton renvoyé par `/auth/login`.

```powershell
$login = Invoke-RestMethod -Uri http://localhost:8080/api/v1/auth/login -Method Post -ContentType "application/json" `
  -Body (@{ username = "reception"; password = "<AUTH_RECEPTION_PASSWORD>" } | ConvertTo-Json)
Invoke-RestMethod -Uri "http://localhost:8080/api/v1/reservations?limit=5" -Headers @{ Authorization = "Bearer $($login.accessToken)" }
```

---

## 🛡 Résilience & Gestion des Défaillances (Resilience4j)

Lors de la confirmation d'une réservation (`POST /reservations/{id}/confirm`), l'appel SOAP vers `billing-service` est protégé par un **Circuit Breaker** et un **TimeLimiter** Resilience4j :

```yaml
resilience4j:
  circuitbreaker:
    instances:
      billing:
        sliding-window-size: 10
        failure-rate-threshold: 50
        wait-duration-in-open-state: 15s
        permitted-number-of-calls-in-half-open-state: 3
  timelimiter:
    instances:
      billing:
        timeout-duration: 3s
```

### Facture jamais perdue, reprise automatique
Si `billing-service` est indisponible ou si le Circuit Breaker est ouvert :
1. La réservation passe bien à `CONFIRMEE` ; la demande de facture est enregistrée `EN_ATTENTE` (table `invoice_requests`) **dans la même transaction** : elle survit à un redémarrage.
2. `GET /reservations/{id}/invoice` répond `202 Accepted` avec l'état de la demande (tentatives, dernière erreur, prochaine tentative).
3. `InvoiceRetryJob` (toutes les 5 s) reprend les demandes dues avec un délai exponentiel 5 → 10 → 20 → 40 → 60 s ; il ne fait **aucun appel tant que le circuit est ouvert**.
4. Le statut passe à `EMISE` **uniquement** quand billing-service renvoie réellement la facture. Pas de facture de repli fictive.
5. Pas de doublon : un bail empêche deux tentatives simultanées, billing-service est idempotent par réservation, et `invoices.reservation_id` est `UNIQUE` en base (migration `V3`).

Démonstration avec panne simulée : `powershell -ExecutionPolicy Bypass -File .\demo-panne-billing.ps1` (voir [Innovations](#-innovations)).

Le `TimeLimiter` (3 s) est appliqué explicitement autour de l'appel SOAP (l'annotation ne s'applique qu'aux méthodes asynchrones), complété par des délais HTTP de connexion (2 s) et de lecture (3 s).

---

## 🧪 Scénario de Test de Bout en Bout

Deux scripts prêts à l'emploi sont fournis pour exécuter le scénario complet en direct :

### Sous Windows (PowerShell) :
```powershell
.\test-scenario.ps1
```

### Sous Linux / macOS / Git Bash :
```bash
chmod +x ./test-scenario.sh
./test-scenario.sh
```

### Étapes couvertes par le scénario de test :
1. **Consultation des chambres disponibles** via l'API Gateway (`REST -> gRPC StreamAvailableRooms`).
2. **Inscription d'un client avec login JWT** (`POST /api/v1/auth/register`) ; tous les appels suivants envoient le jeton.
3. **Consultation des informations du client**.
4. **Création d'une réservation** (`REST -> gRPC CheckAvailability` avec validation des dates et tarification automatique).
5. **Confirmation de la réservation** (`REST -> SOAP generateInvoice` avec Circuit Breaker).
6. **Récupération de la facture générée** (`REST -> SOAP getInvoice`).
7. **Consultation du tableau des réservations du client**.
8. **Annulation de la réservation** (`CONFIRMEE -> ANNULEE`).
9. **Test d'une transition interdite** : tentative de modification d'une réservation annulée → validation de la réponse HTTP **409 Conflict**.

---

## 🔎 Endpoints & Outils de Diagnostic

| Module / Outil | URL / Port | Description |
| :--- | :--- | :--- |
| **Application React (Lumière)** | `http://localhost:3000` | Vitrine, recherche, réservations, recommandations, liste d’attente, facturation, clients, équipe et tableau de bord |
| **API Gateway** | `http://localhost:8080/api/v1` | Point d'entrée unique de toutes les requêtes |
| **Swagger UI (OpenAPI)** | `http://localhost:8081/swagger-ui.html` | Documentation interactive de l'API REST |
| **OpenAPI Spec (JSON)** | `http://localhost:8081/v3/api-docs` | Spécification OpenAPI 3 brute |
| **WSDL SOAP Billing** | `http://localhost:8083/ws/billing.wsdl` | Contrat WSDL publié par Spring-WS |
| **Actuator Gateway** | `http://localhost:8080/actuator/health` | État de santé de l'API Gateway |
| **Actuator Reservation**| `http://localhost:8081/actuator/health` | Santé, métriques et statut du Circuit Breaker |
| **Actuator Room** | `http://localhost:8082/actuator/health` | État de santé de Room Service |
| **Actuator Billing** | `http://localhost:8083/actuator/health` | État de santé de Billing Service |
| **Actuator Dashboard** | `http://localhost:8084/dashboard/actuator/health` | État de santé de Dashboard Service |
| **Serveur gRPC Room** | `localhost:9090` | Endpoint binaire gRPC Protobuf |
| **Dashboard temps réel** | `http://localhost:8080/dashboard/` (ou `http://localhost:3000` pour le personnel) | Occupation en direct (SSE `/dashboard/stream`, JSON `/dashboard/api/snapshot`) |
| **Factures en attente** | `http://localhost:8080/api/v1/invoices/pending` | File `EN_ATTENTE` + état du circuit breaker |
| **Kafka (hôte)** | `localhost:9094` | Topic `hotel.events` (événements métier) |

---

## 💡 Innovations

Tous les événements métier passent par un **outbox transactionnel** (`outbox_events`) publié vers le topic Kafka `hotel.events` (clé = chambre). La livraison est *au moins une fois* et chaque consommateur déduplique par `eventId` (`processed_events`).

### 1. Tarification dynamique (room-service)
- Le prix est calculé par `PricingEngine` à partir de facteurs **réels** : occupation de l'hôtel sur la période, saison et périodes de pointe, week-end, demande de la catégorie, délai avant l'arrivée.
- Le calcul est transparent et configurable : section `pricing:` de `room-service/application.yml`. La variation totale est bornée par un garde-fou (−20 % / +25 %).
- Les réponses affichent le prix initial, le prix ajusté et la liste des raisons, par exemple `GET /api/v1/rooms/available` (champ `pricing`).
- Le devis est **figé dans la réservation** (`basePricePerNight`, `pricePerNight`, `pricing`). Une réservation confirmée ne peut plus être modifiée, donc jamais re-tarifée.
- Tests unitaires : `PricingEngineTest` et `BusinessRulesTest`.

### 2. Liste d'attente intelligente avec Kafka (reservation-service)
- `POST /api/v1/waitlist` `{clientId, roomType?, minCapacity?, checkIn, checkOut, contactEmail?, contactPhone?}`. L'appel répond `409` s'il reste une chambre libre ou si l'inscription existe déjà.
- Une annulation publie `RESERVATION_CANCELLED`. Le consommateur cherche les inscriptions compatibles, triées par **fidélité** (OR ≥ 5 séjours confirmés > ARGENT ≥ 2 > BRONZE), puis par **date d'inscription**.
- La chambre est bloquée pour l'offre envoyée au premier de la liste. L'offre expire après `WAITLIST_OFFER_TTL_SECONDS` (900 s par défaut).
- Si le client refuse (`POST /waitlist/offers/{id}/decline`) ou laisse expirer l'offre, elle passe automatiquement au suivant.
- `POST /waitlist/offers/{id}/accept` crée la réservation au prix de l'offre. Une seconde acceptation répond `409`.
- Cohérence : verrou pessimiste sur l'offre, une seule offre active par inscription (index unique), événements dupliqués ignorés.

### 3. Recommandation de chambres (gRPC `RecommendRooms`)
- `GET /api/v1/rooms/recommendations?checkIn&checkOut&guests&budget&view&floor&amenities&type&clientId&limit`.
- Score pondéré sur 100 et explicable. Les critères sont le budget (30), la capacité (20), la vue (15), l'étage (10), les équipements (15) et l'historique du client (10). La disponibilité et la capacité servent de filtres.
- Un critère non renseigné est exclu et le score est renormalisé. Chaque chambre a un détail par critère et un résumé, par exemple « r-201 : 93/100 — Dans le budget… ; Vue mer comme demandé… ».

### 4. Dashboard d'occupation en temps réel (dashboard-service)
- `http://localhost:8080/dashboard/` (et la vue **Tableau de bord** dans l'application React pour le personnel) affiche le total, les chambres disponibles, occupées et réservées, le taux d'occupation, l'évolution des disponibilités sur 14 nuits, l'occupation par catégorie, les réservations récentes, la liste d'attente, les factures en attente et le flux d'événements.
- Les données sont réelles : l'occupation vient de room-service (gRPC `GetOccupancy`), le reste de reservation-service.
- Chaque événement Kafka déclenche un recalcul, poussé aux navigateurs en **SSE**. Si une source tombe, la dernière valeur réelle reste affichée avec un bandeau d'alerte : aucune donnée inventée.

### 5. Résilience de la facturation
Voir [Résilience](#-résilience--gestion-des-défaillances-resilience4j). Démonstration complète :
```powershell
powershell -ExecutionPolicy Bypass -File .\demo-panne-billing.ps1
```
Le script arrête billing-service, confirme deux réservations (réponse sans erreur en 3 s au plus, facture `EN_ATTENTE`, HTTP 202, circuit `OPEN`), redémarre billing, puis attend la reprise automatique (`EMISE`). Il vérifie enfin qu'il n'existe qu'une seule facture par réservation dans MySQL.

### Événements Kafka (`hotel.events`)
| Type | Producteur | Consommateurs |
| :--- | :--- | :--- |
| `RESERVATION_CREATED`, `RESERVATION_UPDATED`, `RESERVATION_CONFIRMED` | reservation-service | dashboard |
| `RESERVATION_CANCELLED` | reservation-service | **liste d'attente** (proposition de la chambre libérée), dashboard |
| `WAITLIST_JOINED`, `WAITLIST_OFFER_CREATED`, `WAITLIST_OFFER_ACCEPTED` | reservation-service | dashboard |
| `WAITLIST_OFFER_DECLINED`, `WAITLIST_OFFER_EXPIRED`, `WAITLIST_OFFER_CANCELLED` | reservation-service | **liste d'attente** (client suivant), dashboard |
| `INVOICE_PENDING`, `INVOICE_ISSUED` | reservation-service | dashboard |

Pour observer le flux : `docker compose exec kafka /opt/kafka/bin/kafka-console-consumer.sh --bootstrap-server localhost:9092 --topic hotel.events --from-beginning --property print.key=true`.

### Accès par interface ou par API
| Fonctionnalité | Frontend React (`:3000`) | Dashboard autonome (`:8080/dashboard/`) | API REST / Swagger |
| :--- | :---: | :---: | :---: |
| Vitrine, recherche & disponibilités | ✅ `Destinations & Séjours` / `Chambres & Suites` | — | ✅ `GET /rooms/available` |
| Tarification dynamique (devis, raisons) | ✅ Affichée dans les résultats et réservations | ✅ Prix initial → ajusté | ✅ `GET /rooms/available`, réservations |
| Recommandations explicables | ✅ Bouton *Nos recommandations* | — | ✅ `GET /rooms/recommendations` |
| Clients, réservations, confirmation, facture | ✅ `Clients`, `Mes séjours` / `Réservations` | Lecture seule | ✅ `/clients`, `/reservations` |
| Liste d'attente (inscription, offres, suivi) | ✅ `Liste d’attente` | Compteurs (lecture seule) | ✅ `/waitlist…` |
| Factures en attente & état du circuit SOAP | ✅ `Facturation` (personnel) | Compteur + état circuit | ✅ `GET /invoices/pending` |
| Occupation temps réel & flux d'événements SSE | ✅ `Tableau de bord` (personnel) | ✅ Supervision complète | ✅ `/dashboard/api/snapshot`, `/dashboard/stream` |
| Gestion des comptes & rôles | ✅ `Équipe` (admin), `Mon compte` | — | ✅ `/auth/users`, `/auth/me` |

### Démonstration pas à pas (sans redémarrer la stack)
Toutes les actions sont accessibles depuis l'interface **Lumière** (`http://localhost:3000`) ou via la gateway `http://localhost:8080/api/v1`. Ouvrez le tableau de bord à côté pour suivre les effets en direct.

1. **Tarification dynamique** : `GET /rooms/available?checkIn=2028-07-14&checkOut=2028-07-17`. Le champ `pricing` affiche la haute saison, le week-end, l'occupation, etc. En février, la basse saison et la réservation anticipée font baisser le prix. Une réservation garde son devis (`basePricePerNight`, `pricePerNight`, `pricing`), et une réservation confirmée ne peut plus être modifiée (409).
2. **Recommandation** : bouton *Nos recommandations* sur `Chambres & Suites`, ou `GET /rooms/recommendations?checkIn=…&checkOut=…&guests=2&budget=150&view=MER&amenities=WIFI&amenities=BALCON&clientId=<id>`. La réponse donne un score sur 100 et un détail par critère.
3. **Liste d'attente** :
   - Réservez toutes les suites d'une période (`type=SUITE`).
   - Inscrivez deux ou trois clients depuis la page `Liste d’attente` ou `POST /waitlist`. Un client ayant 2 séjours confirmés passe ARGENT et devient prioritaire.
   - Annulez une suite avec `DELETE /reservations/{id}` (ou depuis `Réservations`). En 1 s environ, `GET /waitlist/{entryId}` montre la proposition (`currentOffer`).
   - `…/decline` fait passer la proposition au suivant ; `…/accept` crée la réservation.
   - Une proposition expire après `WAITLIST_OFFER_TTL_SECONDS` (900 s). Pour une démo rapide, redémarrez **uniquement** reservation-service avec une valeur courte : `$env:WAITLIST_OFFER_TTL_SECONDS=30; docker compose up -d --no-deps reservation-service` (PowerShell). Remettez ensuite la valeur par défaut avec `Remove-Item Env:WAITLIST_OFFER_TTL_SECONDS` puis la même commande.
4. **Dashboard** : créez ou annulez une réservation pour ce soir. Le taux d'occupation, les tuiles et le flux d'événements changent sans recharger la page (SSE).
5. **Panne de billing** : `powershell -ExecutionPolicy Bypass -File .\demo-panne-billing.ps1`. Le script n'arrête et ne relance que `billing-service`.

Mettre à jour un seul service sans toucher au reste :
```powershell
mvn -pl <service> -am package -DskipTests
docker compose up -d --no-deps --build <service>
```

#!/usr/bin/env bash
set -e

GATEWAY_URL="http://localhost:8080/api/v1"

echo "=========================================================="
echo "  HotelBooking SOA End-to-End Test Scenario"
echo "=========================================================="

echo -e "\n[1] Consultation des chambres disponibles (REST -> gRPC StreamAvailableRooms)..."
ROOMS_RESP=$(curl -s "$GATEWAY_URL/rooms/available?checkIn=2026-12-01&checkOut=2026-12-05&minCapacity=2")
echo "Réponse: $ROOMS_RESP"

ROOM_ID=$(echo "$ROOMS_RESP" | grep -o '"id":"[^"]*' | head -1 | cut -d'"' -f4)
if [ -z "$ROOM_ID" ]; then
    ROOM_ID="r-102"
fi
echo "Chambre sélectionnée : $ROOM_ID"

echo -e "\n[2] Inscription d'un client (POST /auth/register, login JWT)..."
RANDOM_SUFFIX=$RANDOM
CLIENT_PASSWORD="Client-$RANDOM$RANDOM$RANDOM"
SESSION_RESP=$(curl -s -X POST "$GATEWAY_URL/auth/register" \
  -H "Content-Type: application/json" \
  -d "{\"firstName\":\"Mohamed\",\"lastName\":\"Trabelsi\",\"email\":\"client_${RANDOM_SUFFIX}@example.tn\",\"phone\":\"+216 20 111 222\",\"password\":\"$CLIENT_PASSWORD\"}")
TOKEN=$(echo "$SESSION_RESP" | grep -o '"accessToken":"[^"]*' | cut -d'"' -f4)
CLIENT_ID=$(echo "$SESSION_RESP" | grep -o '"clientId":"[^"]*' | head -1 | cut -d'"' -f4)
AUTH="Authorization: Bearer $TOKEN"
echo "Client ID: $CLIENT_ID (connecté, rôle CLIENT)"

echo -e "\n[3] Consultation du client (GET /clients/$CLIENT_ID)..."
curl -s -H "$AUTH" "$GATEWAY_URL/clients/$CLIENT_ID"
echo ""

echo -e "\n[4] Création d'une réservation (POST /reservations)..."
RES_RESP=$(curl -s -X POST "$GATEWAY_URL/reservations" -H "$AUTH" \
  -H "Content-Type: application/json" \
  -d "{\"clientId\":\"$CLIENT_ID\",\"roomId\":\"$ROOM_ID\",\"checkIn\":\"2026-12-01\",\"checkOut\":\"2026-12-05\"}")
echo "Réponse: $RES_RESP"

RES_ID=$(echo "$RES_RESP" | grep -o '"id":"[^"]*' | head -1 | cut -d'"' -f4)
echo "Reservation ID: $RES_ID"

echo -e "\n[5] Confirmation de la réservation (POST /reservations/$RES_ID/confirm)..."
CONFIRM_RESP=$(curl -s -X POST -H "$AUTH" "$GATEWAY_URL/reservations/$RES_ID/confirm")
echo "Réponse: $CONFIRM_RESP"

echo -e "\n[6] Consultation de la facture générée (GET /reservations/$RES_ID/invoice)..."
INVOICE_RESP=$(curl -s -H "$AUTH" "$GATEWAY_URL/reservations/$RES_ID/invoice")
echo "Réponse: $INVOICE_RESP"

echo -e "\n[7] Annulation de la réservation (DELETE /reservations/$RES_ID)..."
CANCEL_RESP=$(curl -s -X DELETE -H "$AUTH" "$GATEWAY_URL/reservations/$RES_ID")
echo "Réponse: $CANCEL_RESP"

echo -e "\n[8] Contrôle d'accès : liste globale refusée au client (attendu 403), appel anonyme refusé (attendu 401)..."
echo "Client  -> HTTP $(curl -s -o /dev/null -w '%{http_code}' -H "$AUTH" "$GATEWAY_URL/reservations?limit=5")"
echo "Anonyme -> HTTP $(curl -s -o /dev/null -w '%{http_code}' "$GATEWAY_URL/reservations/$RES_ID")"

echo -e "\n=========================================================="
echo "  Scénario complété avec succès !"
echo "=========================================================="

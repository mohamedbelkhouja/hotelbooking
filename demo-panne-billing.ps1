# Démonstration - Innovation 5 : résilience de la facturation
# Panne simulée de billing-service -> facture EN_ATTENTE (jamais perdue) -> reprise automatique -> EMISE, sans doublon.
# Prérequis : la stack tourne (docker compose up -d). Lancer depuis la racine du projet :
#   powershell -ExecutionPolicy Bypass -File .\demo-panne-billing.ps1
# Astuce : ouvrir http://localhost:8080/dashboard/ à côté pour suivre la démo en direct.

$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
$Api = "http://localhost:8080/api/v1"

# Connexion en tant que réceptionniste (compte par défaut, mot de passe dans .env)
$receptionPwd = (Get-Content (Join-Path $PSScriptRoot ".env") | Where-Object { $_ -match '^AUTH_RECEPTION_PASSWORD=' }) -replace '^AUTH_RECEPTION_PASSWORD=', ''
if (-not $receptionPwd) { throw "AUTH_RECEPTION_PASSWORD absent de .env" }
$login = Invoke-RestMethod -Uri "$Api/auth/login" -Method Post -ContentType "application/json" `
    -Body (@{ username = "reception"; password = $receptionPwd } | ConvertTo-Json)
$H = @{ Authorization = "Bearer $($login.accessToken)" }

function Step($text) { Write-Host "`n=== $text" -ForegroundColor Yellow }
function Info($text) { Write-Host "    $text" }
function Ok($text)   { Write-Host "    OK  $text" -ForegroundColor Green }
function Post($url, $body) {
    if ($body) { Invoke-RestMethod -Uri $url -Method Post -Headers $H -Body ($body | ConvertTo-Json) -ContentType "application/json; charset=utf-8" }
    else { Invoke-RestMethod -Uri $url -Method Post -Headers $H }
}
function Get-InvoiceHttp($id) {
    try {
        $r = Invoke-WebRequest -Uri "$Api/reservations/$id/invoice" -Headers $H -UseBasicParsing
        # Windows PowerShell 5.1 décode en ISO-8859-1 sans charset explicite : on relit en UTF-8
        $json = [Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray())
        return @{ Code = [int]$r.StatusCode; Body = ($json | ConvertFrom-Json) }
    } catch {
        return @{ Code = [int]$_.Exception.Response.StatusCode; Body = $null }
    }
}
function Count-Invoices($id) {
    $sql = "SELECT COUNT(*) FROM invoices WHERE reservation_id='$id'"
    # requête passée sur stdin : pas de guillemets imbriqués (mal transmis par PowerShell 5.1)
    $out = $sql | docker compose exec -T billing-db sh -c 'MYSQL_PWD=$MYSQL_PASSWORD mysql -N -u$MYSQL_USER $MYSQL_DATABASE'
    return [int](($out | Select-Object -Last 1).ToString().Trim())
}

# ---------------------------------------------------------------------------------------------
Step "1. Préparation : un client et deux réservations"
$suffix = [Guid]::NewGuid().ToString().Substring(0, 8)
$client = Post "$Api/clients" @{ firstName = "Demo"; lastName = "Panne"; email = "demo_$suffix@example.tn"; phone = "+216 20 123 456" }
$start = (Get-Date).AddDays(120)
$reservations = @()
foreach ($i in 0..1) {
    $ci = $start.AddDays($i * 3).ToString("yyyy-MM-dd")
    $co = $start.AddDays($i * 3 + 2).ToString("yyyy-MM-dd")
    $avail = Invoke-RestMethod -Uri "$Api/rooms/available?checkIn=$ci&checkOut=$co&minCapacity=1"
    $res = Post "$Api/reservations" @{ clientId = $client.id; roomId = $avail[0].id; checkIn = $ci; checkOut = $co }
    $reservations += $res
    Info ("Réservation {0} : chambre {1}, {2} -> {3}, {4} EUR/nuit" -f $res.id, $res.roomId, $ci, $co, $res.pricePerNight)
}

# ---------------------------------------------------------------------------------------------
Step "2. PANNE SIMULÉE : arrêt de billing-service"
docker compose stop billing-service | Out-Null
Ok "billing-service arrêté"

Step "3. Confirmation pendant la panne : la réservation est confirmée, la facture reste EN_ATTENTE"
foreach ($res in $reservations) {
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $c = Post "$Api/reservations/$($res.id)/confirm"
    $sw.Stop()
    Info ("{0} -> statut {1}, facture {2} (réponse en {3:N2} s, aucune erreur renvoyée au client)" -f $res.id, $c.status, $c.invoiceStatus, $sw.Elapsed.TotalSeconds)
}
$inv = Get-InvoiceHttp $reservations[0].id
Info ("GET /reservations/{{id}}/invoice -> HTTP {0} : {1}" -f $inv.Code, $inv.Body.message)
Info ("Tentatives : {0}, dernière erreur : {1}" -f $inv.Body.attempts, $inv.Body.lastError)

Step "4. Détection de l'indisponibilité : file des factures en attente et circuit breaker"
$pending = Invoke-RestMethod -Uri "$Api/invoices/pending" -Headers $H
Info ("Circuit breaker 'billing' : {0} ; factures en attente : {1}" -f $pending.circuitBreakerState, $pending.pendingCount)
Info "Les demandes sont stockées en base (table invoice_requests) : un redémarrage de reservation-service ne les perd pas."
Info "Attente de 15 s pendant la panne (le job de reprise ne martèle pas billing : circuit ouvert = pas d'appel)..."
Start-Sleep -Seconds 15
$pending = Invoke-RestMethod -Uri "$Api/invoices/pending" -Headers $H
Info ("Circuit breaker : {0} ; toujours {1} facture(s) en attente" -f $pending.circuitBreakerState, $pending.pendingCount)

# ---------------------------------------------------------------------------------------------
Step "5. RÉTABLISSEMENT : redémarrage de billing-service"
docker compose start billing-service | Out-Null
Ok "billing-service redémarré ; aucune action manuelle : la reprise est automatique"
$sw = [Diagnostics.Stopwatch]::StartNew()
$done = $false
while (-not $done -and $sw.Elapsed.TotalSeconds -lt 180) {
    Start-Sleep -Seconds 5
    $states = $reservations | ForEach-Object { (Invoke-RestMethod -Uri "$Api/reservations/$($_.id)" -Headers $H).invoiceStatus }
    Info ("{0,5:N0} s : factures {1}" -f $sw.Elapsed.TotalSeconds, ($states -join ", "))
    $done = -not ($states -contains "EN_ATTENTE")
}
if (-not $done) { Write-Host "    Les factures ne sont pas encore émises (billing démarre lentement ?) : relancer l'étape 6 plus tard." -ForegroundColor Red; exit 1 }
Ok ("Toutes les factures émises {0:N0} s après le redémarrage" -f $sw.Elapsed.TotalSeconds)

# ---------------------------------------------------------------------------------------------
Step "6. Vérifications : facture réelle, statut métier, pas de doublon"
foreach ($res in $reservations) {
    $inv = Get-InvoiceHttp $res.id
    $count = Count-Invoices $res.id
    Info ("{0} : HTTP {1}, facture {2}, statut {3}, {4} EUR TTC, factures en base billing : {5}" -f $res.id, $inv.Code, $inv.Body.invoiceId, $inv.Body.status, $inv.Body.amountTTC, $count)
    if ($count -ne 1) { Write-Host "    ÉCHEC : $count facture(s) pour cette réservation" -ForegroundColor Red; exit 1 }
}
Ok "Une seule facture par réservation"

Info "Nouvelle confirmation de la même réservation (double clic / rejeu) :"
try { Post "$Api/reservations/$($reservations[0].id)/confirm" | Out-Null; Info "acceptée" }
catch { Info ("refusée : HTTP {0}" -f [int]$_.Exception.Response.StatusCode) }
Info ("Factures en base pour cette réservation : {0}" -f (Count-Invoices $reservations[0].id))
$pending = Invoke-RestMethod -Uri "$Api/invoices/pending" -Headers $H
Ok ("Circuit breaker : {0} ; factures en attente : {1}" -f $pending.circuitBreakerState, $pending.pendingCount)
Write-Host "`nDémonstration terminée." -ForegroundColor Cyan

import { useEffect, useState, type FormEvent, type ReactNode } from "react";
import { Badge, Button, Input, Spinner } from "@chakra-ui/react";
import {
  ArrowDownRight,
  ArrowUpRight,
  BedDouble,
  CalendarDays,
  Check,
  ChevronRight,
  CircleHelp,
  Clock3,
  CreditCard,
  FileText,
  Plus,
  RefreshCw,
  ShieldCheck,
  Sparkles,
  Users,
  X,
} from "lucide-react";
import { hotelApi, watchDashboard } from "./api";
import type {
  Client,
  DashboardSnapshot,
  InvoiceQueue,
  Notice,
  Recommendation,
  Reservation,
  Role,
  Room,
  RoomType,
  User,
  WaitlistEntry,
} from "./types";
import { formatDate, formatMoney, notifyError, StatusBadge } from "./ui";

type Props = {
  notify: (notice: Notice) => void;
  onChanged: () => void;
};

const roomTypeOptions: Array<{ value: RoomType; label: string }> = [
  { value: "SIMPLE", label: "Chambre simple" },
  { value: "DOUBLE", label: "Chambre double" },
  { value: "SUITE", label: "Suite" },
];

function localDate(offset = 0): string {
  const date = new Date();
  date.setDate(date.getDate() + offset);
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, "0")}-${String(date.getDate()).padStart(2, "0")}`;
}

function dayCount(from: string, to: string): number {
  const start = new Date(`${from}T00:00:00`).getTime();
  const end = new Date(`${to}T00:00:00`).getTime();
  return Math.max(1, Math.round((end - start) / 86_400_000));
}

function Field({
  label,
  children,
  hint,
}: {
  label: string;
  children: ReactNode;
  hint?: string;
}) {
  return <label className="field"><span>{label}</span>{children}{hint && <small>{hint}</small>}</label>;
}

function SelectField({
  label,
  name,
  options,
  defaultValue,
  required,
}: {
  label: string;
  name: string;
  options: Array<{ value: string; label: string }>;
  defaultValue?: string;
  required?: boolean;
}) {
  return (
    <Field label={label}>
      <select name={name} defaultValue={defaultValue ?? ""} required={required}>
        {!required && <option value="">Tous les types</option>}
        {options.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
      </select>
    </Field>
  );
}

function ErrorState({ message, retry }: { message: string; retry?: () => void }) {
  return <div className="error-state"><CircleHelp size={20} /><span>{message}</span>{retry && <button type="button" onClick={retry}>Réessayer</button>}</div>;
}

function LoadingState({ label = "Chargement…" }: { label?: string }) {
  return <div className="inline-loading"><Spinner size="sm" /> {label}</div>;
}

function EmptyState({ title, message, action }: { title: string; message: string; action?: ReactNode }) {
  return <div className="empty-card"><span className="empty-icon"><BedDouble size={22} /></span><strong>{title}</strong><span>{message}</span>{action}</div>;
}

async function mutate(
  notify: Props["notify"],
  onChanged: Props["onChanged"],
  success: string,
  action: () => Promise<unknown>,
) {
  try {
    await action();
    notify({ message: success, tone: "success" });
    onChanged();
  } catch (error) {
    notifyError(notify, error);
  }
}

function RoomCard({
  room,
  dates,
  onBook,
}: {
  room: Room;
  dates: { checkIn: string; checkOut: string };
  onBook: (room: Room) => void;
}) {
  const nights = dayCount(dates.checkIn, dates.checkOut);
  return (
    <article className="room-card">
      <div className={`room-photo room-${room.type.toLowerCase()}`}><div className="room-photo-label">{room.view || "Séjour élégant"}</div><span className="room-type">{room.type}</span></div>
      <div className="room-content">
        <div className="room-card-heading"><div><span className="eyebrow">CHAMBRE {room.number || room.id}</span><h3>{room.type === "SUITE" ? "Suite signature" : room.type === "DOUBLE" ? "Chambre double" : "Chambre simple"}</h3></div><span className="capacity-label"><Users size={15} /> {room.capacity} pers.</span></div>
        <p className="room-description">{room.amenities?.slice(0, 3).join(" · ") || "Confort raffiné, accueil chaleureux et tout le nécessaire pour votre séjour."}</p>
        {room.amenities && room.amenities.length > 3 && <div className="amenity-list">{room.amenities.slice(0, 5).map((amenity) => <span key={amenity}>{amenity}</span>)}</div>}
        <div className="room-card-footer"><div><strong>{formatMoney(room.pricePerNight)}</strong><span> / nuit · {formatMoney(room.pricePerNight * nights)} au total</span>{room.basePricePerNight > room.pricePerNight && <small>Tarif de base {formatMoney(room.basePricePerNight)}</small>}</div><Button className="primary-button compact-button" onClick={() => onBook(room)}>Réserver <ChevronRight size={16} /></Button></div>
      </div>
    </article>
  );
}

export function BookingPage({ user, notify, onChanged }: Props & { user: User }) {
  const [rooms, setRooms] = useState<Room[]>([]);
  const [suggestions, setSuggestions] = useState<Recommendation[]>([]);
  const [profileSummary, setProfileSummary] = useState("");
  const [searched, setSearched] = useState(false);
  const [loading, setLoading] = useState(false);
  const [searchError, setSearchError] = useState("");
  const [dates, setDates] = useState({ checkIn: localDate(1), checkOut: localDate(2) });
  const [criteria, setCriteria] = useState<{ type?: string; minCapacity?: string; guests?: string; clientId?: string }>({});

  async function search(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const checkIn = String(form.get("checkIn") ?? "");
    const checkOut = String(form.get("checkOut") ?? "");
    const type = String(form.get("type") ?? "");
    const minCapacity = String(form.get("minCapacity") ?? "");
    const clientId = user.clientId || String(form.get("clientId") ?? "");
    const guests = minCapacity;
    if (checkOut <= checkIn) {
      setSearchError("La date de départ doit être postérieure à la date d’arrivée.");
      return;
    }
    const params = new URLSearchParams({ checkIn, checkOut });
    if (type) params.set("type", type);
    if (minCapacity) params.set("minCapacity", minCapacity);
    setDates({ checkIn, checkOut });
    setCriteria({ type, minCapacity, guests, clientId });
    setLoading(true);
    setSearchError("");
    setSuggestions([]);
    setProfileSummary("");
    setSearched(true);
    try {
      setRooms(await hotelApi.availableRooms(params));
    } catch (error) {
      setRooms([]);
      setSearchError(error instanceof Error ? error.message : "Recherche impossible.");
    } finally {
      setLoading(false);
    }
  }

  async function loadRecommendations() {
    const params = new URLSearchParams({ checkIn: dates.checkIn, checkOut: dates.checkOut });
    if (criteria.type) params.set("type", criteria.type);
    if (criteria.guests) params.set("guests", criteria.guests);
    if (criteria.clientId) params.set("clientId", criteria.clientId);
    setLoading(true);
    setSearchError("");
    try {
      const result = await hotelApi.recommendations(params);
      setSuggestions(result.recommendations ?? []);
      setProfileSummary(result.profileSummary ?? "");
      if (!result.recommendations?.length) notify({ message: "Aucune recommandation disponible pour ces critères.", tone: "error" });
    } catch (error) {
      setSearchError(error instanceof Error ? error.message : "Recommandations indisponibles.");
    } finally {
      setLoading(false);
    }
  }

  function book(room: Room) {
    if (!user.clientId && !criteria.clientId) {
      notify({ message: "Saisissez l’identifiant du client avant de réserver.", tone: "error" });
      return;
    }
    void mutate(notify, onChanged, "Réservation créée avec succès.", () =>
      hotelApi.createReservation({
        clientId: user.clientId || criteria.clientId!,
        roomId: room.id,
        checkIn: dates.checkIn,
        checkOut: dates.checkOut,
      }),
    );
  }

  async function joinWaitlist() {
    if (!user.clientId && !criteria.clientId) {
      notify({ message: "Saisissez l’identifiant du client pour rejoindre la liste.", tone: "error" });
      return;
    }
    await mutate(notify, onChanged, "Votre demande a été ajoutée à la liste d’attente.", () =>
      hotelApi.joinWaitlist({
        clientId: user.clientId || criteria.clientId!,
        roomType: criteria.type || undefined,
        minCapacity: criteria.minCapacity ? Number(criteria.minCapacity) : undefined,
        checkIn: dates.checkIn,
        checkOut: dates.checkOut,
      }),
    );
  }

  return (
    <div className="content-stack">
      <section className="search-panel">
        <div className="panel-heading"><div><span className="eyebrow">TROUVEZ VOTRE REFUGE</span><h2>Quand souhaitez-vous partir ?</h2></div><span className="search-panel-icon"><CalendarDays size={20} /></span></div>
        <form className="search-form" onSubmit={search}>
          <Field label="Arrivée"><Input name="checkIn" type="date" min={localDate()} defaultValue={dates.checkIn} required /></Field>
          <Field label="Départ"><Input name="checkOut" type="date" min={localDate(1)} defaultValue={dates.checkOut} required /></Field>
          <SelectField label="Type de chambre" name="type" options={roomTypeOptions} />
          <Field label="Voyageurs"><Input name="minCapacity" type="number" min={1} max={12} placeholder="1" defaultValue="1" /></Field>
          {!user.clientId && <Field label="ID client" hint="Pour réserver au nom d’un client"><Input name="clientId" placeholder="UUID du client" /></Field>}
          <Button type="submit" className="primary-button search-button" disabled={loading}>{loading ? <Spinner size="sm" /> : <CalendarDays size={17} />} Rechercher</Button>
        </form>
        <div className="search-assurance"><ShieldCheck size={15} /> Disponibilités et prix mis à jour en temps réel</div>
      </section>

      {searchError && <ErrorState message={searchError} />}
      {loading && <LoadingState label="Recherche de chambres disponibles…" />}
      {!loading && searched && !searchError && rooms.length > 0 && (
        <section className="content-stack">
          <div className="section-heading results-heading"><div><span className="eyebrow">{rooms.length} DISPONIBILITÉ{rooms.length > 1 ? "S" : ""}</span><h2>Des chambres pour vous</h2></div><Button className="outline-button" onClick={loadRecommendations}><Sparkles size={16} /> Nos recommandations</Button></div>
          {suggestions.length > 0 && <div className="recommendation-banner"><Sparkles size={17} /><div><strong>Recommandé pour vous</strong><span>{profileSummary || "Nos suggestions selon vos critères"}</span></div></div>}
          <div className="room-grid">{rooms.map((room) => <RoomCard key={room.id} room={room} dates={dates} onBook={book} />)}</div>
          {suggestions.length > 0 && <div className="recommendation-list">{suggestions.map((item) => <div key={item.room.id} className="recommendation-row"><span className="recommendation-rank">#{item.rank}</span><div><strong>Chambre {item.room.number || item.room.id} · {item.room.type}</strong><span>{item.summary}</span>{item.details?.length ? <details className="score-details"><summary>Comprendre le score</summary><ul>{item.details.map((detail, index) => <li key={`${detail.criterion ?? "critère"}-${index}`}><strong>{detail.criterion ?? "Critère"}</strong>{detail.explanation && <span>{detail.explanation}</span>}<small>{detail.applicable === false ? "Non applicable" : `${detail.points ?? 0} pts${detail.weight === undefined ? "" : ` · poids ${detail.weight}`}`}</small></li>)}</ul></details> : null}</div><Badge className="score-badge">{item.scoreLabel || `${item.score}/100`}</Badge></div>)}</div>}
        </section>
      )}
      {!loading && searched && !searchError && rooms.length === 0 && <EmptyState title="Aucune chambre disponible sur ces dates" message="Essayez d’autres dates ou rejoignez la liste d’attente. Nous vous préviendrons dès qu’une chambre se libère." action={<Button className="outline-button" onClick={joinWaitlist}><Plus size={16} /> Rejoindre la liste d’attente</Button>} />}
      {!searched && <div className="booking-tip"><Sparkles size={18} /><span><strong>Un conseil :</strong> les réservations anticipées offrent plus de choix parmi nos chambres et suites.</span></div>}
    </div>
  );
}

export function OverviewPage({ notify, onChanged }: Props & { user: User }) {
  const [snapshot, setSnapshot] = useState<DashboardSnapshot | null>(null);
  const [error, setError] = useState("");
  const [lastUpdated, setLastUpdated] = useState("");
  const [loading, setLoading] = useState(true);
  const [live, setLive] = useState(false);

  useEffect(() => {
    let active = true;
    const controller = new AbortController();
    let fallbackTimer: number | undefined;
    const refresh = async () => {
      try {
        const data = await hotelApi.dashboard();
        if (active) {
          setSnapshot(data);
          setError("");
          setLastUpdated(new Date().toLocaleTimeString("fr-FR", { hour: "2-digit", minute: "2-digit" }));
        }
      } catch (cause) {
        if (active) setError(cause instanceof Error ? cause.message : "Le tableau de bord est indisponible.");
      } finally {
        if (active) setLoading(false);
      }
    };
    const startStream = async () => {
      await refresh();
      try {
        await watchDashboard(
          controller.signal,
          (data) => {
            if (active) {
              setSnapshot(data);
              setError("");
              setLastUpdated(new Date().toLocaleTimeString("fr-FR", { hour: "2-digit", minute: "2-digit" }));
            }
          },
          () => { if (active) setLive(true); },
        );
        if (active && !controller.signal.aborted) {
          setLive(false);
          fallbackTimer = window.setInterval(() => { void refresh(); }, 15_000);
        }
      } catch (cause) {
        if (active && !controller.signal.aborted) {
          setLive(false);
          setError(cause instanceof Error ? cause.message : "Le flux temps réel est indisponible.");
          fallbackTimer = window.setInterval(() => { void refresh(); }, 15_000);
        }
      }
    };
    void startStream();
    return () => {
      active = false;
      controller.abort();
      if (fallbackTimer !== undefined) window.clearInterval(fallbackTimer);
    };
  }, []);

  async function confirm(id: string) {
    await mutate(notify, onChanged, "Réservation confirmée et demande de facture transmise.", () => hotelApi.confirmReservation(id));
  }

  const occupancy = snapshot?.occupancy;
  const occupancyRate = Number(occupancy?.occupancyRate ?? 0);
  const daily = occupancy?.daily ?? [];
  const dailyMax = Math.max(1, ...daily.map((day) => day.bookedRooms));

  if (loading && !snapshot) return <LoadingState label="Chargement du tableau de bord…" />;
  if (error && !snapshot) return <ErrorState message={error} retry={() => window.location.reload()} />;

  return (
    <div className="content-stack">
      {error && <div className="inline-warning"><CircleHelp size={17} /> Actualisation impossible : {error}</div>}
      {snapshot?.errors && snapshot.errors.length > 0 && <div className="inline-warning"><CircleHelp size={17} /> {snapshot.errors.join(" · ")}</div>}
      <div className="metrics-grid">
        <MetricCard label="Chambres disponibles" value={occupancy?.availableRooms ?? "—"} icon={<BedDouble size={18} />} trend="Dates d’aujourd’hui" tone="green" />
        <MetricCard label="Chambres occupées" value={occupancy?.occupiedRooms ?? "—"} icon={<Users size={18} />} trend={`Sur ${occupancy?.totalRooms ?? "—"} chambres`} tone="blue" />
        <MetricCard label="Taux d’occupation" value={occupancy ? `${occupancyRate.toFixed(0)}%` : "—"} icon={<ChartIcon />} trend="Occupation actuelle" tone="amber" />
        <MetricCard label="Demandes en attente" value={snapshot?.invoices?.pendingCount ?? "—"} icon={<CreditCard size={18} />} trend={`Facturation · ${snapshot?.invoices?.circuitBreakerState ?? "—"}`} tone="rose" />
      </div>
      <div className="dashboard-grid">
        <section className="surface-card occupancy-card">
          <div className="section-heading"><div><span className="eyebrow">SUIVI DE L’OCCUPATION</span><h2>Disponibilités à venir</h2></div><Badge className={`live-badge ${live ? "" : "is-polling"}`}><span /> {live ? "En direct" : "Actualisation"}</Badge></div>
          {daily.length > 0 ? <div className="occupancy-chart">{daily.slice(0, 14).map((day) => <div key={day.date} className="chart-column" title={`${formatDate(day.date)} · ${day.bookedRooms} réservées`}><div className="chart-bar-wrap"><div className="chart-bar" style={{ height: `${Math.max(4, (day.bookedRooms / dailyMax) * 100)}%` }} /></div><span>{new Date(`${day.date}T12:00:00`).toLocaleDateString("fr-FR", { day: "numeric" })}</span></div>)}</div> : <div className="chart-empty">Les disponibilités des 14 prochains jours apparaîtront ici.</div>}
          <div className="chart-legend"><span><i className="legend-dot green" /> Chambres réservées</span><small>Dernière mise à jour {lastUpdated || "—"} · actualisation 15 s</small></div>
        </section>
        <section className="surface-card">
          <div className="section-heading"><div><span className="eyebrow">SANTÉ DES SERVICES</span><h2>Vue opérationnelle</h2></div><ShieldCheck size={19} className="accent-icon" /></div>
          <div className="service-list">
            <div className="service-row"><span className="service-indicator" /><span><strong>Réservations</strong><small>{snapshot?.recentReservations?.length ?? 0} récentes</small></span><span className="service-ok">Opérationnel</span></div>
            <div className="service-row"><span className="service-indicator" /><span><strong>Liste d’attente</strong><small>{snapshot?.waitlist?.waiting ?? 0} en attente · {snapshot?.waitlist?.offersPending ?? 0} offres</small></span><span className="service-ok">Active</span></div>
            <div className="service-row"><span className={`service-indicator ${snapshot?.invoices?.circuitBreakerState === "OPEN" ? "is-warning" : ""}`} /><span><strong>Facturation</strong><small>Circuit {snapshot?.invoices?.circuitBreakerState ?? "inconnu"}</small></span><span className={snapshot?.invoices?.circuitBreakerState === "OPEN" ? "service-warning" : "service-ok"}>{snapshot?.invoices?.circuitBreakerState === "OPEN" ? "À vérifier" : "Disponible"}</span></div>
          </div>
        </section>
      </div>
      <section className="surface-card">
        <div className="section-heading"><div><span className="eyebrow">DERNIÈRE ACTIVITÉ</span><h2>Réservations récentes</h2></div><span className="small-muted">Mise à jour automatique</span></div>
        <ReservationTable reservations={(snapshot?.recentReservations ?? []).slice(0, 8)} staff onConfirm={confirm} />
      </section>
      <section className="surface-card event-card">
        <div className="section-heading"><div><span className="eyebrow">ÉVÉNEMENTS</span><h2>Activité récente</h2></div><RefreshCw size={17} className="muted-icon" /></div>
        {snapshot?.events?.length ? <div className="event-list">{snapshot.events.slice(0, 5).map((event, index) => <div className="event-row" key={`${event.occurredAt ?? index}-${index}`}><span className="event-dot" /><span><strong>{event.summary || event.eventType || "Mise à jour"}</strong><small>{event.occurredAt ? new Date(event.occurredAt).toLocaleString("fr-FR") : "—"}</small></span></div>)}</div> : <p className="muted compact-empty">Les événements récents seront affichés ici.</p>}
      </section>
    </div>
  );
}

function ChartIcon() {
  return <span className="chart-icon-glyph">↗</span>;
}

function MetricCard({ label, value, icon, trend, tone }: { label: string; value: string | number; icon: ReactNode; trend: string; tone: string }) {
  return <div className="metric-card"><div className={`metric-icon ${tone}`}>{icon}</div><span className="metric-label">{label}</span><strong className="metric-value">{value}</strong><span className="metric-trend">{trend}</span><ArrowUpRight size={15} className="metric-corner" /></div>;
}

export function ReservationsPage({ user, notify, onChanged }: Props & { user: User }) {
  const staff = user.role !== "CLIENT";
  const [reservations, setReservations] = useState<Reservation[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [editing, setEditing] = useState<string | null>(null);
  const [invoice, setInvoice] = useState<{ id: string; body: unknown } | null>(null);

  async function load() {
    setLoading(true);
    setError("");
    try {
      if (staff) setReservations(await hotelApi.staffReservations());
      else if (user.clientId) setReservations(await hotelApi.clientReservations(user.clientId));
      else setReservations([]);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "Impossible de charger les réservations.");
    } finally {
      setLoading(false);
    }
  }

  useEffect(() => { void load(); }, [staff, user.clientId]);

  async function showInvoice(id: string) {
    try {
      setInvoice({ id, body: await hotelApi.reservationInvoice(id) });
    } catch (cause) {
      notifyError(notify, cause);
    }
  }

  if (loading) return <LoadingState label="Chargement des réservations…" />;
  if (error) return <ErrorState message={error} retry={() => void load()} />;
  if (!reservations.length) return <EmptyState title="Aucune réservation" message={staff ? "Les réservations enregistrées apparaîtront ici." : "Quand vous aurez réservé votre premier séjour, vous le retrouverez ici."} />;

  return (
    <div className="content-stack">
      <div className="list-toolbar"><span>{reservations.length} réservation{reservations.length === 1 ? "" : "s"}</span><button type="button" className="text-button" onClick={() => void load()}><RefreshCw size={15} /> Actualiser</button></div>
      <div className="reservation-list">{reservations.map((item) => <article key={item.id} className="reservation-card">
        <div className="reservation-card-main"><div className="reservation-room-icon"><BedDouble size={20} /></div><div className="reservation-summary"><div className="reservation-title"><strong>Chambre {item.roomId}</strong><StatusBadge status={item.status} /></div><div className="reservation-meta"><span><CalendarDays size={14} /> {formatDate(item.checkIn)} <i>→</i> {formatDate(item.checkOut)}</span><span><Users size={14} /> Client {item.clientId.slice(0, 8)}…</span></div></div><div className="reservation-price"><strong>{formatMoney(item.totalPrice)}</strong><small>Montant total</small></div></div>
        {editing === item.id && item.status === "CREEE" && <form className="edit-reservation" onSubmit={(event) => {
          event.preventDefault();
          const form = new FormData(event.currentTarget);
          const input = { clientId: item.clientId, roomId: String(form.get("roomId") ?? "").trim(), checkIn: String(form.get("checkIn") ?? ""), checkOut: String(form.get("checkOut") ?? "") };
          if (input.checkOut <= input.checkIn) { notify({ message: "La date de départ doit être après la date d’arrivée.", tone: "error" }); return; }
          void mutate(notify, onChanged, "Réservation modifiée.", () => hotelApi.updateReservation(item.id, input));
          setEditing(null);
        }}><Field label="Chambre"><Input name="roomId" defaultValue={item.roomId} required /></Field><Field label="Arrivée"><Input name="checkIn" type="date" defaultValue={item.checkIn} required /></Field><Field label="Départ"><Input name="checkOut" type="date" defaultValue={item.checkOut} required /></Field><Button type="submit" className="primary-button compact-button"><Check size={15} /> Enregistrer</Button><button type="button" className="text-button" onClick={() => setEditing(null)}>Annuler</button></form>}
        <div className="reservation-actions">
          {item.status === "CREEE" && <button type="button" className="text-button" onClick={() => setEditing(editing === item.id ? null : item.id)}>Modifier</button>}
          {staff && item.status === "CREEE" && <Button className="primary-button compact-button" onClick={() => void mutate(notify, onChanged, "Réservation confirmée.", () => hotelApi.confirmReservation(item.id))}><Check size={15} /> Confirmer</Button>}
          {item.status !== "ANNULEE" && <button type="button" className="danger-link" onClick={() => {
            if (window.confirm("Confirmer l’annulation de cette réservation ?")) void mutate(notify, onChanged, "Réservation annulée.", () => hotelApi.cancelReservation(item.id));
          }}>Annuler le séjour</button>}
          <button type="button" className="text-button" onClick={() => void showInvoice(item.id)}><FileText size={15} /> Facture</button>
        </div>
        {invoice?.id === item.id && <div className="invoice-preview"><div><strong>Facture / état de la demande</strong><button type="button" onClick={() => setInvoice(null)} aria-label="Fermer"><X size={15} /></button></div><pre>{JSON.stringify(invoice.body, null, 2)}</pre></div>}
      </article>)}</div>
    </div>
  );
}

function ReservationTable({ reservations, staff, onConfirm }: { reservations: Reservation[]; staff?: boolean; onConfirm?: (id: string) => void }) {
  if (!reservations.length) return <p className="muted compact-empty">Aucune réservation récente pour le moment.</p>;
  return <div className="table-scroll"><table className="data-table"><thead><tr><th>Chambre</th><th>Client</th><th>Dates</th><th>Montant</th><th>Statut</th>{staff && <th>Action</th>}</tr></thead><tbody>{reservations.map((item) => <tr key={item.id}><td><strong>{item.roomId}</strong></td><td className="mono">{item.clientId.slice(0, 8)}…</td><td>{formatDate(item.checkIn)} – {formatDate(item.checkOut)}</td><td>{formatMoney(item.totalPrice)}</td><td><StatusBadge status={item.status} /></td>{staff && <td>{item.status === "CREEE" && onConfirm ? <button className="table-action" type="button" onClick={() => onConfirm(item.id)}>Confirmer <ChevronRight size={14} /></button> : <span className="small-muted">—</span>}</td>}</tr>)}</tbody></table></div>;
}

export function WaitlistPage({ user, notify, onChanged }: Props & { user: User }) {
  const staff = user.role !== "CLIENT";
  const [entries, setEntries] = useState<WaitlistEntry[]>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  async function load() {
    setLoading(true);
    setError("");
    try {
      if (staff) setEntries(await hotelApi.staffWaitlist());
      else if (user.clientId) setEntries(await hotelApi.clientWaitlist(user.clientId));
      else setEntries([]);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "Impossible de charger la liste.");
    } finally {
      setLoading(false);
    }
  }
  useEffect(() => { void load(); }, [staff, user.clientId]);

  async function join(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formElement = event.currentTarget;
    const form = new FormData(formElement);
    const clientId = user.clientId || String(form.get("clientId") ?? "").trim();
    const checkIn = String(form.get("checkIn") ?? "");
    const checkOut = String(form.get("checkOut") ?? "");
    if (checkOut <= checkIn) { notify({ message: "La date de départ doit être après la date d’arrivée.", tone: "error" }); return; }
    const type = String(form.get("type") ?? "");
    await mutate(notify, onChanged, "Votre demande a été ajoutée à la liste d’attente.", () => hotelApi.joinWaitlist({
      clientId,
      roomType: type || undefined,
      minCapacity: form.get("minCapacity") ? Number(form.get("minCapacity")) : undefined,
      checkIn,
      checkOut,
      contactEmail: String(form.get("contactEmail") ?? "").trim() || undefined,
      contactPhone: String(form.get("contactPhone") ?? "").trim() || undefined,
    }));
    formElement.reset();
  }

  if (loading) return <LoadingState label="Chargement de la liste d’attente…" />;
  if (error) return <ErrorState message={error} retry={() => void load()} />;
  return (
    <div className="content-stack">
      <section className="search-panel compact-panel"><div className="panel-heading"><div><span className="eyebrow">UNE CHAMBRE VOUS ATTEND</span><h2>Créer une demande</h2></div><span className="search-panel-icon"><Clock3 size={20} /></span></div>
        <form className="search-form waitlist-form" onSubmit={(event) => void join(event)}>
          <Field label="Arrivée"><Input name="checkIn" type="date" min={localDate()} defaultValue={localDate(1)} required /></Field>
          <Field label="Départ"><Input name="checkOut" type="date" min={localDate(1)} defaultValue={localDate(2)} required /></Field>
          <SelectField label="Type souhaité" name="type" options={roomTypeOptions} />
          <Field label="Capacité min."><Input name="minCapacity" type="number" min={1} max={12} placeholder="Indifférent" /></Field>
          {!user.clientId && <Field label="ID client"><Input name="clientId" required placeholder="UUID du client" /></Field>}
          <Field label="E-mail de contact"><Input name="contactEmail" type="email" placeholder="Par défaut : votre e-mail" /></Field>
          <Field label="Téléphone"><Input name="contactPhone" type="tel" placeholder="Facultatif" /></Field>
          <Button type="submit" className="primary-button search-button"><Plus size={17} /> Ajouter ma demande</Button>
        </form>
        <div className="search-assurance"><ShieldCheck size={15} /> Une offre vous est proposée dès qu’une chambre se libère.</div>
      </section>
      <div className="section-heading"><div><span className="eyebrow">{entries.length} DEMANDE{entries.length === 1 ? "" : "S"}</span><h2>{staff ? "Demandes actives" : "Vos demandes"}</h2></div><button type="button" className="text-button" onClick={() => void load()}><RefreshCw size={15} /> Actualiser</button></div>
      {entries.length === 0 ? <EmptyState title="Aucune demande en attente" message="Créez une demande ci-dessus. Nous vous informerons lorsqu’une chambre correspondant à vos critères se libérera." /> : <div className="waitlist-grid">{entries.map((entry) => <article key={entry.id} className="waitlist-card">
        <div className="waitlist-card-top"><div className="waitlist-priority">{entry.priorityRank ? <><span>#{entry.priorityRank}</span><small>rang priorité</small></> : <Clock3 size={19} />}</div><StatusBadge status={entry.status} /></div>
        <h3>{entry.roomType ? `Chambre ${entry.roomType.toLowerCase()}` : "Type de chambre indifférent"}</h3>
        <p>{formatDate(entry.checkIn)} <span>→</span> {formatDate(entry.checkOut)}</p>
        {entry.minCapacity && <div className="waitlist-detail"><Users size={14} /> Au moins {entry.minCapacity} personne{entry.minCapacity > 1 ? "s" : ""}</div>}
        {staff && <div className="waitlist-detail">Client <span className="mono">{entry.clientId.slice(0, 12)}…</span></div>}
        {entry.priorityRule && <div className="waitlist-note">{entry.priorityRule}</div>}
        {entry.currentOffer && <div className="offer-box"><div className="offer-heading"><Sparkles size={16} /><strong>Une chambre est disponible !</strong></div><div className="offer-copy">{entry.currentOffer.roomId ? `Chambre ${entry.currentOffer.roomId}` : entry.currentOffer.roomType ?? "Offre de séjour"}{entry.currentOffer.pricePerNight ? ` · ${formatMoney(entry.currentOffer.pricePerNight)} / nuit` : ""}</div>{entry.currentOffer.expiresAt && <small>Valable jusqu’au {formatDate(entry.currentOffer.expiresAt)}</small>}<div className="offer-actions"><Button className="primary-button compact-button" onClick={() => void mutate(notify, onChanged, "Offre acceptée : la réservation a été créée.", () => hotelApi.acceptOffer(entry.currentOffer!.id))}><Check size={15} /> Accepter</Button><button type="button" className="text-button" onClick={() => void mutate(notify, onChanged, "Offre refusée.", () => hotelApi.declineOffer(entry.currentOffer!.id))}><X size={15} /> Refuser</button></div></div>}
        {entry.status !== "ANNULEE" && <button type="button" className="danger-link waitlist-cancel" onClick={() => {
          if (window.confirm("Quitter cette liste d’attente ?")) void mutate(notify, onChanged, "Demande retirée de la liste d’attente.", () => hotelApi.cancelWaitlist(entry.id));
        }}>Retirer ma demande</button>}
      </article>)}</div>}
    </div>
  );
}

export function BillingPage({ notify }: Pick<Props, "notify">) {
  const [queue, setQueue] = useState<InvoiceQueue | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [invoice, setInvoice] = useState<{ id: string; body: unknown } | null>(null);
  async function load() {
    setLoading(true);
    setError("");
    try { setQueue(await hotelApi.pendingInvoices()); }
    catch (cause) { setError(cause instanceof Error ? cause.message : "Impossible de charger la facturation."); }
    finally { setLoading(false); }
  }
  useEffect(() => { void load(); }, []);
  async function getInvoice(id?: string) {
    if (!id) return;
    try { setInvoice({ id, body: await hotelApi.reservationInvoice(id) }); }
    catch (cause) { notifyError(notify, cause); }
  }
  if (loading) return <LoadingState label="Chargement de la facturation…" />;
  if (error) return <ErrorState message={error} retry={() => void load()} />;
  const breakerState = queue?.circuitBreakerState ?? "INCONNU";
  return (
    <div className="content-stack">
      <div className="metrics-grid billing-metrics"><MetricCard label="Demandes en attente" value={queue?.pendingCount ?? 0} icon={<FileText size={18} />} trend="Factures à traiter" tone="amber" /><MetricCard label="Circuit de facturation" value={breakerState} icon={<ShieldCheck size={18} />} trend="Service SOAP" tone={breakerState === "OPEN" ? "rose" : "green"} /><MetricCard label="Taux d’échec" value={Number.isFinite(queue?.failureRate) ? `${queue!.failureRate.toFixed(1)}%` : "—"} icon={<ArrowDownRight size={18} />} trend="Depuis le démarrage" tone="blue" /></div>
      <section className="surface-card"><div className="section-heading"><div><span className="eyebrow">FILE DE TRAITEMENT</span><h2>Demandes de facturation</h2></div><button type="button" className="text-button" onClick={() => void load()}><RefreshCw size={15} /> Actualiser</button></div>
        {queue?.pending.length ? <div className="table-scroll"><table className="data-table"><thead><tr><th>Réservation</th><th>Statut</th><th>Dernière mise à jour</th><th>Action</th></tr></thead><tbody>{queue.pending.map((item, index) => <tr key={String(item.reservationId ?? index)}><td className="mono">{String(item.reservationId ?? "—")}</td><td><StatusBadge status={String(item.status ?? "EN_ATTENTE")} /></td><td>{formatDate(typeof item.updatedAt === "string" ? item.updatedAt : undefined)}</td><td><button className="table-action" type="button" onClick={() => void getInvoice(item.reservationId)}>Consulter <ChevronRight size={14} /></button></td></tr>)}</tbody></table></div> : <EmptyState title="Aucune facture en attente" message="Les demandes de facturation apparaîtront dans cette file." />}
      </section>
      {invoice && <section className="surface-card invoice-result"><div className="section-heading"><div><span className="eyebrow">DÉTAIL DE LA FACTURE</span><h2>Réservation {invoice.id.slice(0, 8)}…</h2></div><button type="button" className="text-button" onClick={() => setInvoice(null)}><X size={15} /> Fermer</button></div><pre>{JSON.stringify(invoice.body, null, 2)}</pre></section>}
      <div className={`breaker-callout ${breakerState === "OPEN" ? "warning" : ""}`}><ShieldCheck size={18} /><div><strong>{breakerState === "OPEN" ? "Le circuit de facturation est ouvert" : "Surveillance du circuit de facturation"}</strong><span>Le circuit breaker protège les réservations lorsque le service billing est indisponible. État actuel : {breakerState}.</span></div></div>
    </div>
  );
}

export function ClientsPage({ notify }: Pick<Props, "notify">) {
  const [created, setCreated] = useState<Client | null>(null);
  const [loading, setLoading] = useState(false);
  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formElement = event.currentTarget;
    const form = new FormData(formElement);
    setLoading(true);
    try {
      const client = await hotelApi.createClient({
        firstName: String(form.get("firstName") ?? "").trim(),
        lastName: String(form.get("lastName") ?? "").trim(),
        email: String(form.get("email") ?? "").trim(),
        phone: String(form.get("phone") ?? "").trim() || undefined,
      });
      setCreated(client);
      formElement.reset();
      notify({ message: "Client ajouté. Son identifiant est prêt pour une réservation.", tone: "success" });
    } catch (cause) {
      notifyError(notify, cause);
    } finally {
      setLoading(false);
    }
  }
  return <div className="split-layout"><section className="surface-card form-card"><div className="section-heading"><div><span className="eyebrow">ACCUEIL & RÉSERVATION</span><h2>Informations du client</h2></div><Users size={19} className="accent-icon" /></div><form className="form-stack" onSubmit={(event) => void submit(event)}><div className="form-two-col"><Field label="Prénom"><Input name="firstName" required maxLength={80} /></Field><Field label="Nom"><Input name="lastName" required maxLength={80} /></Field></div><Field label="Adresse e-mail"><Input name="email" type="email" required /></Field><Field label="Téléphone"><Input name="phone" type="tel" /></Field><Button type="submit" className="primary-button" disabled={loading}>{loading ? <Spinner size="sm" /> : <Plus size={16} />} Créer le client</Button></form></section><aside className="info-card"><span className="info-icon"><CircleHelp size={20} /></span><h3>À savoir</h3><p>Un client est créé dans le système de réservation. Son identifiant peut ensuite être utilisé pour créer une réservation ou un compte client.</p>{created && <div className="created-client"><span>CLIENT CRÉÉ</span><strong>{created.firstName} {created.lastName}</strong><code>{created.id}</code><button type="button" className="text-button" onClick={() => { void navigator.clipboard.writeText(created.id); notify({ message: "Identifiant copié.", tone: "success" }); }}>Copier l’identifiant</button></div>}</aside></div>;
}

export function TeamPage({ notify }: Pick<Props, "notify">) {
  const [users, setUsers] = useState<User[]>([]);
  const [newRole, setNewRole] = useState<Role>("CLIENT");
  const [loading, setLoading] = useState(true);
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState("");
  async function load() {
    setLoading(true);
    setError("");
    try { setUsers(await hotelApi.users()); }
    catch (cause) { setError(cause instanceof Error ? cause.message : "Impossible de charger les comptes."); }
    finally { setLoading(false); }
  }
  useEffect(() => { void load(); }, []);

  async function create(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formElement = event.currentTarget;
    const form = new FormData(formElement);
    const role = String(form.get("role")) as Role;
    const clientId = String(form.get("clientId") ?? "").trim();
    setCreating(true);
    try {
      await hotelApi.createUser({
        username: String(form.get("username") ?? "").trim(),
        password: String(form.get("password") ?? ""),
        role,
        clientId: role === "CLIENT" ? clientId : undefined,
      });
      formElement.reset();
      notify({ message: "Le compte a été créé.", tone: "success" });
      await load();
    } catch (cause) {
      notifyError(notify, cause);
    } finally {
      setCreating(false);
    }
  }
  async function toggle(account: User) {
    try {
      await hotelApi.setUserEnabled(account.id, !account.enabled);
      notify({ message: account.enabled ? "Compte désactivé." : "Compte activé.", tone: "success" });
      await load();
    } catch (cause) { notifyError(notify, cause); }
  }

  return <div className="content-stack">
    <section className="surface-card form-card"><div className="section-heading"><div><span className="eyebrow">NOUVEL ACCÈS</span><h2>Créer un compte utilisateur</h2></div><span className="search-panel-icon"><Users size={19} /></span></div><form className="search-form user-form" onSubmit={(event) => void create(event)}><Field label="Nom d’utilisateur"><Input name="username" required maxLength={150} /></Field><Field label="Mot de passe"><Input name="password" type="password" required minLength={8} maxLength={72} /></Field><Field label="Rôle"><select name="role" value={newRole} onChange={(event) => setNewRole(event.target.value as Role)}><option value="CLIENT">Client</option><option value="RECEPTIONNISTE">Réceptionniste</option><option value="ADMIN">Administrateur</option></select></Field><Field label="ID client (rôle client)" hint={newRole === "CLIENT" ? "Obligatoire pour un compte client" : "Non requis pour ce rôle"}><Input name="clientId" required={newRole === "CLIENT"} /></Field><Button type="submit" className="primary-button search-button" disabled={creating}>{creating ? <Spinner size="sm" /> : <Plus size={16} />} Créer le compte</Button></form></section>
    <section className="surface-card"><div className="section-heading"><div><span className="eyebrow">GESTION DES COMPTES</span><h2>Utilisateurs</h2></div><button type="button" className="text-button" onClick={() => void load()}><RefreshCw size={15} /> Actualiser</button></div>
      {loading ? <LoadingState label="Chargement des utilisateurs…" /> : error ? <ErrorState message={error} retry={() => void load()} /> : users.length === 0 ? <p className="muted compact-empty">Aucun utilisateur enregistré.</p> : <div className="table-scroll"><table className="data-table"><thead><tr><th>Utilisateur</th><th>Rôle</th><th>Client associé</th><th>État</th><th>Action</th></tr></thead><tbody>{users.map((account) => <tr key={account.id}><td><strong>{account.username}</strong><small className="table-subtext">{account.id.slice(0, 8)}…</small></td><td><span className="role-pill">{account.role}</span></td><td className="mono">{account.clientId?.slice(0, 12) ?? "—"}</td><td><span className={`account-state ${account.enabled ? "enabled" : "disabled"}`}>{account.enabled ? "Actif" : "Désactivé"}</span></td><td><button className={account.enabled ? "danger-link" : "table-action"} type="button" onClick={() => void toggle(account)}>{account.enabled ? "Désactiver" : "Activer"}</button></td></tr>)}</tbody></table></div>}
    </section>
  </div>;
}

export function ProfilePage({ user, notify }: Pick<Props, "notify"> & { user: User }) {
  const [loading, setLoading] = useState(false);
  const [savingClient, setSavingClient] = useState(false);
  const [saved, setSaved] = useState(false);
  const [client, setClient] = useState<Client | null>(null);

  useEffect(() => {
    if (!user.clientId) return;
    hotelApi.getClient(user.clientId)
      .then(setClient)
      .catch((cause) => notifyError(notify, cause));
  }, [user.clientId, notify]);

  async function updateClient(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!user.clientId) return;
    const formElement = event.currentTarget;
    const form = new FormData(formElement);
    setSavingClient(true);
    try {
      const updated = await hotelApi.updateClient(user.clientId, {
        firstName: String(form.get("firstName") ?? "").trim(),
        lastName: String(form.get("lastName") ?? "").trim(),
        email: String(form.get("email") ?? "").trim(),
        phone: String(form.get("phone") ?? "").trim() || undefined,
      });
      setClient(updated);
      notify({ message: "Vos coordonnées ont été mises à jour.", tone: "success" });
    } catch (cause) {
      notifyError(notify, cause);
    } finally {
      setSavingClient(false);
    }
  }

  async function changePassword(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formElement = event.currentTarget;
    setSaved(false);
    const form = new FormData(formElement);
    const currentPassword = String(form.get("currentPassword") ?? "");
    const newPassword = String(form.get("newPassword") ?? "");
    if (newPassword !== String(form.get("confirmPassword") ?? "")) {
      notify({ message: "La confirmation ne correspond pas au nouveau mot de passe.", tone: "error" });
      return;
    }
    setLoading(true);
    try {
      await hotelApi.changePassword(currentPassword, newPassword);
      formElement.reset();
      setSaved(true);
      notify({ message: "Mot de passe modifié avec succès.", tone: "success" });
    } catch (cause) { notifyError(notify, cause); }
    finally { setLoading(false); }
  }
  return (
    <div className="split-layout">
      <div className="content-stack">
        <section className="surface-card profile-card">
          <div className="profile-large-avatar">{user.username.slice(0, 1).toUpperCase()}</div>
          <div><span className="eyebrow">PROFIL UTILISATEUR</span><h2>{user.username}</h2><Badge className="role-badge">{user.role}</Badge></div>
          <div className="profile-details">
            <div><span>Nom d’utilisateur</span><strong>{user.username}</strong></div>
            <div><span>Rôle</span><strong>{user.role}</strong></div>
            <div><span>Statut du compte</span><strong className="account-state enabled">Actif</strong></div>
            {user.clientId && <div><span>Compte client associé</span><code>{user.clientId}</code></div>}
          </div>
        </section>
        {user.clientId && (
          <section className="surface-card form-card">
            <div className="section-heading"><div><span className="eyebrow">VOS COORDONNÉES</span><h2>Informations personnelles</h2></div><Users size={19} className="accent-icon" /></div>
            {client ? (
              <form className="form-stack" onSubmit={(event) => void updateClient(event)}>
                <div className="form-two-col">
                  <Field label="Prénom"><Input name="firstName" defaultValue={client.firstName} required maxLength={80} /></Field>
                  <Field label="Nom"><Input name="lastName" defaultValue={client.lastName} required maxLength={80} /></Field>
                </div>
                <Field label="Adresse e-mail"><Input name="email" type="email" defaultValue={client.email} required /></Field>
                <Field label="Téléphone"><Input name="phone" type="tel" defaultValue={client.phone ?? ""} /></Field>
                <Button type="submit" className="primary-button" disabled={savingClient}>{savingClient ? <Spinner size="sm" /> : <Check size={16} />} Enregistrer mes coordonnées</Button>
                {client.loyaltyTier && <span className="small-muted">Fidélité : {client.loyaltyTier} · {client.confirmedStays ?? 0} séjours confirmés</span>}
              </form>
            ) : <LoadingState label="Chargement des coordonnées…" />}
          </section>
        )}
        <section className="surface-card form-card">
          <div className="section-heading"><div><span className="eyebrow">SÉCURITÉ</span><h2>Modifier le mot de passe</h2></div><ShieldCheck size={19} className="accent-icon" /></div>
          <form className="form-stack" onSubmit={(event) => void changePassword(event)}>
            <Field label="Mot de passe actuel"><Input name="currentPassword" type="password" autoComplete="current-password" required /></Field>
            <Field label="Nouveau mot de passe" hint="8 à 72 caractères"><Input name="newPassword" type="password" autoComplete="new-password" minLength={8} maxLength={72} required /></Field>
            <Field label="Confirmer le nouveau mot de passe"><Input name="confirmPassword" type="password" autoComplete="new-password" minLength={8} maxLength={72} required /></Field>
            <Button type="submit" className="primary-button" disabled={loading}>{loading ? <Spinner size="sm" /> : <ShieldCheck size={16} />} Enregistrer le mot de passe</Button>
            {saved && <span className="success-note"><Check size={15} /> Votre mot de passe a été mis à jour.</span>}
          </form>
        </section>
      </div>
      <aside className="info-card">
        <span className="info-icon"><ShieldCheck size={20} /></span><h3>Votre sécurité compte</h3>
        <p>Choisissez un mot de passe unique, suffisamment long et difficile à deviner. Votre session est automatiquement protégée par un jeton sécurisé.</p>
        <div className="security-points"><span><Check size={14} /> Au moins 8 caractères</span><span><Check size={14} /> Ne le partagez avec personne</span><span><Check size={14} /> Changez-le régulièrement</span></div>
      </aside>
    </div>
  );
}

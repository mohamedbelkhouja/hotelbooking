import { useEffect, useState, type FormEvent } from "react";
import { Badge, Button, Spinner } from "@chakra-ui/react";
import {
  BedDouble,
  CalendarCheck,
  CalendarRange,
  ChartNoAxesCombined,
  ClipboardList,
  CreditCard,
  LogOut,
  Menu,
  MoonStar,
  Users,
  UserRound,
  X,
} from "lucide-react";
import { api, clearSession, getStoredUser, hotelApi, saveSession } from "./api";
import type { Notice, Page, Role, TokenResponse, User } from "./types";
import { formatDate, formatMoney, StatusBadge } from "./ui";
import {
  BillingPage,
  BookingPage,
  ClientsPage,
  OverviewPage,
  ProfilePage,
  ReservationsPage,
  TeamPage,
  WaitlistPage,
} from "./pages";

const pageLabels: Record<Page, string> = {
  overview: "Vue d’ensemble",
  booking: "Réserver une chambre",
  reservations: "Réservations",
  waitlist: "Liste d’attente",
  billing: "Facturation",
  clients: "Nouveau client",
  team: "Équipe & accès",
  profile: "Mon compte",
};

const roleLabels: Record<Role, string> = {
  CLIENT: "Client",
  RECEPTIONNISTE: "Réception",
  ADMIN: "Administrateur",
};

function isStaff(role: Role): boolean {
  return role === "ADMIN" || role === "RECEPTIONNISTE";
}

function AuthScreen({ onAuthenticated }: { onAuthenticated: (result: TokenResponse) => void }) {
  const [mode, setMode] = useState<"login" | "register">("login");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");
  const [username, setUsername] = useState("");

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setError("");
    setLoading(true);
    const form = new FormData(event.currentTarget);
    try {
      const result =
        mode === "login"
          ? await hotelApi.login(
              String(form.get("username") ?? "").trim(),
              String(form.get("password") ?? ""),
            )
          : await hotelApi.register({
              firstName: String(form.get("firstName") ?? "").trim(),
              lastName: String(form.get("lastName") ?? "").trim(),
              email: String(form.get("email") ?? "").trim(),
              phone: String(form.get("phone") ?? "").trim(),
              password: String(form.get("password") ?? ""),
            });
      onAuthenticated(result);
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : "Connexion impossible.");
    } finally {
      setLoading(false);
    }
  }

  return (
    <div className="auth-page">
      <div className="auth-visual">
        <header className="auth-brand"><span className="brand-mark"><BedDouble size={22} /></span> Maison Hôtelière</header>
        <div className="auth-copy">
          <span className="eyebrow">L’hospitalité, autrement</span>
          <h1>Un séjour pensé<br />juste pour vous.</h1>
          <p>Réservez votre prochaine escapade, retrouvez vos séjours et gérez votre espace en toute simplicité.</p>
        </div>
        <div className="auth-image-note"><MoonStar size={16} /> Le confort commence ici</div>
        <div className="auth-image" aria-hidden="true">
          <span className="auth-window-light" />
          <span className="auth-bed"><i /></span>
          <span className="auth-lamp" />
        </div>
      </div>
      <div className="auth-panel">
        <header className="auth-mobile-brand"><span className="brand-mark"><BedDouble size={20} /></span> Maison Hôtelière</header>
        <div className="auth-form-wrap">
          <span className="eyebrow">Votre espace personnel</span>
          <h2>{mode === "login" ? "Ravi de vous revoir" : "Créer votre compte"}</h2>
          <p className="muted">{mode === "login" ? "Connectez-vous pour retrouver votre espace." : "Inscrivez-vous et préparez votre prochain séjour."}</p>
          <div className="auth-tabs" role="tablist" aria-label="Accès au compte">
            <button type="button" className={mode === "login" ? "active" : ""} onClick={() => { setMode("login"); setError(""); }}>Connexion</button>
            <button type="button" className={mode === "register" ? "active" : ""} onClick={() => { setMode("register"); setError(""); }}>Inscription</button>
          </div>
          <form onSubmit={submit} className="form-stack">
            {mode === "register" && (
              <>
                <label>Prénom<input name="firstName" autoComplete="given-name" required maxLength={80} /></label>
                <label>Nom<input name="lastName" autoComplete="family-name" required maxLength={80} /></label>
                <label>Adresse e-mail<input name="email" type="email" autoComplete="email" required /></label>
                <label>Téléphone <span className="optional">(facultatif)</span><input name="phone" type="tel" autoComplete="tel" /></label>
              </>
            )}
            {mode === "login" && <label>Identifiant ou e-mail<input name="username" value={username} onChange={(event) => setUsername(event.target.value)} autoComplete="username" required autoFocus /></label>}
            <label>Mot de passe<input name="password" type="password" autoComplete={mode === "login" ? "current-password" : "new-password"} required minLength={mode === "register" ? 8 : undefined} /></label>
            {error && <div className="form-error" role="alert">{error}</div>}
            <Button type="submit" className="primary-button auth-submit" disabled={loading}>
              {loading ? <><Spinner size="sm" /> Patientez…</> : mode === "login" ? "Se connecter" : "Créer mon compte"}
            </Button>
          </form>
          <p className="auth-footnote">En continuant, vous acceptez nos conditions d’utilisation et notre politique de confidentialité.</p>
        </div>
        <footer className="auth-copyright">
          <span>© {new Date().getFullYear()} Maison Hôtelière · Séjours mémorables</span>
          <a href="mailto:support@maison-hoteliere.tn">Contacter l’équipe</a>
        </footer>
      </div>
    </div>
  );
}

export default function App() {
  const [user, setUser] = useState<User | null>(() => getStoredUser());
  const [booting, setBooting] = useState(() => Boolean(sessionStorage.getItem("hotelbooking.accessToken")));
  const [page, setPage] = useState<Page>("overview");
  const [notice, setNotice] = useState<Notice | null>(null);
  const [reload, setReload] = useState(0);
  const [mobileNav, setMobileNav] = useState(false);

  useEffect(() => {
    let active = true;
    if (!sessionStorage.getItem("hotelbooking.accessToken")) {
      setBooting(false);
      return () => { active = false; };
    }
    api<User>("/api/v1/auth/me")
      .then((current) => { if (active) setUser(current); })
      .catch(() => {
        if (active) {
          clearSession();
          setUser(null);
        }
      })
      .finally(() => { if (active) setBooting(false); });
    return () => { active = false; };
  }, []);

  useEffect(() => {
    if (!notice) return;
    const timer = window.setTimeout(() => setNotice(null), 4500);
    return () => window.clearTimeout(timer);
  }, [notice]);

  function authenticated(result: TokenResponse) {
    saveSession(result);
    setUser(result.user);
    setPage("overview");
  }

  function logout() {
    clearSession();
    setUser(null);
    setPage("overview");
    setNotice({ message: "Vous êtes déconnecté(e).", tone: "success" });
  }

  const staff = user ? isStaff(user.role) : false;
  const items = [
    { page: "overview" as const, label: staff ? "Vue d’ensemble" : "Mon espace", icon: ChartNoAxesCombined },
    { page: "booking" as const, label: "Réserver", icon: CalendarRange },
    { page: "reservations" as const, label: staff ? "Réservations" : "Mes réservations", icon: CalendarCheck },
    { page: "waitlist" as const, label: "Liste d’attente", icon: ClipboardList },
    ...(staff ? [{ page: "billing" as const, label: "Facturation", icon: CreditCard }] : []),
    ...(staff ? [{ page: "clients" as const, label: "Nouveau client", icon: UserRound }] : []),
    ...(user?.role === "ADMIN" ? [{ page: "team" as const, label: "Équipe & accès", icon: Users }] : []),
    { page: "profile" as const, label: "Mon compte", icon: UserRound },
  ];

  if (booting) {
    return <div className="loading-screen"><Spinner size="lg" /><span>Préparation de votre espace…</span></div>;
  }
  if (!user) return <AuthScreen onAuthenticated={authenticated} />;

  const titles: Record<Page, [string, string]> = {
    overview: [staff ? "Votre hôtel, en un regard" : `Bonjour ${user.username}`, staff ? "Suivez l’activité et les indicateurs de votre établissement." : "Prêt(e) à organiser votre prochain séjour ?"],
    booking: ["Trouver votre chambre", "Choisissez vos dates et découvrez les disponibilités."],
    reservations: [staff ? "Toutes les réservations" : "Vos séjours", "Consultez et gérez les réservations enregistrées."],
    waitlist: ["Liste d’attente", "Suivez vos demandes et répondez aux propositions de séjour."],
    billing: ["Suivi de facturation", "État des demandes et disponibilité du service de facturation."],
    clients: ["Ajouter un client", "Enregistrez un client pour effectuer une réservation à l’accueil."],
    team: ["Gestion des accès", "Créez des comptes et contrôlez leur accès à la plateforme."],
    profile: ["Votre compte", "Gérez vos informations de connexion et votre sécurité."],
  };
  const [title, subtitle] = titles[page];

  return (
    <div className="app-shell">
      <aside className={`sidebar ${mobileNav ? "open" : ""}`}>
        <div className="sidebar-brand">
          <span className="brand-mark"><BedDouble size={21} /></span>
          <span>Maison <strong>Hôtelière</strong><small>ESPACE RÉSERVATION</small></span>
          <button type="button" className="mobile-close" aria-label="Fermer le menu" onClick={() => setMobileNav(false)}><X size={20} /></button>
        </div>
        <div className="sidebar-section-label">MENU PRINCIPAL</div>
        <nav className="side-nav" aria-label="Navigation principale">
          {items.map(({ page: target, label, icon: Icon }) => (
            <button key={target} type="button" className={`nav-item ${page === target ? "selected" : ""}`} onClick={() => { setPage(target); setMobileNav(false); }}>
              <Icon size={18} strokeWidth={1.8} /><span>{label}</span>
              {target === "overview" && staff && <span className="nav-live-dot" />}
            </button>
          ))}
        </nav>
        <div className="sidebar-bottom">
          <div className="help-card"><span className="help-icon"><MoonStar size={18} /></span><strong>Besoin d’aide ?</strong><span>Notre équipe est là pour vous accompagner.</span><a href="mailto:support@maison-hoteliere.tn">Contacter l’équipe <span>↗</span></a></div>
          <div className="sidebar-user">
            <div className="avatar">{user.username.slice(0, 1).toUpperCase()}</div>
            <div className="sidebar-user-info"><strong>{user.username}</strong><span>{roleLabels[user.role]}</span></div>
            <button type="button" className="logout-icon" title="Se déconnecter" aria-label="Se déconnecter" onClick={logout}><LogOut size={17} /></button>
          </div>
        </div>
      </aside>
      {mobileNav && <button className="nav-backdrop" aria-label="Fermer le menu" onClick={() => setMobileNav(false)} />}
      <main className="main-area">
        <header className="topbar">
          <div className="topbar-heading">
            <button type="button" className="mobile-menu" aria-label="Ouvrir le menu" onClick={() => setMobileNav(true)}><Menu size={21} /></button>
            <div><div className="breadcrumbs">Espace réservation <span>/</span> <strong>{pageLabels[page]}</strong></div><div className="topbar-title">{title}</div></div>
          </div>
          <div className="topbar-actions"><Badge className="role-badge">{roleLabels[user.role]}</Badge><button type="button" className="topbar-avatar" onClick={() => setPage("profile")} aria-label="Ouvrir mon compte">{user.username.slice(0, 1).toUpperCase()}</button></div>
        </header>
        <section className="page-content">
          <div className="page-intro"><div><h1>{title}</h1><p>{subtitle}</p></div><div className="today-label">{new Intl.DateTimeFormat("fr-FR", { weekday: "long", day: "numeric", month: "long" }).format(new Date())}</div></div>
          {notice && <div className={`toast ${notice.tone}`} role="status">{notice.tone === "success" ? "✓" : "!"} {notice.message}<button type="button" onClick={() => setNotice(null)} aria-label="Fermer">×</button></div>}
          <div key={`${page}-${reload}`} className="page-body">
            {page === "overview" && (staff
              ? <OverviewPage user={user} notify={setNotice} onChanged={() => setReload((value) => value + 1)} />
              : <ClientOverview user={user} goTo={setPage} />)}
            {page === "booking" && <BookingPage user={user} notify={setNotice} onChanged={() => setReload((value) => value + 1)} />}
            {page === "reservations" && <ReservationsPage user={user} notify={setNotice} onChanged={() => setReload((value) => value + 1)} />}
            {page === "waitlist" && <WaitlistPage user={user} notify={setNotice} onChanged={() => setReload((value) => value + 1)} />}
            {page === "billing" && <BillingPage notify={setNotice} />}
            {page === "clients" && <ClientsPage notify={setNotice} />}
            {page === "team" && <TeamPage notify={setNotice} />}
            {page === "profile" && <ProfilePage user={user} notify={setNotice} />}
          </div>
          <footer className="app-footer">
            <span>© {new Date().getFullYear()} Maison Hôtelière · Tous droits réservés</span>
            <a href="mailto:support@maison-hoteliere.tn">Besoin d’aide ?</a>
          </footer>
        </section>
      </main>
    </div>
  );
}

function ClientOverview({ user, goTo }: { user: User; goTo: (page: Page) => void }) {
  const [reservations, setReservations] = useState<Awaited<ReturnType<typeof hotelApi.clientReservations>>>([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  useEffect(() => {
    if (!user.clientId) { setLoading(false); return; }
    hotelApi.clientReservations(user.clientId)
      .then(setReservations)
      .catch((cause) => setError(cause instanceof Error ? cause.message : "Chargement impossible."))
      .finally(() => setLoading(false));
  }, [user.clientId]);

  return (
    <div className="client-home">
      <section className="welcome-banner"><div><span className="eyebrow">Maison Hôtelière · Votre séjour commence ici</span><h2>Faites de votre prochaine escapade<br className="desktop-break" /> un moment inoubliable.</h2><p>Découvrez nos chambres et réservez en quelques instants.</p><Button className="light-button" onClick={() => goTo("booking")}>Explorer les chambres <span>↗</span></Button></div><div className="welcome-orb"><BedDouble size={65} strokeWidth={1.1} /></div></section>
      <div className="section-heading"><div><span className="eyebrow">Votre activité</span><h2>Vos prochains séjours</h2></div><button className="text-button" type="button" onClick={() => goTo("reservations")}>Tout afficher <span>→</span></button></div>
      {loading ? <div className="inline-loading"><Spinner size="sm" /> Chargement de vos séjours…</div> : error ? <div className="inline-error">{error}</div> : reservations.filter((item) => item.status !== "ANNULEE").length === 0
        ? <div className="empty-card"><span className="empty-icon"><CalendarCheck size={23} /></span><strong>Aucun séjour prévu pour le moment</strong><span>Votre prochaine belle histoire commence par une réservation.</span><Button className="primary-button" onClick={() => goTo("booking")}>Réserver une chambre</Button></div>
        : <div className="reservation-grid">{reservations.filter((item) => item.status !== "ANNULEE").slice(0, 3).map((item) => <div key={item.id} className="stay-card"><div className="stay-card-top"><span className="stay-icon"><BedDouble size={20} /></span><StatusBadge status={item.status} /></div><div className="stay-room">Chambre {item.roomId}</div><div className="stay-dates">{formatDate(item.checkIn)} <span>→</span> {formatDate(item.checkOut)}</div><div className="stay-total">{formatMoney(item.totalPrice)}</div></div>)}</div>}
      <div className="quick-links"><button type="button" onClick={() => goTo("booking")}><span className="quick-icon"><CalendarRange size={19} /></span><span><strong>Nouvelle réservation</strong><small>Choisissez vos dates de séjour</small></span><span className="quick-arrow">↗</span></button><button type="button" onClick={() => goTo("waitlist")}><span className="quick-icon"><ClipboardList size={19} /></span><span><strong>Mes demandes d’attente</strong><small>Consultez vos propositions en cours</small></span><span className="quick-arrow">↗</span></button></div>
    </div>
  );
}


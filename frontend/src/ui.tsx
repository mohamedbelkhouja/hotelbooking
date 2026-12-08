import { clearSession, ApiError } from "./api";
import type { Notice } from "./types";

const statusNames: Record<string, string> = {
  CREEE: "À confirmer",
  CONFIRMEE: "Confirmée",
  ANNULEE: "Annulée",
  EN_ATTENTE: "En attente",
  PROPOSITION_ENVOYEE: "Offre reçue",
  ACTIVE: "Active",
};

export function StatusBadge({ status }: { status?: string | null }) {
  return (
    <span className={`status-badge status-${(status ?? "unknown").toLowerCase()}`}>
      {statusNames[status ?? ""] ?? status ?? "—"}
    </span>
  );
}

export function formatDate(value?: string): string {
  if (!value) return "—";
  const date = new Date(`${value.slice(0, 10)}T12:00:00`);
  return Number.isNaN(date.getTime())
    ? value
    : new Intl.DateTimeFormat("fr-FR", {
        day: "numeric",
        month: "short",
        year: "numeric",
      }).format(date);
}

export function formatMoney(value?: number | null): string {
  if (value === undefined || value === null || !Number.isFinite(value)) return "—";
  return new Intl.NumberFormat("fr-TN", {
    style: "currency",
    currency: "TND",
    maximumFractionDigits: 0,
  }).format(value);
}

export function notifyError(notify: (notice: Notice) => void, cause: unknown): void {
  if (cause instanceof ApiError && cause.status === 401) {
    clearSession();
    notify({ message: "Votre session a expiré. Reconnectez-vous.", tone: "error" });
    window.setTimeout(() => window.location.reload(), 800);
    return;
  }
  notify({
    message: cause instanceof Error ? cause.message : "Une erreur est survenue.",
    tone: "error",
  });
}

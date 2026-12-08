import type {
  Client,
  DashboardSnapshot,
  InvoiceQueue,
  Recommendation,
  Reservation,
  Room,
  TokenResponse,
  User,
  WaitlistEntry,
} from "./types";

const API_BASE = import.meta.env.VITE_API_BASE_URL ?? "";
const TOKEN_KEY = "hotelbooking.accessToken";
const USER_KEY = "hotelbooking.user";

export class ApiError extends Error {
  constructor(
    message: string,
    public readonly status: number,
  ) {
    super(message);
    this.name = "ApiError";
  }
}

export function getStoredUser(): User | null {
  const raw = sessionStorage.getItem(USER_KEY);
  if (!raw) return null;
  try {
    return JSON.parse(raw) as User;
  } catch {
    sessionStorage.removeItem(USER_KEY);
    return null;
  }
}

export function saveSession(response: TokenResponse): void {
  sessionStorage.setItem(TOKEN_KEY, response.accessToken);
  sessionStorage.setItem(USER_KEY, JSON.stringify(response.user));
}

export function clearSession(): void {
  sessionStorage.removeItem(TOKEN_KEY);
  sessionStorage.removeItem(USER_KEY);
}

export async function api<T>(
  path: string,
  options: RequestInit = {},
): Promise<T> {
  const headers = new Headers(options.headers);
  const token = sessionStorage.getItem(TOKEN_KEY);
  if (token) headers.set("Authorization", `Bearer ${token}`);
  if (options.body && !headers.has("Content-Type")) {
    headers.set("Content-Type", "application/json");
  }

  let response: Response;
  try {
    response = await fetch(`${API_BASE}${path}`, { ...options, headers });
  } catch (error) {
    if (error instanceof DOMException && error.name === "AbortError") throw error;
    throw new ApiError(
      "Le serveur est inaccessible. Vérifiez que les services sont démarrés.",
      0,
    );
  }

  const bodyText = await response.text();
  let body: unknown;
  if (bodyText) {
    try {
      body = JSON.parse(bodyText) as unknown;
    } catch {
      body = bodyText;
    }
  }

  if (!response.ok) {
    const data =
      typeof body === "object" && body !== null
        ? (body as Record<string, unknown>)
        : {};
    const message =
      (typeof data.message === "string" && data.message) ||
      (typeof data.detail === "string" && data.detail) ||
      (typeof data.error === "string" && data.error) ||
      (typeof body === "string" && body) ||
      `Erreur HTTP ${response.status}`;
    throw new ApiError(message, response.status);
  }
  return body as T;
}

export async function watchDashboard(
  signal: AbortSignal,
  onSnapshot: (snapshot: DashboardSnapshot) => void,
  onConnected: () => void,
): Promise<void> {
  const headers = new Headers({ Accept: "text/event-stream" });
  const token = sessionStorage.getItem(TOKEN_KEY);
  if (token) headers.set("Authorization", `Bearer ${token}`);

  const response = await fetch(`${API_BASE}/dashboard/stream`, { headers, signal });
  if (!response.ok) {
    throw new ApiError(`Flux du tableau de bord indisponible (HTTP ${response.status}).`, response.status);
  }
  if (!response.body) throw new Error("Le navigateur ne permet pas de lire le flux du tableau de bord.");
  onConnected();

  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = "";
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) return;
      buffer += decoder.decode(value, { stream: true });
      let boundary = buffer.search(/\r?\n\r?\n/);
      while (boundary >= 0) {
        const block = buffer.slice(0, boundary);
        const delimiter = buffer.slice(boundary).match(/^\r?\n\r?\n/)?.[0] ?? "\n\n";
        buffer = buffer.slice(boundary + delimiter.length);
        const data = block
          .split(/\r?\n/)
          .filter((line) => line.startsWith("data:"))
          .map((line) => line.slice(5).trimStart())
          .join("\n");
        if (data) onSnapshot(JSON.parse(data) as DashboardSnapshot);
        boundary = buffer.search(/\r?\n\r?\n/);
      }
    }
  } finally {
    reader.releaseLock();
  }
}

export const hotelApi = {
  login: (username: string, password: string) =>
    api<TokenResponse>("/api/v1/auth/login", {
      method: "POST",
      body: JSON.stringify({ username, password }),
    }),
  register: (input: {
    firstName: string;
    lastName: string;
    email: string;
    phone: string;
    password: string;
  }) =>
    api<TokenResponse>("/api/v1/auth/register", {
      method: "POST",
      body: JSON.stringify(input),
    }),
  me: () => api<User>("/api/v1/auth/me"),
  changePassword: (currentPassword: string, newPassword: string) =>
    api<void>("/api/v1/auth/me/password", {
      method: "PUT",
      body: JSON.stringify({ currentPassword, newPassword }),
    }),
  availableRooms: (query: URLSearchParams) =>
    api<Room[]>(`/api/v1/rooms/available?${query.toString()}`),
  recommendations: (query: URLSearchParams) =>
    api<{
      profileSummary?: string;
      recommendations?: Recommendation[];
    }>(`/api/v1/rooms/recommendations?${query.toString()}`),
  clientReservations: (clientId: string) =>
    api<Reservation[]>(`/api/v1/clients/${clientId}/reservations`),
  staffReservations: () =>
    api<Reservation[]>("/api/v1/reservations?limit=50"),
  createReservation: (input: {
    clientId: string;
    roomId: string;
    checkIn: string;
    checkOut: string;
  }) =>
    api<Reservation>("/api/v1/reservations", {
      method: "POST",
      body: JSON.stringify(input),
    }),
  updateReservation: (
    reservationId: string,
    input: {
      clientId: string;
      roomId: string;
      checkIn: string;
      checkOut: string;
    },
  ) =>
    api<Reservation>(`/api/v1/reservations/${reservationId}`, {
      method: "PUT",
      body: JSON.stringify(input),
    }),
  cancelReservation: (reservationId: string) =>
    api<Reservation>(`/api/v1/reservations/${reservationId}`, {
      method: "DELETE",
    }),
  confirmReservation: (reservationId: string) =>
    api<Reservation>(`/api/v1/reservations/${reservationId}/confirm`, {
      method: "POST",
    }),
  reservationInvoice: (reservationId: string) =>
    api<unknown>(`/api/v1/reservations/${reservationId}/invoice`),
  joinWaitlist: (input: {
    clientId: string;
    roomType?: string;
    minCapacity?: number;
    checkIn: string;
    checkOut: string;
    contactEmail?: string;
    contactPhone?: string;
  }) =>
    api<WaitlistEntry>("/api/v1/waitlist", {
      method: "POST",
      body: JSON.stringify(input),
    }),
  clientWaitlist: (clientId: string) =>
    api<WaitlistEntry[]>(`/api/v1/clients/${clientId}/waitlist`),
  staffWaitlist: () => api<WaitlistEntry[]>("/api/v1/waitlist"),
  cancelWaitlist: (entryId: string) =>
    api<WaitlistEntry>(`/api/v1/waitlist/${entryId}`, { method: "DELETE" }),
  acceptOffer: (offerId: string) =>
    api<Reservation>(`/api/v1/waitlist/offers/${offerId}/accept`, {
      method: "POST",
    }),
  declineOffer: (offerId: string) =>
    api<unknown>(`/api/v1/waitlist/offers/${offerId}/decline`, {
      method: "POST",
    }),
  pendingInvoices: () => api<InvoiceQueue>("/api/v1/invoices/pending"),
  createClient: (input: Omit<Client, "id">) =>
    api<Client>("/api/v1/clients", {
      method: "POST",
      body: JSON.stringify(input),
    }),
  getClient: (clientId: string) =>
    api<Client>(`/api/v1/clients/${clientId}`),
  updateClient: (clientId: string, input: Omit<Client, "id">) =>
    api<Client>(`/api/v1/clients/${clientId}`, {
      method: "PUT",
      body: JSON.stringify(input),
    }),
  createUser: (input: {
    username: string;
    password: string;
    role: User["role"];
    clientId?: string;
  }) =>
    api<User>("/api/v1/auth/users", {
      method: "POST",
      body: JSON.stringify(input),
    }),
  users: () => api<User[]>("/api/v1/auth/users"),
  setUserEnabled: (userId: string, enabled: boolean) =>
    api<User>(
      `/api/v1/auth/users/${userId}/enabled?value=${String(enabled)}`,
      { method: "PUT" },
    ),
  dashboard: () =>
    api<DashboardSnapshot>("/dashboard/api/snapshot"),
};

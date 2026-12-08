export type Role = "CLIENT" | "RECEPTIONNISTE" | "ADMIN";
export type RoomType = "SIMPLE" | "DOUBLE" | "SUITE";
export type ReservationStatus = "CREEE" | "CONFIRMEE" | "ANNULEE";

export interface User {
  id: string;
  username: string;
  role: Role;
  clientId: string | null;
  enabled: boolean;
  createdAt?: string;
  lastLoginAt?: string | null;
}

export interface TokenResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  user: User;
}

export interface Client {
  id: string;
  firstName: string;
  lastName: string;
  email: string;
  phone?: string | null;
  loyaltyTier?: string;
  confirmedStays?: number;
}

export interface Pricing {
  basePricePerNight?: number;
  adjustedPricePerNight?: number;
  adjustmentPercent?: number;
  reasons?: string[];
  [key: string]: unknown;
}

export interface Room {
  id: string;
  number: string;
  type: RoomType;
  capacity: number;
  pricePerNight: number;
  basePricePerNight: number;
  view?: string;
  floor?: number;
  amenities?: string[];
  pricing?: Pricing;
}

export interface Recommendation {
  rank: number;
  score: number;
  scoreLabel: string;
  summary: string;
  room: Room;
  details?: Array<{
    criterion?: string;
    weight?: number;
    points?: number;
    applicable?: boolean;
    explanation?: string;
  }>;
}

export interface Reservation {
  id: string;
  clientId: string;
  roomId: string;
  checkIn: string;
  checkOut: string;
  status: ReservationStatus;
  totalPrice: number;
  basePricePerNight?: number;
  pricePerNight?: number;
  invoiceStatus?: string | null;
  createdAt?: string;
}

export interface WaitlistOffer {
  id: string;
  roomId?: string;
  roomType?: string;
  checkIn?: string;
  checkOut?: string;
  pricePerNight?: number;
  expiresAt?: string;
  status?: string;
  acceptUrl?: string | null;
  declineUrl?: string | null;
}

export interface WaitlistEntry {
  id: string;
  clientId: string;
  roomType?: string | null;
  minCapacity?: number | null;
  checkIn: string;
  checkOut: string;
  status: string;
  priorityRank?: number | null;
  priorityRule?: string | null;
  contactEmail?: string;
  currentOffer?: WaitlistOffer | null;
}

export interface InvoiceQueue {
  circuitBreakerState: string;
  failureRate: number;
  pendingCount: number;
  pending: Array<{
    reservationId?: string;
    status?: string;
    updatedAt?: string;
    [key: string]: unknown;
  }>;
}

export interface DashboardSnapshot {
  generatedAt?: string;
  occupancy?: {
    totalRooms?: number;
    availableRooms?: number;
    occupiedRooms?: number;
    upcomingReservedRooms?: number;
    occupancyRate?: number;
    daily?: Array<{
      date: string;
      bookedRooms: number;
      availableRooms: number;
      occupancyRate: number;
    }>;
    byType?: Array<{
      type: string;
      totalRooms: number;
      occupiedRooms: number;
    }>;
  } | null;
  recentReservations?: Reservation[] | null;
  waitlist?: { waiting: number; offersPending: number } | null;
  invoices?: { pendingCount: number; circuitBreakerState: string } | null;
  events?: Array<{
    eventType?: string;
    summary?: string;
    occurredAt?: string;
  }>;
  errors?: string[];
}

export type Page =
  | "overview"
  | "booking"
  | "reservations"
  | "waitlist"
  | "billing"
  | "clients"
  | "team"
  | "profile";

export type Notice = { message: string; tone: "success" | "error" };

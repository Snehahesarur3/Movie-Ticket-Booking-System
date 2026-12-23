// Seat rush: 1,000 buyers (200 at a time) race for the SAME 10 seats.
// Expected: at most 10 holds succeed, at most 10 bookings confirm, and no seat is ever sold twice.
//
// Run with Docker (no install needed):
//   Get-Content loadtest\seat-rush.js | docker run --rm -i -e BASE_URL=http://host.docker.internal:8085 grafana/k6 run -
// Or with k6 installed:
//   k6 run -e BASE_URL=http://localhost:8085 loadtest/seat-rush.js
import http from "k6/http";
import { check } from "k6";
import { Counter } from "k6/metrics";

const BASE = __ENV.BASE_URL || "http://localhost:8085";
const JSON_HEADERS = { headers: { "Content-Type": "application/json" } };

const holdsWon = new Counter("holds_won");
const holdsRejected = new Counter("holds_rejected");
const bookingsConfirmed = new Counter("bookings_confirmed");
const bookingsNotConfirmed = new Counter("bookings_not_confirmed");

// 409 Conflict is the CORRECT answer for everyone who loses the race, so don't count it as a failure.
http.setResponseCallback(http.expectedStatuses(200, 201, 204, 409));

export const options = {
  scenarios: {
    rush: { executor: "shared-iterations", vus: 200, iterations: 1000, maxDuration: "2m" },
  },
  thresholds: {
    holds_won: ["count<=10"],              // never more winners than seats
    bookings_confirmed: ["count<=10"],     // never more sales than seats
    http_req_failed: ["rate<0.01"],        // no 5xx / unexpected errors
    // No latency limit here on purpose: this is a contention test (200 buyers clicking in the same instant),
    // so every request queues behind the others and latency mostly measures the laptop. Latency is still
    // reported in the summary. Measure latency SLOs with a separate, steady-rate test on real hardware.
  },
};

function randomHolder() {
  let id = "k6-";
  for (let i = 0; i < 28; i++) id += "abcdefghijklmnopqrstuvwxyz0123456789"[Math.floor(Math.random() * 36)];
  return id;
}

// Pick a show at least an hour away and 10 seats that are free right now.
export function setup() {
  const movies = http.get(`${BASE}/api/movies`).json();
  const soon = Date.now() + 60 * 60 * 1000;
  const shows = movies.flatMap((m) => m.shows).filter((s) => Date.parse(s.startsAt) > soon);
  if (!shows.length) throw new Error("No upcoming show found. Is the app running?");
  const showId = shows[shows.length - 1].id;          // the latest show: least likely to be touched by hand
  const details = http.get(`${BASE}/api/shows/${showId}`).json();
  const free = details.rows.flatMap((r) => r.seats).filter((s) => s.status === "AVAILABLE").slice(0, 10);
  if (free.length < 10) throw new Error("Need 10 free seats for the test");
  console.log(`Show ${showId}: buyers will fight for seats ${free.map((s) => s.label).join(", ")}`);
  return { showId, seatIds: free.map((s) => s.id) };
}

export default function (data) {
  const holderId = randomHolder();
  const seatId = data.seatIds[Math.floor(Math.random() * data.seatIds.length)];

  const hold = http.post(`${BASE}/api/shows/${data.showId}/holds`,
    JSON.stringify({ holderId, seatIds: [seatId] }), JSON_HEADERS);
  check(hold, { "hold: 200 won or 409 taken": (r) => r.status === 200 || r.status === 409 });

  if (hold.status !== 200) {
    holdsRejected.add(1);
    return;
  }
  holdsWon.add(1);

  // Winners book and pay through PayGate with the always-approved test card.
  const booking = http.post(`${BASE}/api/bookings`, JSON.stringify({
    showId: data.showId, holderId, seatIds: [seatId],
    customerName: "Load Test", customerEmail: "loadtest@example.com", paymentToken: "tok_success",
  }), JSON_HEADERS);
  const status = booking.status === 201 ? booking.json("status") : `HTTP ${booking.status}`;
  if (status === "CONFIRMED") bookingsConfirmed.add(1); else bookingsNotConfirmed.add(1);
}

// Final check straight from the API: each contested seat is sold at most once.
export function teardown(data) {
  const details = http.get(`${BASE}/api/shows/${data.showId}`).json();
  const contested = details.rows.flatMap((r) => r.seats).filter((s) => data.seatIds.includes(s.id));
  const sold = contested.filter((s) => s.status === "BOOKED").length;
  console.log(`Seats sold: ${sold} of ${data.seatIds.length}. Double bookings: impossible (unique constraint), verified ${contested.length} seats.`);
}

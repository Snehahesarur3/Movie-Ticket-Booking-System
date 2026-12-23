# Movie Ticket Booking System (BookMyShow-style)

A ticket booking platform that stays correct when many people try to buy the **same seats at the same moment**, and takes
payments through a separately built **payment gateway (PayGate)**.
Built with **Java 21, Spring Boot 4, PostgreSQL, Redis, WebSocket (STOMP)**, plus a live seat-map UI.

## The hard problems
1. **Two people click seat F7 in the same millisecond.** Exactly one gets it, the other is told instantly, and nobody can ever be sold a seat twice.
2. **The bank times out after taking the money.** The booking must not be lost or double-charged.
3. **A customer abandons checkout.** Their seats must go back on sale automatically.

## How they're solved
| Concern | Technique |
|---|---|
| Seat hold | One Redis key per seat, set by an **atomic Lua script** with a 5-minute expiry. Multi-seat requests are all-or-nothing. |
| Live seat map | **STOMP over WebSocket** (`/topic/shows/{id}`): everyone sees seats turn "being booked" or "sold" instantly |
| Hold expiry | Sorted set of expiries + a 1-second sweeper tells viewers that seats are free again |
| Booking | Only seats **you currently hold** can be booked (layer 1) |
| No double sale | PostgreSQL `unique (show_id, seat_id)` on `booked_seats` (layer 2), which holds even if Redis fails |
| Payment | **PayGate** REST API: booking reference used as the **Idempotency-Key**, then capture |
| Late bank answers | Booking stays `PENDING_PAYMENT`; PayGate's **HMAC-signed webhook** confirms it (de-duplicated by event id) |
| Abandoned payments | Pending bookings **expire after 10 minutes** and release their seats; a late authorization is never captured |
| Races | Checkout, webhooks and the expiry job all change a booking under a **row lock**, so their updates are idempotent |

```
select seat ─► Redis Lua (all free?) ─► SET PX 5m ─► WebSocket HELD
checkout    ─► still mine? ─► INSERT booking(PENDING_PAYMENT) + booked_seats (unique) ─► release Redis holds
            ─► PayGate POST /v1/payments (Idempotency-Key = booking ref)
                 AUTHORIZED ─► capture ─► CONFIRMED ─► WebSocket BOOKED
                 FAILED     ─► PAYMENT_FAILED, seats released ─► WebSocket RELEASED
                 PENDING    ─► wait for signed webhook  (payment.authorized ─► capture ─► CONFIRMED)
                                 no answer in 10 min ─► EXPIRED, seats released
```

## Run it
Prerequisites: Docker Desktop, Java 21, Maven, and the **Payment-Gateway (PayGate)** project running on port 8080.

```bash
# 1. PayGate (in the Payment-Gateway folder). Its V3 migration adds the "ShowTime Cinemas" merchant
docker compose up -d && mvn spring-boot:run

# 2. This project
docker compose up -d        # PostgreSQL :35432, Redis :6390
mvn spring-boot:run         # http://localhost:8085
```
Or run the app in Docker too: `docker compose --profile app up -d --build`.

### Test cards (checkout)
| Card | What happens |
|---|---|
| Visa •••• 4242 (`tok_success`) | Approved, so the booking is confirmed instantly |
| Mastercard •••• 5555 (`tok_success`) | Approved, so the booking is confirmed instantly |
| Declined card •••• 0002 (`tok_declined`) | The bank refuses it (insufficient funds), so the seats are released |
| UPI, bank responds late (`tok_timeout`) | The bank times out after taking the money. PayGate's reconciliation finds it about 45 s later and its webhook confirms the booking |

**See the concurrency live:** open the same show in a normal and a private window, then select a seat in one and watch the other.

## Load test (k6): 1,000 buyers, 10 seats
```powershell
Get-Content loadtest\seat-rush.js | docker run --rm -i -e BASE_URL=http://host.docker.internal:8085 grafana/k6 run -
```
200 virtual users make 1,000 attempts on the same 10 seats. Thresholds fail the run if more than 10 holds or 10 bookings
succeed, if any request errors, or if p95 latency is over 500 ms.

## Integration tests (Testcontainers)
```bash
mvn -Pintegration test      # needs Docker running
```
- 50 threads click the same seat at once, and exactly 1 wins
- The database rejects a second sale of the same seat
- An approved payment confirms the booking, and a declined one releases the seats

## API
| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/movies` | Movies with upcoming show times |
| GET | `/api/shows/{id}?holderId=` | Seat map with live status |
| POST | `/api/shows/{id}/holds` | Hold seats `{holderId, seatIds}` |
| POST | `/api/shows/{id}/holds/release` | Release held seats |
| POST | `/api/bookings` | Book and pay `{showId, holderId, seatIds, customerName, customerEmail, paymentToken}` |
| GET | `/api/bookings/{reference}` | Booking status / ticket |
| POST | `/api/payments/webhook` | PayGate webhook (HMAC-SHA256 signed) |
| WS | `/ws`, subscribe `/topic/shows/{id}` | Live seat events: `HELD`, `RELEASED`, `BOOKED` |

## Roadmap
- [x] Phase 1: Redis seat holds, live WebSocket seat map, booking with DB safety net
- [x] Phase 2: payments through PayGate (idempotent create + capture, signed webhooks, pending expiry)
- [x] Phase 3: k6 load test, Testcontainers integration tests, Dockerfile

## Future improvements
- **Horizontal scaling:** relay seat updates through Redis pub/sub, so viewers on different app instances see the same live seat map.
- **Cancellation and refunds:** cancel a confirmed booking, refund it through PayGate's refund API and release the seats.
- **E-tickets by email:** send the ticket and QR code once the booking is confirmed.

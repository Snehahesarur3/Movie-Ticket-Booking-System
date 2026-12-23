# Movie Ticket Booking System (BookMyShow-style)

A ticket booking backend that stays correct when many people try to buy the **same seats at the same moment**.
Built with **Java 21, Spring Boot 4, PostgreSQL, Redis and WebSocket (STOMP)**, with a live seat-map UI.

## The hard problem
Hundreds of people open the same show. Two of them click seat **F7** in the same millisecond. Exactly one must get it,
the other must be told immediately, and nobody may ever be charged for a seat that someone else also got.

## How it's solved
| Layer | Technique | What it guarantees |
|---|---|---|
| **Seat hold** | Redis key per seat, set by a **Lua script** (atomic) with an expiry (`PX`) | Only one buyer can hold a seat. Multi-seat requests are all-or-nothing. Abandoned holds free themselves. |
| **Hold countdown** | One session key per buyer per show | Adding seats doesn't extend the timer |
| **Live seat map** | **STOMP over WebSocket** on `/topic/shows/{id}` | Everyone viewing sees seats turn "being booked" or "sold" instantly, with no polling |
| **Expiry notices** | Sorted set of hold expiries + a 1-second sweeper | When a hold expires, viewers are told that the seat is free again |
| **Booking** | You can only book seats **you currently hold** | Stops anyone from skipping the hold step |
| **Safety net** | PostgreSQL `unique (show_id, seat_id)` on `booked_seats` | Even if Redis failed completely, a seat can never be sold twice |

```
click seat ──► POST /holds ──► Lua: all free? ─ yes ─► SET seat keys PX 5min ──► WebSocket: HELD
                                               └ no ──► 409 "someone else just picked that seat"
Book ──► every seat still mine? ──► INSERT booking + booked_seats (unique) ──► release holds ──► WebSocket: BOOKED
hold expires ──► sweeper ──► WebSocket: RELEASED
```

## Run it
```bash
docker compose up -d        # PostgreSQL :35432, Redis :6390
mvn spring-boot:run         # http://localhost:8085
```
Shows are created automatically for today and the next 2 days.

**See the concurrency live:** open the same show in two windows (or one normal and one private window).
Each window is a different customer. Select a seat in one and it turns grey in the other immediately.

## API
| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/api/movies` | Movies with upcoming show times |
| GET | `/api/shows/{id}?holderId=` | Seat map with live status |
| POST | `/api/shows/{id}/holds` | Hold seats `{holderId, seatIds}` |
| POST | `/api/shows/{id}/holds/release` | Release your held seats |
| POST | `/api/bookings` | Book the seats you hold |
| GET | `/api/bookings/{reference}` | Booking details |
| WS | `/ws` → subscribe `/topic/shows/{id}` | Live seat events: `HELD`, `RELEASED`, `BOOKED` |

## Roadmap
- [x] **Phase 1:** catalog, Redis seat holds (Lua), live seat map (WebSocket), booking with DB safety net
- [ ] **Phase 2:** pay through the **PayGate** payment gateway project (create payment, signed webhook confirms the booking, PENDING_PAYMENT expiry)
- [ ] **Phase 3:** k6 load test (1,000 buyers, 10 seats, prove zero double bookings), Testcontainers tests, Docker for the app

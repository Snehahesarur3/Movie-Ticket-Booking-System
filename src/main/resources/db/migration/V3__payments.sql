-- Phase 2: bookings are paid through the PayGate payment gateway.
-- A booking is PENDING_PAYMENT until PayGate confirms it, then CONFIRMED; or PAYMENT_FAILED / EXPIRED.
alter table bookings add column payment_id     uuid;
alter table bookings add column payment_status varchar(30);
alter table bookings add column failure_reason varchar(255);
alter table bookings add column updated_at     timestamptz not null default now();
create unique index idx_bookings_payment on bookings (payment_id) where payment_id is not null;
create index idx_bookings_pending on bookings (status, created_at);

-- Webhook de-duplication: PayGate delivers at-least-once, so the same event can arrive twice.
create table processed_payment_events (
    event_id    varchar(64) primary key,
    event_type  varchar(50) not null,
    received_at timestamptz not null default now()
);

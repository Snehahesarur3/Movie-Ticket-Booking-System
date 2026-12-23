create table movies (
    id           bigserial primary key,
    title        varchar(150) not null,
    genre        varchar(60)  not null,
    language     varchar(40)  not null,
    duration_min integer      not null check (duration_min > 0),
    certificate  varchar(6)   not null,
    description  varchar(600),
    accent_color varchar(7)   not null       -- used for the poster tile in the UI
);

create table screens (
    id           bigserial primary key,
    theatre_name varchar(120) not null,
    screen_name  varchar(40)  not null,
    city         varchar(60)  not null,
    unique (theatre_name, screen_name)
);

create table seats (
    id          bigserial primary key,
    screen_id   bigint      not null references screens (id),
    row_label   varchar(2)  not null,
    seat_number integer     not null,
    seat_type   varchar(10) not null check (seat_type in ('REGULAR', 'PREMIUM')),
    unique (screen_id, row_label, seat_number)
);

create table shows (
    id            bigserial primary key,
    movie_id      bigint        not null references movies (id),
    screen_id     bigint        not null references screens (id),
    starts_at     timestamptz   not null,
    regular_price numeric(8, 2) not null check (regular_price > 0),
    premium_price numeric(8, 2) not null check (premium_price > 0),
    unique (screen_id, starts_at)                 -- one show per screen per time slot
);
create index idx_shows_starts_at on shows (starts_at);

create table bookings (
    id             bigserial primary key,
    reference      varchar(12)   not null unique,
    show_id        bigint        not null references shows (id),
    customer_name  varchar(120)  not null,
    customer_email varchar(254)  not null,
    status         varchar(20)   not null,
    seat_count     integer       not null check (seat_count > 0),
    total_amount   numeric(10, 2) not null check (total_amount > 0),
    created_at     timestamptz   not null default now()
);
create index idx_bookings_email on bookings (customer_email);

-- THE SAFETY NET: a seat can be sold only once per show, enforced by the database itself.
-- Even if Redis lost every hold, two bookings for the same seat could never both commit.
create table booked_seats (
    id         bigserial primary key,
    booking_id bigint not null references bookings (id),
    show_id    bigint not null references shows (id),
    seat_id    bigint not null references seats (id),
    unique (show_id, seat_id)
);
create index idx_booked_seats_show on booked_seats (show_id);

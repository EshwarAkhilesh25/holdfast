-- Events are written in the transaction that caused them and sent afterwards (an outbox).
create table outbox (
  id bigint generated always as identity primary key,
  type text not null,
  key text not null,
  data jsonb not null,
  created_at timestamptz not null default now(),
  sent_at timestamptz
);

create index outbox_unsent_idx on outbox (id) where sent_at is null;
create index outbox_sent_idx on outbox (sent_at) where sent_at is not null;

-- Events can arrive more than once. Each handler records what it has already done.
create table handled_events (
  handler text not null,
  event_id bigint not null,
  handled_at timestamptz not null default now(),
  primary key (handler, event_id)
);

create index handled_events_age_idx on handled_events (handled_at);

create table failed_events (
  handler text not null,
  event_id bigint not null,
  event text not null,
  error text not null,
  failed_at timestamptz not null default now(),
  primary key (handler, event_id)
);

-- Read models for the control room, kept up to date by the events.
create table sales_by_minute (
  minute timestamptz primary key,
  orders integer not null,
  revenue_minor bigint not null
);

create table sales_by_product (
  product_id uuid primary key references products (id),
  units bigint not null,
  revenue_minor bigint not null
);

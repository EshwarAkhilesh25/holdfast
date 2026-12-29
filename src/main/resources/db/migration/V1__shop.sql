create table accounts (
  id uuid primary key,
  email text not null unique check (email = lower(email)),
  name text not null,
  password_hash text not null,
  is_admin boolean not null default false,
  created_at timestamptz not null default now()
);

-- Counted for any email, known or not, so the limit does not reveal who has an account.
create table sign_in_attempts (
  email_hash text primary key,
  attempts integer not null,
  since timestamptz not null
);

create table cities (
  name text primary key,
  lat double precision not null,
  lon double precision not null
);

create table warehouses (
  code text primary key,
  city text not null references cities (name)
);

create table products (
  id uuid primary key,
  sku text not null unique,
  name text not null,
  description text not null,
  category text not null,
  -- Money is a whole number of paise, never a floating-point value.
  price_minor bigint not null check (price_minor > 0),
  created_at timestamptz not null default now()
);

create table stock (
  product_id uuid not null references products (id),
  warehouse text not null references warehouses (code),
  on_hand integer not null default 0,
  held integer not null default 0,
  primary key (product_id, warehouse),
  -- The last line of defence against overselling, whatever the application does.
  constraint stock_never_oversold check (held >= 0 and on_hand >= held)
);

create table orders (
  id uuid primary key,
  account_id uuid not null references accounts (id),
  city text not null references cities (name),
  status text not null check (status in
    ('HELD', 'PAYING', 'PAID', 'SHIPPED', 'CANCELLED', 'EXPIRED', 'REFUNDING', 'REFUNDED')),
  total_minor bigint not null check (total_minor > 0),
  held_until timestamptz not null,
  payment_attempt integer not null default 0,
  payment_method text,
  payment_reference text unique,
  -- When the current call to the payment provider began; used to finish interrupted ones.
  provider_called_at timestamptz,
  created_at timestamptz not null default now(),
  constraint paid_orders_have_a_reference check
    (status not in ('PAID', 'SHIPPED', 'REFUNDING', 'REFUNDED') or payment_reference is not null)
);

create index orders_account_idx on orders (account_id, created_at desc);
create index orders_status_idx on orders (status, created_at desc);
create index orders_recent_idx on orders (created_at desc);
create index orders_expiry_idx on orders (held_until) where status = 'HELD';
create index orders_provider_idx on orders (provider_called_at)
  where status in ('PAYING', 'REFUNDING');

create table order_lines (
  order_id uuid not null references orders (id),
  product_id uuid not null references products (id),
  -- Copied from the product, so later changes do not rewrite old orders.
  product_name text not null,
  unit_price_minor bigint not null,
  quantity integer not null check (quantity > 0),
  primary key (order_id, product_id)
);

create index order_lines_product_idx on order_lines (product_id);

-- One parcel per warehouse that contributes to an order.
create table parcels (
  order_id uuid not null references orders (id),
  warehouse text not null references warehouses (code),
  delivery_days integer not null,
  shipped_at timestamptz,
  primary key (order_id, warehouse)
);

create table parcel_items (
  order_id uuid not null,
  warehouse text not null,
  product_id uuid not null references products (id),
  quantity integer not null check (quantity > 0),
  primary key (order_id, warehouse, product_id),
  foreign key (order_id, warehouse) references parcels
);

create index parcel_items_product_idx on parcel_items (product_id);

-- Remembers which order a request created, so a repeated request returns the same order.
create table order_requests (
  account_id uuid not null references accounts (id),
  request_key text not null,
  fingerprint text not null,
  order_id uuid not null references orders (id) deferrable initially deferred,
  primary key (account_id, request_key)
);

-- Every change to stock, only ever added to. Summing it must give the numbers in stock.
create table stock_movements (
  id bigint generated always as identity primary key,
  product_id uuid not null references products (id),
  warehouse text not null references warehouses (code),
  kind text not null check (kind in ('RECEIVED', 'CORRECTED', 'HELD', 'RELEASED', 'SHIPPED')),
  on_hand_change integer not null,
  held_change integer not null,
  order_id uuid references orders (id),
  note text,
  created_at timestamptz not null default now()
);

create index stock_movements_product_idx on stock_movements (product_id, id desc);

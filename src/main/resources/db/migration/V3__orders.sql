-- Orders and customers. Names and prices are copied onto each line when the order is placed, so later menu edits
-- never change a past order. "orders" is plural because ORDER is a reserved word in SQL.

CREATE TABLE customer (
    id             VARCHAR(40)  PRIMARY KEY,
    location_id    VARCHAR(40)  NOT NULL REFERENCES location (id),
    -- E.164, such as +15550100200.
    phone          VARCHAR(20)  NOT NULL,
    name           VARCHAR(120) NOT NULL,
    notes          VARCHAR(1000) NOT NULL,
    sms_consent    BOOLEAN      NOT NULL,
    first_seen     BIGINT       NOT NULL,
    last_order_at  BIGINT,
    order_count    INTEGER      NOT NULL,
    CONSTRAINT customer_phone UNIQUE (location_id, phone)
);

-- Order numbers are short enough to say on the phone, and start again each day.
CREATE TABLE order_counter (
    location_id  VARCHAR(40) NOT NULL REFERENCES location (id),
    day          VARCHAR(10) NOT NULL,
    last_number  INTEGER     NOT NULL,
    PRIMARY KEY (location_id, day)
);

CREATE TABLE orders (
    id              VARCHAR(40)   PRIMARY KEY,
    location_id     VARCHAR(40)   NOT NULL REFERENCES location (id),
    number          INTEGER       NOT NULL,
    day             VARCHAR(10)   NOT NULL,
    channel         VARCHAR(20)   NOT NULL CHECK (channel IN ('COUNTER', 'STAFF_PHONE', 'AI_PHONE', 'WEB')),
    state           VARCHAR(20)   NOT NULL CHECK (state IN ('SCHEDULED', 'PLACED', 'IN_PROGRESS', 'READY', 'PICKED_UP', 'CANCELLED', 'NO_SHOW')),
    customer_id     VARCHAR(40)   REFERENCES customer (id),
    customer_name   VARCHAR(120)  NOT NULL,
    phone           VARCHAR(20),
    allergy_note    VARCHAR(500)  NOT NULL,
    notes           VARCHAR(1000) NOT NULL,
    -- Null for "as soon as possible".
    requested_at    BIGINT,
    promised_at     BIGINT        NOT NULL,
    -- When a scheduled order goes to the kitchen.
    fire_at         BIGINT        NOT NULL,
    lead_minutes    INTEGER       NOT NULL,
    work_minutes    INTEGER       NOT NULL,
    placed_at       BIGINT        NOT NULL,
    started_at      BIGINT,
    ready_at        BIGINT,
    picked_up_at    BIGINT,
    cancelled_at    BIGINT,
    cancel_reason   VARCHAR(300),
    -- Set when the order is edited after the kitchen started it, so the kitchen display can flag it.
    changed_at      BIGINT,
    subtotal_cents  BIGINT        NOT NULL,
    tax_cents       BIGINT        NOT NULL,
    total_cents     BIGINT        NOT NULL,
    payment_state   VARCHAR(20)   NOT NULL CHECK (payment_state IN ('UNPAID', 'LINK_SENT', 'PAID', 'PAID_AT_COUNTER')),
    created_by      VARCHAR(40),
    call_id         VARCHAR(40),
    updated_at      BIGINT        NOT NULL,
    CONSTRAINT orders_number UNIQUE (location_id, day, number)
);
CREATE INDEX orders_active ON orders (location_id, state, promised_at);
CREATE INDEX orders_day ON orders (location_id, day);
CREATE INDEX orders_phone ON orders (location_id, phone);

CREATE TABLE order_line (
    id                VARCHAR(40)  PRIMARY KEY,
    order_id          VARCHAR(40)  NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    line_no           INTEGER      NOT NULL,
    item_id           VARCHAR(40)  NOT NULL,
    name              VARCHAR(160) NOT NULL,
    qty               INTEGER      NOT NULL,
    unit_price_cents  BIGINT       NOT NULL,
    -- [{id, group, name, priceDeltaCents}], copied from the menu.
    modifiers         TEXT         NOT NULL,
    line_total_cents  BIGINT       NOT NULL,
    note              VARCHAR(300) NOT NULL,
    station_id        VARCHAR(40),
    station_name      VARCHAR(80),
    allergens         TEXT         NOT NULL,
    prep_minutes      INTEGER      NOT NULL
);
CREATE INDEX order_line_order ON order_line (order_id);

-- Every change of state, with who made it: a person, the phone assistant or the system.
CREATE TABLE order_event (
    id           VARCHAR(40)  PRIMARY KEY,
    order_id     VARCHAR(40)  NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    at           BIGINT       NOT NULL,
    actor_type   VARCHAR(10)  NOT NULL CHECK (actor_type IN ('STAFF', 'AI', 'SYSTEM')),
    actor_id     VARCHAR(40),
    actor_name   VARCHAR(120),
    type         VARCHAR(30)  NOT NULL,
    from_state   VARCHAR(20),
    to_state     VARCHAR(20),
    detail       VARCHAR(1000)
);
CREATE INDEX order_event_order ON order_event (order_id, at);

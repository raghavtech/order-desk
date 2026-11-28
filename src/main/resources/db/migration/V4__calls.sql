-- Phone calls handled by the assistant: one record per call, its transcript turn by turn, and the callbacks owed
-- when nobody could take a handed-off call.

CREATE TABLE call_record (
    id              VARCHAR(40)  PRIMARY KEY,
    location_id     VARCHAR(40)  NOT NULL REFERENCES location (id),
    -- TEST_LINE is the browser test line; PHONE a real phone line.
    channel         VARCHAR(20)  NOT NULL CHECK (channel IN ('TEST_LINE', 'PHONE')),
    caller_phone    VARCHAR(20),
    language        VARCHAR(8)   NOT NULL,
    started_at      BIGINT       NOT NULL,
    ended_at        BIGINT,
    stage           VARCHAR(20)  NOT NULL,
    -- ORDER, STATUS, QUESTION, HANDOFF, TAKEN_OVER, CALLBACK, ABANDONED; null while the call is live.
    outcome         VARCHAR(20),
    handoff_reason  VARCHAR(300),
    order_id        VARCHAR(40)  REFERENCES orders (id),
    taken_over_by   VARCHAR(40),
    started_by      VARCHAR(40),
    -- The cart as it stood at the end, for a person taking the call over.
    cart            TEXT         NOT NULL,
    customer_name   VARCHAR(120)
);
CREATE INDEX call_record_started ON call_record (location_id, started_at);

CREATE TABLE call_turn (
    id           VARCHAR(40)   PRIMARY KEY,
    call_id      VARCHAR(40)   NOT NULL REFERENCES call_record (id) ON DELETE CASCADE,
    seq          INTEGER       NOT NULL,
    at           BIGINT        NOT NULL,
    speaker      VARCHAR(10)   NOT NULL CHECK (speaker IN ('CALLER', 'AI', 'STAFF', 'SYSTEM')),
    text         VARCHAR(4000) NOT NULL,
    -- How it was understood ("rules" or "model"), what was decided, and how long the steps took.
    path         VARCHAR(10),
    trace        TEXT,
    millis       INTEGER
);
CREATE INDEX call_turn_call ON call_turn (call_id, seq);

CREATE TABLE callback (
    id           VARCHAR(40)  PRIMARY KEY,
    location_id  VARCHAR(40)  NOT NULL REFERENCES location (id),
    call_id      VARCHAR(40)  REFERENCES call_record (id) ON DELETE SET NULL,
    phone        VARCHAR(20),
    name         VARCHAR(120),
    reason       VARCHAR(300) NOT NULL,
    created_at   BIGINT       NOT NULL,
    done_at      BIGINT,
    done_by      VARCHAR(40)
);
CREATE INDEX callback_open ON callback (location_id, done_at);

-- Kept to SQL that runs on both SQLite and PostgreSQL, so a hosted version only swaps the driver.
-- Times are epoch milliseconds (BIGINT). Ids are random strings. Every record belongs to a location.

CREATE TABLE location (
    id          VARCHAR(40)  PRIMARY KEY,
    name        VARCHAR(200) NOT NULL,
    created_at  BIGINT       NOT NULL
);

CREATE TABLE staff (
    id             VARCHAR(40)  PRIMARY KEY,
    location_id    VARCHAR(40)  NOT NULL REFERENCES location (id),
    username       VARCHAR(80)  NOT NULL,
    name           VARCHAR(200) NOT NULL,
    role           VARCHAR(20)  NOT NULL CHECK (role IN ('OWNER', 'RECEPTIONIST', 'KITCHEN')),
    password_hash  VARCHAR(200) NOT NULL,
    active         BOOLEAN      NOT NULL,
    created_at     BIGINT       NOT NULL,
    updated_at     BIGINT       NOT NULL,
    CONSTRAINT staff_username UNIQUE (location_id, username)
);

-- Only a hash of the token is stored, so a copy of the database can't be used to sign in.
CREATE TABLE session (
    token_hash    VARCHAR(64)  PRIMARY KEY,
    staff_id      VARCHAR(40)  NOT NULL REFERENCES staff (id) ON DELETE CASCADE,
    location_id   VARCHAR(40)  NOT NULL REFERENCES location (id),
    created_at    BIGINT       NOT NULL,
    last_seen_at  BIGINT       NOT NULL,
    expires_at    BIGINT       NOT NULL,
    user_agent    VARCHAR(300)
);
CREATE INDEX session_staff ON session (staff_id);

-- One JSON document of settings per location. Fields carry defaults in code, so older documents keep working.
CREATE TABLE setting (
    location_id  VARCHAR(40) PRIMARY KEY REFERENCES location (id),
    json         TEXT        NOT NULL,
    updated_at   BIGINT      NOT NULL,
    updated_by   VARCHAR(40)
);

-- Who did what: sign-ins, staff and settings changes, and later each recording playback.
CREATE TABLE audit_event (
    id           VARCHAR(40)  PRIMARY KEY,
    location_id  VARCHAR(40)  NOT NULL REFERENCES location (id),
    at           BIGINT       NOT NULL,
    staff_id     VARCHAR(40),
    action       VARCHAR(60)  NOT NULL,
    subject      VARCHAR(200),
    detail       TEXT
);
CREATE INDEX audit_event_at ON audit_event (location_id, at);

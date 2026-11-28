-- What the phone assistant says today: an announcement and the day's specials, set at the counter.
CREATE TABLE assistant_today (
    location_id  VARCHAR(40) PRIMARY KEY REFERENCES location (id),
    json         TEXT        NOT NULL,
    updated_at   BIGINT      NOT NULL,
    updated_by   VARCHAR(40)
);

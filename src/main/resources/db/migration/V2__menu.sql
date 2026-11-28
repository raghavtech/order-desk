-- The menu. Lists such as allergens and aliases are JSON arrays in TEXT columns, which both SQLite and PostgreSQL
-- store as plain text. Prices are integer cents. Menu records are archived, never deleted, so nothing an order
-- once referred to disappears.

CREATE TABLE station (
    id           VARCHAR(40)  PRIMARY KEY,
    location_id  VARCHAR(40)  NOT NULL REFERENCES location (id),
    name         VARCHAR(80)  NOT NULL,
    sort         INTEGER      NOT NULL,
    archived     BOOLEAN      NOT NULL
);

CREATE TABLE menu_category (
    id           VARCHAR(40)  PRIMARY KEY,
    location_id  VARCHAR(40)  NOT NULL REFERENCES location (id),
    name         VARCHAR(120) NOT NULL,
    sort         INTEGER      NOT NULL,
    archived     BOOLEAN      NOT NULL
);

CREATE TABLE menu_item (
    id               VARCHAR(40)   PRIMARY KEY,
    location_id      VARCHAR(40)   NOT NULL REFERENCES location (id),
    category_id      VARCHAR(40)   NOT NULL REFERENCES menu_category (id),
    name             VARCHAR(160)  NOT NULL,
    description      VARCHAR(1000) NOT NULL,
    price_cents      BIGINT        NOT NULL,
    prep_minutes     INTEGER       NOT NULL,
    station_id       VARCHAR(40)   REFERENCES station (id),
    allergens        TEXT          NOT NULL,
    tags             TEXT          NOT NULL,
    aliases          TEXT          NOT NULL,
    -- False while the item is 86'd (out of stock).
    available        BOOLEAN       NOT NULL,
    -- Minutes after midnight, shop time. Null means all day.
    available_from   INTEGER,
    available_until  INTEGER,
    sort             INTEGER       NOT NULL,
    archived         BOOLEAN       NOT NULL,
    updated_at       BIGINT        NOT NULL
);
CREATE INDEX menu_item_category ON menu_item (category_id);

-- A choice on an item, such as "Spice level". It is required when min_choices is at least 1.
CREATE TABLE modifier_group (
    id           VARCHAR(40)  PRIMARY KEY,
    location_id  VARCHAR(40)  NOT NULL REFERENCES location (id),
    name         VARCHAR(120) NOT NULL,
    min_choices  INTEGER      NOT NULL,
    max_choices  INTEGER      NOT NULL,
    sort         INTEGER      NOT NULL,
    archived     BOOLEAN      NOT NULL
);

CREATE TABLE modifier (
    id                 VARCHAR(40)  PRIMARY KEY,
    location_id        VARCHAR(40)  NOT NULL REFERENCES location (id),
    group_id           VARCHAR(40)  NOT NULL REFERENCES modifier_group (id),
    name               VARCHAR(120) NOT NULL,
    price_delta_cents  BIGINT       NOT NULL,
    allergens          TEXT         NOT NULL,
    aliases            TEXT         NOT NULL,
    available          BOOLEAN      NOT NULL,
    sort               INTEGER      NOT NULL,
    archived           BOOLEAN      NOT NULL
);
CREATE INDEX modifier_group_id ON modifier (group_id);

CREATE TABLE menu_item_group (
    item_id   VARCHAR(40) NOT NULL REFERENCES menu_item (id),
    group_id  VARCHAR(40) NOT NULL REFERENCES modifier_group (id),
    sort      INTEGER     NOT NULL,
    PRIMARY KEY (item_id, group_id)
);

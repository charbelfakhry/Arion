-- Arion core schema: racing reference data, form, prices, results and analysis.
-- Ladbrokes identifiers are kept as the primary keys of the entities they own, so an upsert from
-- the feed is a single statement and joins never need a mapping table.
CREATE SCHEMA arion;
CREATE EXTENSION IF NOT EXISTS citext WITH SCHEMA arion;
SET search_path = arion, public;

CREATE TYPE arion.race_status AS ENUM ('open', 'closed', 'interim', 'final', 'abandoned');
CREATE TYPE arion.result_status AS ENUM ('interim', 'final', 'protest');
CREATE TYPE arion.selection_kind AS ENUM ('top', 'value', 'each_way');
CREATE TYPE arion.confidence AS ENUM ('high', 'medium', 'low');

CREATE FUNCTION arion.touch() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  NEW.updated_at := clock_timestamp();
  RETURN NEW;
END $$;

-- Reference data -------------------------------------------------------------------------------

CREATE TABLE arion.venue (
  venue_id   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  name       arion.citext NOT NULL,
  state      text,
  country    text NOT NULL CHECK (country ~ '^[A-Z]{2,3}$'),
  tz         text NOT NULL DEFAULT 'Australia/Sydney',
  created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  UNIQUE (country, name)
);

CREATE TABLE arion.meeting (
  meeting_id      uuid PRIMARY KEY,
  venue_id        bigint NOT NULL REFERENCES arion.venue,
  meet_date       date NOT NULL,
  category        char(1) NOT NULL DEFAULT 'T' CHECK (category IN ('T', 'H', 'G')),
  track_condition text,
  weather         text,
  updated_at      timestamptz NOT NULL DEFAULT clock_timestamp(),
  UNIQUE (venue_id, meet_date, category)
);
CREATE INDEX meeting_by_date ON arion.meeting (meet_date);

CREATE TABLE arion.race (
  race_id         uuid PRIMARY KEY,
  meeting_id      uuid NOT NULL REFERENCES arion.meeting ON DELETE CASCADE,
  race_number     smallint NOT NULL CHECK (race_number BETWEEN 1 AND 20),
  name            text NOT NULL,
  distance        integer NOT NULL CHECK (distance BETWEEN 300 AND 7500),
  race_class      text,
  start_time      timestamptz NOT NULL,
  actual_start    timestamptz,
  status          arion.race_status NOT NULL DEFAULT 'open',
  track_condition text,
  rail            text,
  prize_total     integer CHECK (prize_total >= 0),
  positions_paid  smallint CHECK (positions_paid BETWEEN 0 AND 6),
  protest         text,
  version         integer NOT NULL DEFAULT 1,
  form_loaded_at  timestamptz,
  updated_at      timestamptz NOT NULL DEFAULT clock_timestamp(),
  UNIQUE (meeting_id, race_number)
);
-- Drives the poller's "what is due" query and the day views.
CREATE INDEX race_upcoming ON arion.race (start_time) WHERE status IN ('open', 'closed', 'interim');
CREATE INDEX race_by_start ON arion.race (start_time);

-- Horses, people and runners -------------------------------------------------------------------

CREATE TABLE arion.horse (
  horse_id    bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  source_id   text UNIQUE,              -- form-guide HorseID when known
  name        arion.citext NOT NULL,
  country     text,
  sex         text,
  foaled      date,
  sire        text,
  dam         text,
  created_at  timestamptz NOT NULL DEFAULT clock_timestamp(),
  updated_at  timestamptz NOT NULL DEFAULT clock_timestamp()
);
-- Natural-key fallback when the form guide is unavailable for a race.
CREATE UNIQUE INDEX horse_natural ON arion.horse (name, coalesce(country, '')) WHERE source_id IS NULL;
CREATE INDEX horse_name ON arion.horse (name);

CREATE TABLE arion.jockey (
  jockey_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  name      arion.citext NOT NULL UNIQUE
);

CREATE TABLE arion.trainer (
  trainer_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  name       arion.citext NOT NULL UNIQUE,
  location   text
);

CREATE TABLE arion.runner (
  runner_id        uuid PRIMARY KEY,   -- Ladbrokes entrant_id
  race_id          uuid NOT NULL REFERENCES arion.race ON DELETE CASCADE,
  horse_id         bigint NOT NULL REFERENCES arion.horse,
  jockey_id        bigint REFERENCES arion.jockey,
  trainer_id       bigint REFERENCES arion.trainer,
  number           smallint NOT NULL CHECK (number BETWEEN 1 AND 40),
  barrier          smallint CHECK (barrier BETWEEN 1 AND 40),
  weight           numeric(4,1) CHECK (weight BETWEEN 40 AND 80),
  claim            numeric(3,1) CHECK (claim BETWEEN 0 AND 6),
  gear             text,
  emergency        boolean NOT NULL DEFAULT false,
  scratched_at     timestamptz,
  settle_lengths   numeric(4,1),          -- Ladbrokes speed map, lengths behind the leader
  settle_label     text,
  early_speed      smallint CHECK (early_speed BETWEEN 0 AND 10),  -- form-guide SpeedMap.Speed
  rating           smallint,
  handicap_rating  smallint,
  -- The jockey's last 50 rides, and this horse's record with this jockey.
  jockey_starts    integer, jockey_wins integer, jockey_places integer,
  combo_starts     integer, combo_wins integer, combo_places integer,
  last_starts      text,
  updated_at       timestamptz NOT NULL DEFAULT clock_timestamp(),
  UNIQUE (race_id, number),
  UNIQUE (race_id, horse_id)
);
CREATE INDEX runner_by_race ON arion.runner (race_id);
CREATE INDEX runner_by_horse ON arion.runner (horse_id);
CREATE INDEX runner_by_jockey ON arion.runner (jockey_id);
CREATE INDEX runner_by_trainer ON arion.runner (trainer_id);

-- Form -----------------------------------------------------------------------------------------

CREATE TABLE arion.past_run (
  horse_id        bigint NOT NULL REFERENCES arion.horse ON DELETE CASCADE,
  run_date        date NOT NULL,
  track           text NOT NULL,
  race_no         smallint NOT NULL DEFAULT 0,
  distance        integer NOT NULL CHECK (distance BETWEEN 300 AND 7500),
  race_class      text,
  track_condition text,
  finish          smallint CHECK (finish >= 0),
  starters        smallint CHECK (starters >= 0),
  margin          numeric(6,2) CHECK (margin >= 0),
  time_ran        numeric(7,2) CHECK (time_ran > 0),       -- seconds
  winner_time     numeric(7,2) CHECK (winner_time > 0),
  sectional_600   numeric(5,2),
  in_run          text,
  starting_price  numeric(7,2),
  weight          numeric(4,1),
  barrier         smallint,
  jockey          text,
  trial           boolean NOT NULL DEFAULT false,
  speed_figure    numeric(7,3),     -- derived: adjusted seconds per 1000 m, lower is faster
  PRIMARY KEY (horse_id, run_date, track, race_no)
);
CREATE INDEX past_run_recent ON arion.past_run (horse_id, run_date DESC);

CREATE TABLE arion.runner_stat (
  runner_id uuid NOT NULL REFERENCES arion.runner ON DELETE CASCADE,
  stat_type text NOT NULL,
  starts    smallint NOT NULL CHECK (starts >= 0),
  wins      smallint NOT NULL CHECK (wins BETWEEN 0 AND starts),
  seconds   smallint NOT NULL CHECK (seconds >= 0),
  thirds    smallint NOT NULL CHECK (thirds >= 0),
  PRIMARY KEY (runner_id, stat_type)
);

-- Prices ---------------------------------------------------------------------------------------

-- The hot row the API and poller read. History lives in price_tick.
CREATE TABLE arion.runner_price (
  runner_id  uuid PRIMARY KEY REFERENCES arion.runner ON DELETE CASCADE,
  race_id    uuid NOT NULL REFERENCES arion.race ON DELETE CASCADE,
  win        numeric(8,2) CHECK (win IS NULL OR win > 1),
  place      numeric(8,2) CHECK (place IS NULL OR place > 1),
  open_win   numeric(8,2),
  high_win   numeric(8,2),
  low_win    numeric(8,2),
  nine_am    numeric(8,2),
  updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX runner_price_by_race ON arion.runner_price (race_id);

CREATE TABLE arion.price_tick (
  runner_id   uuid NOT NULL,
  race_id     uuid NOT NULL,
  observed_at timestamptz NOT NULL,
  win         numeric(8,2),
  place       numeric(8,2),
  PRIMARY KEY (runner_id, observed_at)
) PARTITION BY RANGE (observed_at);
CREATE INDEX price_tick_time ON arion.price_tick USING brin (observed_at);
CREATE INDEX price_tick_race ON arion.price_tick (race_id, observed_at);
CREATE TABLE arion.price_tick_default PARTITION OF arion.price_tick DEFAULT;

-- Creates monthly partitions from the given month forward. Called by the app at start and daily.
-- SECURITY DEFINER so the request role can extend partitions without CREATE on the schema.
CREATE FUNCTION arion.ensure_price_partitions(from_month date, months integer)
RETURNS void LANGUAGE plpgsql SECURITY DEFINER SET search_path = arion, pg_temp AS $$
DECLARE
  m date := date_trunc('month', from_month)::date;
  name text;
BEGIN
  FOR i IN 0..months - 1 LOOP
    name := format('price_tick_%s', to_char(m, 'YYYY_MM'));
    IF to_regclass('arion.' || name) IS NULL THEN
      EXECUTE format(
        'CREATE TABLE arion.%I PARTITION OF arion.price_tick FOR VALUES FROM (%L) TO (%L)',
        name, m, (m + interval '1 month')::date);
    END IF;
    m := (m + interval '1 month')::date;
  END LOOP;
END $$;
SELECT arion.ensure_price_partitions(date_trunc('month', now() - interval '7 months')::date, 10);

-- Results --------------------------------------------------------------------------------------

CREATE TABLE arion.result (
  race_id     uuid NOT NULL REFERENCES arion.race ON DELETE CASCADE,
  revision    smallint NOT NULL CHECK (revision > 0),
  status      arion.result_status NOT NULL,
  note        text,
  recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  PRIMARY KEY (race_id, revision)
);

CREATE TABLE arion.result_place (
  race_id   uuid NOT NULL,
  revision  smallint NOT NULL,
  runner_id uuid NOT NULL REFERENCES arion.runner ON DELETE CASCADE,
  position  smallint NOT NULL CHECK (position > 0),
  margin    numeric(6,2) CHECK (margin >= 0),
  PRIMARY KEY (race_id, revision, runner_id),
  FOREIGN KEY (race_id, revision) REFERENCES arion.result ON DELETE CASCADE
);

CREATE VIEW arion.latest_result AS
SELECT DISTINCT ON (race_id) race_id, revision, status, recorded_at
FROM arion.result ORDER BY race_id, revision DESC;

CREATE TABLE arion.dividend (
  race_id   uuid NOT NULL REFERENCES arion.race ON DELETE CASCADE,
  product   text NOT NULL,
  tote      text NOT NULL,
  positions text NOT NULL,      -- e.g. "10" or "10-11"
  dividend  numeric(10,2) NOT NULL CHECK (dividend >= 0),
  PRIMARY KEY (race_id, product, tote, positions)
);

-- Analysis -------------------------------------------------------------------------------------

CREATE TABLE arion.selection_run (
  run_id         bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  race_id        uuid NOT NULL REFERENCES arion.race ON DELETE CASCADE,
  cutoff_at      timestamptz NOT NULL,
  engine_version text NOT NULL,
  model_version  text,
  model_mode     text NOT NULL CHECK (model_mode IN ('off', 'shadow', 'active', 'unavailable')),
  created_at     timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX selection_run_by_race ON arion.selection_run (race_id, created_at DESC);

CREATE TABLE arion.rule_outcome (
  run_id    bigint NOT NULL REFERENCES arion.selection_run ON DELETE CASCADE,
  rule      text NOT NULL,
  runner_id uuid REFERENCES arion.runner ON DELETE CASCADE,
  score     numeric(8,3),
  reason    text NOT NULL,
  PRIMARY KEY (run_id, rule)
);

CREATE TABLE arion.runner_assessment (
  run_id      bigint NOT NULL REFERENCES arion.selection_run ON DELETE CASCADE,
  runner_id   uuid NOT NULL REFERENCES arion.runner ON DELETE CASCADE,
  rating      numeric(8,3) NOT NULL,
  rules_prob  numeric(6,5) NOT NULL CHECK (rules_prob BETWEEN 0 AND 1),
  ml_prob     numeric(6,5) CHECK (ml_prob BETWEEN 0 AND 1),
  market_prob numeric(6,5) CHECK (market_prob BETWEEN 0 AND 1),
  final_prob  numeric(6,5) NOT NULL CHECK (final_prob BETWEEN 0 AND 1),
  edge        numeric(7,4),
  consensus   smallint NOT NULL DEFAULT 0,
  features    jsonb NOT NULL,
  PRIMARY KEY (run_id, runner_id)
);

CREATE TABLE arion.selection (
  selection_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  race_id      uuid NOT NULL REFERENCES arion.race ON DELETE CASCADE,
  run_id       bigint NOT NULL REFERENCES arion.selection_run,
  kind         arion.selection_kind NOT NULL,
  runner_id    uuid NOT NULL REFERENCES arion.runner,
  confidence   arion.confidence NOT NULL,
  price        numeric(8,2) CHECK (price > 1),
  probability  numeric(6,5) NOT NULL CHECK (probability BETWEEN 0 AND 1),
  rationale    text NOT NULL CHECK (btrim(rationale) <> ''),
  published_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  UNIQUE (race_id, kind)
);
CREATE INDEX selection_recent ON arion.selection (published_at DESC);

CREATE TABLE arion.selection_settlement (
  selection_id bigint PRIMARY KEY REFERENCES arion.selection ON DELETE CASCADE,
  revision     smallint NOT NULL,
  outcome      text NOT NULL CHECK (outcome IN ('won', 'placed', 'lost', 'void')),
  units        numeric(8,3) NOT NULL,
  settled_at   timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE arion.ml_model (
  version    text PRIMARY KEY,
  status     text NOT NULL CHECK (status IN ('shadow', 'active', 'retired')),
  races      integer NOT NULL CHECK (races >= 0),
  metrics    jsonb NOT NULL,
  weights    jsonb,
  trained_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE UNIQUE INDEX one_active_model ON arion.ml_model ((true)) WHERE status = 'active';

-- Operations -----------------------------------------------------------------------------------

CREATE TABLE arion.fetch_log (
  fetch_id   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  source     text NOT NULL CHECK (source IN ('meetings', 'event', 'form')),
  target     text NOT NULL,
  status     smallint NOT NULL,
  millis     integer NOT NULL CHECK (millis >= 0),
  error      text,
  fetched_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX fetch_log_recent ON arion.fetch_log USING brin (fetched_at);

CREATE TABLE arion.job_run (
  job        text NOT NULL,
  job_key    text NOT NULL,
  status     text NOT NULL CHECK (status IN ('running', 'done', 'failed')),
  detail     text,
  started_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
  PRIMARY KEY (job, job_key)
);

CREATE TRIGGER touch BEFORE UPDATE ON arion.meeting FOR EACH ROW EXECUTE FUNCTION arion.touch();
CREATE TRIGGER touch BEFORE UPDATE ON arion.race FOR EACH ROW EXECUTE FUNCTION arion.touch();
CREATE TRIGGER touch BEFORE UPDATE ON arion.horse FOR EACH ROW EXECUTE FUNCTION arion.touch();
CREATE TRIGGER touch BEFORE UPDATE ON arion.runner FOR EACH ROW EXECUTE FUNCTION arion.touch();
CREATE TRIGGER touch BEFORE UPDATE ON arion.runner_price FOR EACH ROW EXECUTE FUNCTION arion.touch();
CREATE TRIGGER touch BEFORE UPDATE ON arion.job_run FOR EACH ROW EXECUTE FUNCTION arion.touch();

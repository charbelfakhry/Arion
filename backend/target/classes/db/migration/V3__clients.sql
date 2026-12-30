-- Client accounts, sessions, the personal blackbook and alerts.
CREATE TYPE arion.subject_type AS ENUM ('horse', 'jockey', 'trainer');

CREATE TABLE arion.app_user (
  user_id       bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  email         arion.citext NOT NULL UNIQUE CHECK (email ~ '^[^@\s]+@[^@\s]+\.[^@\s]+$'),
  display_name  text NOT NULL CHECK (char_length(display_name) BETWEEN 1 AND 60),
  password_hash text NOT NULL,
  role          text NOT NULL DEFAULT 'USER' CHECK (role IN ('USER', 'ADMIN')),
  -- Client-wide alert preferences; blackbook entries can narrow them.
  notify_selections boolean NOT NULL DEFAULT true,
  created_at    timestamptz NOT NULL DEFAULT clock_timestamp(),
  updated_at    timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TRIGGER touch BEFORE UPDATE ON arion.app_user FOR EACH ROW EXECUTE FUNCTION arion.touch();

-- Spring Session JDBC (schema-postgresql.sql), placed in the arion schema.
CREATE TABLE arion.spring_session (
  primary_id            char(36) NOT NULL PRIMARY KEY,
  session_id            char(36) NOT NULL UNIQUE,
  creation_time         bigint NOT NULL,
  last_access_time      bigint NOT NULL,
  max_inactive_interval integer NOT NULL,
  expiry_time           bigint NOT NULL,
  principal_name        varchar(100)
);
CREATE INDEX spring_session_expiry ON arion.spring_session (expiry_time);
CREATE INDEX spring_session_principal ON arion.spring_session (principal_name);
CREATE TABLE arion.spring_session_attributes (
  session_primary_id char(36) NOT NULL REFERENCES arion.spring_session ON DELETE CASCADE,
  attribute_name     varchar(200) NOT NULL,
  attribute_bytes    bytea NOT NULL,
  PRIMARY KEY (session_primary_id, attribute_name)
);

CREATE TABLE arion.push_subscription (
  subscription_id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id         bigint NOT NULL REFERENCES arion.app_user ON DELETE CASCADE,
  endpoint        text NOT NULL UNIQUE CHECK (endpoint ~ '^https://'),
  p256dh          text NOT NULL,
  auth            text NOT NULL,
  user_agent      text,
  created_at      timestamptz NOT NULL DEFAULT clock_timestamp(),
  last_ok_at      timestamptz,
  failures        smallint NOT NULL DEFAULT 0
);
CREATE INDEX push_by_user ON arion.push_subscription (user_id);

CREATE TABLE arion.blackbook_entry (
  entry_id     bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id      bigint NOT NULL REFERENCES arion.app_user ON DELETE CASCADE,
  subject_type arion.subject_type NOT NULL,
  subject_id   bigint NOT NULL,
  note         text CHECK (char_length(note) <= 500),
  on_entry     boolean NOT NULL DEFAULT true,   -- accepted into a field
  on_scratch   boolean NOT NULL DEFAULT true,
  on_firming   boolean NOT NULL DEFAULT true,   -- win price shortens by 15% or more
  on_jump      boolean NOT NULL DEFAULT false,
  on_result    boolean NOT NULL DEFAULT true,
  created_at   timestamptz NOT NULL DEFAULT clock_timestamp(),
  UNIQUE (user_id, subject_type, subject_id)
);
-- Fan-out lookup: who follows this horse, jockey or trainer?
CREATE INDEX blackbook_subject ON arion.blackbook_entry (subject_type, subject_id);

-- The subject must exist in the table its type names.
CREATE FUNCTION arion.check_blackbook_subject() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
  found boolean;
BEGIN
  found := CASE NEW.subject_type
      WHEN 'horse' THEN EXISTS (SELECT FROM arion.horse WHERE horse_id = NEW.subject_id)
      WHEN 'jockey' THEN EXISTS (SELECT FROM arion.jockey WHERE jockey_id = NEW.subject_id)
      WHEN 'trainer' THEN EXISTS (SELECT FROM arion.trainer WHERE trainer_id = NEW.subject_id)
    END;
  IF NOT found THEN
    RAISE EXCEPTION 'unknown % %', NEW.subject_type, NEW.subject_id USING ERRCODE = '23503';
  END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER blackbook_subject BEFORE INSERT OR UPDATE OF subject_type, subject_id
  ON arion.blackbook_entry FOR EACH ROW EXECUTE FUNCTION arion.check_blackbook_subject();

CREATE TABLE arion.alert (
  alert_id     bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  user_id      bigint NOT NULL REFERENCES arion.app_user ON DELETE CASCADE,
  kind         text NOT NULL,
  race_id      uuid REFERENCES arion.race ON DELETE CASCADE,
  runner_id    uuid REFERENCES arion.runner ON DELETE CASCADE,
  title        text NOT NULL,
  body         text NOT NULL,
  dedupe_key   text NOT NULL,
  created_at   timestamptz NOT NULL DEFAULT clock_timestamp(),
  read_at      timestamptz,
  pushed_at    timestamptz,
  UNIQUE (user_id, dedupe_key)
);
CREATE INDEX alert_inbox ON arion.alert (user_id, created_at DESC);
CREATE INDEX alert_unread ON arion.alert (user_id) WHERE read_at IS NULL;
CREATE INDEX alert_unpushed ON arion.alert (created_at) WHERE pushed_at IS NULL;

-- Domain events are written only by triggers in the same transaction as the change, so an event can
-- never be lost or emitted for a rolled-back write. The trigger functions are SECURITY DEFINER and
-- the app role has no INSERT on domain_event or price_tick, so events cannot be forged. NOTIFY carries only the event id; listeners
-- read the row, which keeps payloads under the 8 kB NOTIFY limit and lets them replay gaps.
CREATE TYPE arion.event_kind AS ENUM (
  'race_status', 'runner_scratched', 'runner_accepted', 'price_moved', 'result_posted',
  'selection_published');

CREATE TABLE arion.domain_event (
  event_id   bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  kind       arion.event_kind NOT NULL,
  race_id    uuid NOT NULL,
  runner_id  uuid,
  payload    jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE INDEX domain_event_race ON arion.domain_event (race_id, event_id);
CREATE INDEX domain_event_time ON arion.domain_event USING brin (created_at);

CREATE FUNCTION arion.emit(k arion.event_kind, race uuid, runner uuid, body jsonb)
RETURNS void LANGUAGE plpgsql AS $$
DECLARE
  id bigint;
BEGIN
  INSERT INTO arion.domain_event(kind, race_id, runner_id, payload)
  VALUES (k, race, runner, body) RETURNING event_id INTO id;
  PERFORM pg_notify('arion_event', id::text);
END $$;

CREATE FUNCTION arion.on_race_change() RETURNS trigger LANGUAGE plpgsql
SECURITY DEFINER SET search_path = arion, pg_temp AS $$
BEGIN
  IF NEW.status IS DISTINCT FROM OLD.status THEN
    PERFORM arion.emit('race_status', NEW.race_id, NULL,
      jsonb_build_object('from', OLD.status, 'to', NEW.status, 'startTime', NEW.start_time));
  END IF;
  RETURN NULL;
END $$;
CREATE TRIGGER race_status AFTER UPDATE OF status ON arion.race
  FOR EACH ROW EXECUTE FUNCTION arion.on_race_change();

CREATE FUNCTION arion.on_runner_change() RETURNS trigger LANGUAGE plpgsql
SECURITY DEFINER SET search_path = arion, pg_temp AS $$
BEGIN
  IF TG_OP = 'INSERT' THEN
    PERFORM arion.emit('runner_accepted', NEW.race_id, NEW.runner_id,
      jsonb_build_object('horseId', NEW.horse_id, 'jockeyId', NEW.jockey_id,
                         'trainerId', NEW.trainer_id, 'number', NEW.number));
  ELSIF NEW.scratched_at IS NOT NULL AND OLD.scratched_at IS NULL THEN
    PERFORM arion.emit('runner_scratched', NEW.race_id, NEW.runner_id,
      jsonb_build_object('horseId', NEW.horse_id, 'jockeyId', NEW.jockey_id,
                         'trainerId', NEW.trainer_id, 'number', NEW.number));
  END IF;
  RETURN NULL;
END $$;
CREATE TRIGGER runner_events AFTER INSERT OR UPDATE OF scratched_at ON arion.runner
  FOR EACH ROW EXECUTE FUNCTION arion.on_runner_change();

-- Only a real change in the win price is an event; the poller rewrites unchanged rows rarely,
-- but the WHEN clause keeps even those free.
CREATE FUNCTION arion.on_price_change() RETURNS trigger LANGUAGE plpgsql
SECURITY DEFINER SET search_path = arion, pg_temp AS $$
BEGIN
  INSERT INTO arion.price_tick(runner_id, race_id, observed_at, win, place)
  VALUES (NEW.runner_id, NEW.race_id, NEW.updated_at, NEW.win, NEW.place)
  ON CONFLICT DO NOTHING;
  IF TG_OP = 'UPDATE' AND NEW.win IS DISTINCT FROM OLD.win THEN
    PERFORM arion.emit('price_moved', NEW.race_id, NEW.runner_id,
      jsonb_build_object('from', OLD.win, 'to', NEW.win, 'place', NEW.place));
  END IF;
  RETURN NULL;
END $$;
CREATE TRIGGER price_insert AFTER INSERT ON arion.runner_price
  FOR EACH ROW EXECUTE FUNCTION arion.on_price_change();
CREATE TRIGGER price_update AFTER UPDATE ON arion.runner_price
  FOR EACH ROW WHEN (NEW.win IS DISTINCT FROM OLD.win OR NEW.place IS DISTINCT FROM OLD.place)
  EXECUTE FUNCTION arion.on_price_change();

-- Fires once per result revision, after its places are written (deferred to commit).
CREATE FUNCTION arion.on_result() RETURNS trigger LANGUAGE plpgsql
SECURITY DEFINER SET search_path = arion, pg_temp AS $$
BEGIN
  PERFORM arion.emit('result_posted', NEW.race_id, NULL,
    jsonb_build_object('revision', NEW.revision, 'status', NEW.status,
      'places', (SELECT coalesce(jsonb_agg(jsonb_build_object(
          'runnerId', p.runner_id, 'position', p.position) ORDER BY p.position), '[]')
        FROM arion.result_place p WHERE p.race_id = NEW.race_id AND p.revision = NEW.revision)));
  RETURN NULL;
END $$;
CREATE CONSTRAINT TRIGGER result_posted AFTER INSERT ON arion.result
  DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION arion.on_result();

CREATE FUNCTION arion.on_selection() RETURNS trigger LANGUAGE plpgsql
SECURITY DEFINER SET search_path = arion, pg_temp AS $$
BEGIN
  PERFORM arion.emit('selection_published', NEW.race_id, NEW.runner_id,
    jsonb_build_object('selectionId', NEW.selection_id, 'kind', NEW.kind,
                       'confidence', NEW.confidence, 'price', NEW.price));
  RETURN NULL;
END $$;
CREATE TRIGGER selection_published AFTER INSERT ON arion.selection
  FOR EACH ROW EXECUTE FUNCTION arion.on_selection();

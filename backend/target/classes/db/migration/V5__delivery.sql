-- Delivery: where each consumer has read the event stream up to, and retention for the two
-- high-volume operational logs.

-- A consumer resumes from its saved position after a restart, so alerts are not lost while the
-- app is down (stale events are skipped by the consumer itself).
CREATE TABLE arion.event_cursor (
  consumer   text PRIMARY KEY CHECK (consumer ~ '^[a-z_]{1,40}$'),
  event_id   bigint NOT NULL CHECK (event_id >= 0),
  updated_at timestamptz NOT NULL DEFAULT clock_timestamp()
);
CREATE TRIGGER touch BEFORE UPDATE ON arion.event_cursor FOR EACH ROW EXECUTE FUNCTION arion.touch();
GRANT SELECT, INSERT, UPDATE ON arion.event_cursor TO arion_app;

-- The app cannot DELETE events or fetch logs directly; this function is its only way to, and it
-- refuses short retention and never removes an event a consumer has not yet read.
CREATE FUNCTION arion.prune(keep_events interval, keep_fetches interval,
                            OUT events bigint, OUT fetches bigint)
LANGUAGE plpgsql SECURITY DEFINER SET search_path = arion, pg_temp AS $$
BEGIN
  IF keep_events < interval '2 days' OR keep_fetches < interval '2 days' THEN
    RAISE EXCEPTION 'retention below 2 days' USING ERRCODE = '22023';
  END IF;
  DELETE FROM arion.domain_event
  WHERE created_at < clock_timestamp() - keep_events
    AND event_id < coalesce((SELECT min(event_id) FROM arion.event_cursor), 0);
  GET DIAGNOSTICS events = ROW_COUNT;
  DELETE FROM arion.fetch_log WHERE fetched_at < clock_timestamp() - keep_fetches;
  GET DIAGNOSTICS fetches = ROW_COUNT;
END $$;
REVOKE EXECUTE ON FUNCTION arion.prune(interval, interval) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION arion.prune(interval, interval) TO arion_app;

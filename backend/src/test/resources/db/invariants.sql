-- Database invariants, run as arion_app against a freshly migrated database by `local.sh test`.
-- Every check raises on failure; the script ends with "invariants: N passed".
\set ON_ERROR_STOP 1
SET search_path = arion, public;
CREATE TEMP TABLE passed (name text);

CREATE FUNCTION pg_temp.ok(name text) RETURNS void LANGUAGE sql AS
$$ INSERT INTO passed VALUES (name) $$;

-- Runs a statement that must fail with the given SQLSTATE class prefix.
CREATE FUNCTION pg_temp.rejects(name text, stmt text, state text) RETURNS void LANGUAGE plpgsql AS $$
BEGIN
  BEGIN
    EXECUTE stmt;
  EXCEPTION WHEN OTHERS THEN
    IF SQLSTATE LIKE state || '%' THEN
      INSERT INTO passed VALUES (name);
      RETURN;
    END IF;
    RAISE EXCEPTION '% failed with % (%), expected %', name, SQLSTATE, SQLERRM, state;
  END;
  RAISE EXCEPTION '% was accepted', name;
END $$;

-- Fixture --------------------------------------------------------------------------------------
INSERT INTO venue(name, state, country) VALUES ('Test Park', 'NSW', 'AUS');
INSERT INTO meeting(meeting_id, venue_id, meet_date)
SELECT '00000000-0000-0000-0000-0000000000a1', venue_id, current_date FROM venue;
INSERT INTO race(race_id, meeting_id, race_number, name, distance, start_time)
VALUES ('00000000-0000-0000-0000-0000000000b1', '00000000-0000-0000-0000-0000000000a1', 1,
        'Test Plate', 1200, now() + interval '2 hours');
INSERT INTO horse(source_id, name) VALUES ('h1', 'Alpha'), ('h2', 'Beta');
INSERT INTO jockey(name) VALUES ('J One');
INSERT INTO runner(runner_id, race_id, horse_id, jockey_id, number, barrier)
SELECT ('00000000-0000-0000-0000-0000000000c' || n)::uuid, '00000000-0000-0000-0000-0000000000b1',
       horse_id, (SELECT jockey_id FROM jockey), n, n
FROM horse, LATERAL (SELECT right(source_id, 1)::int AS n) x;

DO $$ BEGIN
  IF (SELECT count(*) FROM domain_event WHERE kind = 'runner_accepted') <> 2 THEN
    RAISE EXCEPTION 'runner insert must emit runner_accepted';
  END IF;
  PERFORM pg_temp.ok('runner insert emits an acceptance event');
END $$;

-- Prices ---------------------------------------------------------------------------------------
INSERT INTO runner_price(runner_id, race_id, win, place)
VALUES ('00000000-0000-0000-0000-0000000000c1', '00000000-0000-0000-0000-0000000000b1', 4.0, 1.6);
UPDATE runner_price SET win = 4.0 WHERE runner_id = '00000000-0000-0000-0000-0000000000c1';
DO $$ BEGIN
  IF EXISTS (SELECT FROM domain_event WHERE kind = 'price_moved') THEN
    RAISE EXCEPTION 'unchanged price must not emit';
  END IF;
  IF (SELECT count(*) FROM price_tick) <> 1 THEN RAISE EXCEPTION 'first price must tick once'; END IF;
  PERFORM pg_temp.ok('unchanged price writes no event and no tick');
END $$;

UPDATE runner_price SET win = 3.2 WHERE runner_id = '00000000-0000-0000-0000-0000000000c1';
DO $$ BEGIN
  IF (SELECT (payload->>'to')::numeric FROM domain_event WHERE kind = 'price_moved') <> 3.2 THEN
    RAISE EXCEPTION 'price move must carry the new price';
  END IF;
  IF (SELECT count(*) FROM price_tick) <> 2 THEN RAISE EXCEPTION 'price move must tick'; END IF;
  IF (SELECT tableoid::regclass::text FROM price_tick ORDER BY observed_at DESC LIMIT 1)
     = 'arion.price_tick_default' THEN
    RAISE EXCEPTION 'current month must have its own partition';
  END IF;
  PERFORM pg_temp.ok('price move emits an event and lands in a monthly partition');
END $$;

SELECT pg_temp.rejects('price of 1.0 or less', $$
  UPDATE arion.runner_price SET win = 1.0 WHERE runner_id = '00000000-0000-0000-0000-0000000000c1'
$$, '23514');

-- Scratching and status ------------------------------------------------------------------------
UPDATE runner SET scratched_at = now() WHERE runner_id = '00000000-0000-0000-0000-0000000000c2';
UPDATE runner SET gear = 'Blinkers' WHERE runner_id = '00000000-0000-0000-0000-0000000000c2';
UPDATE race SET status = 'closed' WHERE race_id = '00000000-0000-0000-0000-0000000000b1';
DO $$ BEGIN
  IF (SELECT count(*) FROM domain_event WHERE kind = 'runner_scratched') <> 1 THEN
    RAISE EXCEPTION 'scratching must emit exactly once';
  END IF;
  IF (SELECT payload->>'to' FROM domain_event WHERE kind = 'race_status') <> 'closed' THEN
    RAISE EXCEPTION 'status change must emit';
  END IF;
  PERFORM pg_temp.ok('scratching and status changes emit once');
END $$;

-- Results (deferred trigger sees the places written in the same transaction) -------------------
BEGIN;
INSERT INTO result(race_id, revision, status) VALUES ('00000000-0000-0000-0000-0000000000b1', 1, 'final');
INSERT INTO result_place VALUES
  ('00000000-0000-0000-0000-0000000000b1', 1, '00000000-0000-0000-0000-0000000000c1', 1, 0);
COMMIT;
DO $$ BEGIN
  IF (SELECT jsonb_array_length(payload->'places') FROM domain_event WHERE kind = 'result_posted') <> 1 THEN
    RAISE EXCEPTION 'result event must include its places';
  END IF;
  PERFORM pg_temp.ok('result event carries the finishing order');
END $$;

-- Integrity ------------------------------------------------------------------------------------
SELECT pg_temp.rejects('duplicate saddlecloth', $$
  INSERT INTO arion.runner(runner_id, race_id, horse_id, number)
  VALUES (gen_random_uuid(), '00000000-0000-0000-0000-0000000000b1',
          (SELECT horse_id FROM arion.horse WHERE source_id = 'h1'), 2)
$$, '23505');
SELECT pg_temp.rejects('runner in unknown race', $$
  INSERT INTO arion.runner(runner_id, race_id, horse_id, number)
  VALUES (gen_random_uuid(), gen_random_uuid(), 1, 9)
$$, '23503');
SELECT pg_temp.rejects('impossible distance', $$
  UPDATE arion.race SET distance = 100
$$, '23514');
SELECT pg_temp.rejects('empty rationale', $$
  INSERT INTO arion.selection_run(race_id, cutoff_at, engine_version, model_mode)
  VALUES ('00000000-0000-0000-0000-0000000000b1', now(), 't', 'off');
  INSERT INTO arion.selection(race_id, run_id, kind, runner_id, confidence, probability, rationale)
  VALUES ('00000000-0000-0000-0000-0000000000b1', (SELECT max(run_id) FROM arion.selection_run),
          'top', '00000000-0000-0000-0000-0000000000c1', 'high', 0.3, ' ')
$$, '23514');

-- Clients --------------------------------------------------------------------------------------
INSERT INTO app_user(email, display_name, password_hash) VALUES ('a@example.com', 'A', 'x');
SELECT pg_temp.rejects('duplicate email in another case', $$
  INSERT INTO arion.app_user(email, display_name, password_hash) VALUES ('A@Example.com', 'B', 'x')
$$, '23505');
SELECT pg_temp.rejects('blackbook on a missing horse', $$
  INSERT INTO arion.blackbook_entry(user_id, subject_type, subject_id)
  VALUES ((SELECT user_id FROM arion.app_user), 'horse', 999999)
$$, '23503');
INSERT INTO blackbook_entry(user_id, subject_type, subject_id)
SELECT user_id, 'jockey', (SELECT jockey_id FROM jockey) FROM app_user;
SELECT pg_temp.ok('blackbook accepts an existing jockey');

-- Least privilege ------------------------------------------------------------------------------
SELECT pg_temp.rejects('app cannot delete a race', $$
  DELETE FROM arion.race
$$, '42501');
SELECT pg_temp.rejects('app cannot rewrite a selection', $$
  UPDATE arion.selection SET rationale = 'changed'
$$, '42501');
SELECT pg_temp.rejects('app cannot forge an event', $$
  INSERT INTO arion.domain_event(kind, race_id, payload)
  VALUES ('race_status', '00000000-0000-0000-0000-0000000000b1', '{}')
$$, '42501');
SELECT pg_temp.rejects('app cannot call the emitter directly', $$
  SELECT arion.emit('race_status', '00000000-0000-0000-0000-0000000000b1', NULL, '{}')
$$, '42501');
SELECT pg_temp.rejects('app cannot delete events directly', $$
  DELETE FROM arion.domain_event
$$, '42501');
SELECT pg_temp.rejects('retention below two days is refused', $$
  SELECT arion.prune(interval '1 hour', interval '30 days')
$$, '22023');
INSERT INTO event_cursor(consumer, event_id) VALUES ('stream', 0);
DO $$ BEGIN
  IF (SELECT events FROM arion.prune(interval '14 days', interval '30 days')) <> 0 THEN
    RAISE EXCEPTION 'prune removed fresh events';
  END IF;
END $$;
SELECT pg_temp.ok('prune keeps recent and unread events');
SELECT pg_temp.rejects('bad consumer name', $$
  INSERT INTO arion.event_cursor(consumer, event_id) VALUES ('Stream; drop', 1)
$$, '23514');
INSERT INTO alert(user_id, kind, title, body, dedupe_key)
SELECT user_id, 'entry', 't', 'b', 'entry:x' FROM app_user;
SELECT pg_temp.rejects('an alert is delivered once per client and key', $$
  INSERT INTO arion.alert(user_id, kind, title, body, dedupe_key)
  SELECT user_id, 'entry', 't2', 'b2', 'entry:x' FROM arion.app_user
$$, '23505');
SELECT pg_temp.rejects('app cannot rewrite an alert', $$
  UPDATE arion.alert SET body = 'changed'
$$, '42501');
SELECT pg_temp.rejects('push endpoints must be https', $$
  INSERT INTO arion.push_subscription(user_id, endpoint, p256dh, auth)
  SELECT user_id, 'http://push.example/x', 'k', 'a' FROM arion.app_user
$$, '23514');
SELECT pg_temp.rejects('app cannot create an administrator', $$
  INSERT INTO arion.app_user(email, display_name, password_hash, role)
  VALUES ('boss@example.com', 'Boss', 'x', 'ADMIN')
$$, '42501');
SELECT pg_temp.rejects('app cannot change a role', $$
  UPDATE arion.app_user SET role = 'ADMIN'
$$, '42501');
SELECT pg_temp.rejects('app cannot call set_role', $$
  SELECT arion.set_role('a@example.com', 'ADMIN')
$$, '42501');
UPDATE app_user SET display_name = 'A2', notify_selections = false, last_login_at = now();
SELECT pg_temp.ok('app can edit a profile');
SELECT arion.ensure_price_partitions(current_date + 400, 1);
SELECT pg_temp.ok('app can extend price partitions');

INSERT INTO subscription(user_id, customer_id) SELECT user_id, 'cus_Test1' FROM app_user;
SELECT pg_temp.ok('app can record a Stripe customer');
DO $$ BEGIN
  IF arion.is_premium((SELECT user_id FROM arion.subscription LIMIT 1)) THEN
    RAISE EXCEPTION 'a customer without a subscription is premium';
  END IF;
END $$;
SELECT pg_temp.ok('a customer is not premium until subscribed');
UPDATE subscription SET subscription_id = 'sub_Test1', status = 'active',
  current_period_end = now() + interval '30 days';
DO $$ BEGIN
  IF NOT arion.is_premium((SELECT user_id FROM arion.subscription LIMIT 1)) THEN
    RAISE EXCEPTION 'an active subscription is not premium';
  END IF;
END $$;
SELECT pg_temp.ok('an active subscription is premium');
SELECT pg_temp.rejects('subscription status is one of Stripe''s', $$
  UPDATE arion.subscription SET status = 'free_forever'
$$, '23514');
INSERT INTO app_user(email, display_name, password_hash) VALUES ('b@example.com', 'B', 'x');
SELECT pg_temp.rejects('a subscribed status needs a subscription id', $$
  INSERT INTO arion.subscription(user_id, customer_id, status)
  SELECT user_id, 'cus_Test2', 'active' FROM arion.app_user WHERE email = 'b@example.com'
$$, '23514');
SELECT pg_temp.rejects('app cannot move a subscription to another client', $$
  UPDATE arion.subscription SET user_id = user_id + 1
$$, '42501');
SELECT pg_temp.rejects('app cannot delete billing records', $$
  DELETE FROM arion.subscription
$$, '42501');
INSERT INTO stripe_event(event_id, type) VALUES ('evt_Test1', 'customer.subscription.updated');
SELECT pg_temp.rejects('a webhook event is applied once', $$
  INSERT INTO arion.stripe_event(event_id, type) VALUES ('evt_Test1', 'customer.subscription.updated')
$$, '23505');

-- The bookmaker's price history: append-only, real prices, no events.
INSERT INTO price_fluc(runner_id, race_id, changed_at, win)
VALUES ('00000000-0000-0000-0000-0000000000c1', (SELECT race_id FROM runner
        WHERE runner_id = '00000000-0000-0000-0000-0000000000c1'), now() - interval '2 hours', 5.5);
SELECT pg_temp.ok('the app records a reported price change');
SELECT pg_temp.rejects('a reported price is a real price', $$
  INSERT INTO arion.price_fluc(runner_id, race_id, changed_at, win)
  SELECT runner_id, race_id, now(), 1.0 FROM arion.runner LIMIT 1
$$, '23514');
SELECT pg_temp.rejects('a reported price change is never rewritten', $$
  UPDATE arion.price_fluc SET win = 9.0
$$, '42501');
SELECT pg_temp.rejects('app cannot forge observed price history', $$
  INSERT INTO arion.price_tick(runner_id, race_id, observed_at, win)
  SELECT runner_id, race_id, now() - interval '1 day', 2.0 FROM arion.runner LIMIT 1
$$, '42501');

SELECT 'invariants: ' || count(*) || ' passed' FROM passed;

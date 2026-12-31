-- The bookmaker's own record of a runner's win-price changes (the feed's open and last six), with
-- the times it reports. Arion's observations stay in price_tick, written only by the trigger; this
-- is a second, labelled source. It lets a race loaded after the fact be assessed at the price an
-- hour before the jump, rather than the closing price no selection could have seen.
-- No trigger and no events: history is not news.
CREATE TABLE arion.price_fluc (
  runner_id  uuid NOT NULL REFERENCES arion.runner ON DELETE CASCADE,
  race_id    uuid NOT NULL REFERENCES arion.race ON DELETE CASCADE,
  changed_at timestamptz NOT NULL,
  win        numeric(8,2) NOT NULL CHECK (win > 1),
  PRIMARY KEY (runner_id, changed_at)
);
CREATE INDEX price_fluc_race ON arion.price_fluc (race_id, changed_at);

-- Append-only for the app: a reported change is never rewritten.
GRANT SELECT, INSERT ON arion.price_fluc TO arion_app;

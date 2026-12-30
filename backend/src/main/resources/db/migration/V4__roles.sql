-- Least privilege. The roles must already exist (created by the launcher or the DBA); migrations
-- never create users or passwords. arion_app runs requests and jobs; arion_ml reads training data.
REVOKE ALL ON SCHEMA arion FROM PUBLIC;
-- Arion's own functions only; extension functions (citext) keep their defaults.
DO $$
DECLARE f regprocedure;
BEGIN
  FOR f IN SELECT p.oid::regprocedure FROM pg_proc p
           WHERE p.pronamespace = 'arion'::regnamespace
             AND NOT EXISTS (SELECT 1 FROM pg_depend d
                             WHERE d.objid = p.oid AND d.classid = 'pg_proc'::regclass AND d.deptype = 'e')
  LOOP
    EXECUTE format('REVOKE EXECUTE ON FUNCTION %s FROM PUBLIC', f);
  END LOOP;
END $$;

GRANT USAGE ON SCHEMA arion TO arion_app, arion_ml;
GRANT SELECT ON ALL TABLES IN SCHEMA arion TO arion_app;

-- Feed-owned data: full upsert rights, no deletes except cascades run by the owner.
GRANT INSERT, UPDATE ON arion.venue, arion.meeting, arion.race, arion.horse, arion.jockey,
  arion.trainer, arion.runner, arion.past_run, arion.runner_stat, arion.runner_price,
  arion.result, arion.result_place, arion.dividend, arion.job_run TO arion_app;
GRANT DELETE ON arion.runner_stat, arion.dividend TO arion_app;
GRANT INSERT ON arion.fetch_log TO arion_app;

-- Analysis output is append-only for the app.
GRANT INSERT ON arion.selection_run, arion.rule_outcome, arion.runner_assessment,
  arion.selection, arion.selection_settlement TO arion_app;
GRANT UPDATE (status) ON arion.ml_model TO arion_app;

-- Clients.
GRANT INSERT, UPDATE, DELETE ON arion.app_user, arion.push_subscription, arion.blackbook_entry,
  arion.spring_session, arion.spring_session_attributes TO arion_app;
GRANT INSERT ON arion.alert TO arion_app;
GRANT UPDATE (read_at, pushed_at) ON arion.alert TO arion_app;

GRANT EXECUTE ON FUNCTION arion.ensure_price_partitions(date, integer) TO arion_app;

-- One row per runner per settled race: what was knowable at the selection cutoff and the outcome.
CREATE VIEW arion.ml_training_set AS
SELECT ra.run_id, sr.race_id, ra.runner_id, r.start_time, ra.features, ra.market_prob,
       (lp.position = 1) AS won, lp.position
FROM arion.runner_assessment ra
JOIN arion.selection_run sr USING (run_id)
JOIN arion.race r USING (race_id)
JOIN arion.latest_result lr ON lr.race_id = sr.race_id AND lr.status = 'final'
LEFT JOIN arion.result_place lp
  ON lp.race_id = lr.race_id AND lp.revision = lr.revision AND lp.runner_id = ra.runner_id
WHERE sr.run_id = (SELECT max(run_id) FROM arion.selection_run s2 WHERE s2.race_id = sr.race_id);

GRANT SELECT ON arion.ml_training_set TO arion_ml;
GRANT INSERT, UPDATE ON arion.ml_model TO arion_ml;
GRANT SELECT ON arion.ml_model TO arion_ml;

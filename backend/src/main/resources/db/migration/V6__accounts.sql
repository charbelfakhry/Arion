-- Accounts and the client API: role changes only by the owner, prefix search for the blackbook.

ALTER TABLE arion.app_user ADD COLUMN last_login_at timestamptz;

-- The app may create clients and edit their profile, but never choose or change a role: an
-- injection or a bug in a request handler cannot mint an administrator.
REVOKE INSERT, UPDATE ON arion.app_user FROM arion_app;
GRANT INSERT (email, display_name, password_hash, notify_selections) ON arion.app_user TO arion_app;
GRANT UPDATE (display_name, password_hash, notify_selections, last_login_at)
  ON arion.app_user TO arion_app;

-- Promotes or demotes a client, signing them out everywhere so the new role applies at once.
-- Owner only (no grant): run it from `scripts/local.sh role <email> <role>` or by the DBA.
CREATE FUNCTION arion.set_role(who arion.citext, new_role text) RETURNS boolean
LANGUAGE plpgsql SET search_path = arion, pg_temp AS $$
DECLARE
  id bigint;
BEGIN
  UPDATE arion.app_user SET role = new_role WHERE email = who RETURNING user_id INTO id;
  IF id IS NULL THEN
    RETURN false;
  END IF;
  DELETE FROM arion.spring_session WHERE principal_name = id::text;
  RETURN true;
END $$;
REVOKE EXECUTE ON FUNCTION arion.set_role(arion.citext, text) FROM PUBLIC;

-- Blackbook search is a case-insensitive name prefix ("winx" finds "Winx").
CREATE INDEX horse_name_prefix ON arion.horse (lower(name::text) text_pattern_ops);
CREATE INDEX jockey_name_prefix ON arion.jockey (lower(name::text) text_pattern_ops);
CREATE INDEX trainer_name_prefix ON arion.trainer (lower(name::text) text_pattern_ops);

-- The alerts inbox pages by id within a client.
CREATE INDEX alert_page ON arion.alert (user_id, alert_id DESC);

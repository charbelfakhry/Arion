-- Billing: one Stripe customer and subscription per client, kept in step by Stripe's webhooks.
-- Stripe is the source of truth; these rows are its latest answer, so access checks never call out.

CREATE TABLE arion.subscription (
  user_id              bigint PRIMARY KEY REFERENCES arion.app_user ON DELETE CASCADE,
  customer_id          text NOT NULL UNIQUE CHECK (customer_id ~ '^cus_[A-Za-z0-9]+$'),
  subscription_id      text UNIQUE CHECK (subscription_id ~ '^sub_[A-Za-z0-9]+$'),
  -- Stripe's subscription statuses, plus 'none' for a customer who has not subscribed yet.
  status               text NOT NULL DEFAULT 'none' CHECK (status IN (
                         'none', 'incomplete', 'incomplete_expired', 'trialing', 'active',
                         'past_due', 'canceled', 'unpaid', 'paused')),
  price_id             text CHECK (price_id ~ '^price_[A-Za-z0-9]+$'),
  current_period_end   timestamptz,
  cancel_at_period_end boolean NOT NULL DEFAULT false,
  created_at           timestamptz NOT NULL DEFAULT now(),
  updated_at           timestamptz NOT NULL DEFAULT now(),
  CHECK (status = 'none' OR subscription_id IS NOT NULL)
);
CREATE TRIGGER touch BEFORE UPDATE ON arion.subscription
  FOR EACH ROW EXECUTE FUNCTION arion.touch();
-- The admin page counts paying clients.
CREATE INDEX subscription_paying ON arion.subscription (status)
  WHERE status IN ('active', 'trialing', 'past_due');

-- Webhook deliveries already applied: Stripe retries and may deliver twice.
CREATE TABLE arion.stripe_event (
  event_id    text PRIMARY KEY CHECK (event_id ~ '^evt_[A-Za-z0-9]+$'),
  type        text NOT NULL,
  received_at timestamptz NOT NULL DEFAULT now()
);

-- Who may see paid features: administrators, and clients whose subscription is in good standing.
-- past_due keeps access while Stripe retries the card; three days past the period end covers a
-- renewal webhook that is late. The one definition every check uses, in SQL and from Java.
CREATE FUNCTION arion.is_premium(uid bigint) RETURNS boolean
LANGUAGE sql STABLE SET search_path = arion, pg_temp AS $$
  SELECT EXISTS (SELECT 1 FROM arion.app_user u WHERE u.user_id = uid AND u.role = 'ADMIN')
      OR EXISTS (SELECT 1 FROM arion.subscription s
                 WHERE s.user_id = uid
                   AND s.status IN ('active', 'trialing', 'past_due')
                   AND (s.current_period_end IS NULL
                        OR s.current_period_end > now() - interval '3 days'))
$$;

GRANT SELECT, INSERT ON arion.subscription TO arion_app;
GRANT UPDATE (subscription_id, status, price_id, current_period_end, cancel_at_period_end)
  ON arion.subscription TO arion_app;
GRANT SELECT, INSERT ON arion.stripe_event TO arion_app;
GRANT EXECUTE ON FUNCTION arion.is_premium(bigint) TO arion_app;

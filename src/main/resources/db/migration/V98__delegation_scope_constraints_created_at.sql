-- Track when each delegation scope constraint was granted, alongside its per-scope expiry_at.
-- Scopes can be appended to an existing grant later, so the grant's created_at is not enough.
--
-- Existing rows are backfilled from their parent grant's created_at (the best value we have);
-- new rows default to the insert time.

ALTER TABLE delegation_scope_constraints
    ADD COLUMN IF NOT EXISTS created_at TIMESTAMP WITHOUT TIME ZONE;

UPDATE delegation_scope_constraints dsc
SET created_at = dg.created_at
FROM delegation_grants dg
WHERE dsc.delegation_id = dg.delegation_id
  AND dsc.created_at IS NULL;

UPDATE delegation_scope_constraints
SET created_at = CURRENT_TIMESTAMP
WHERE created_at IS NULL;

ALTER TABLE delegation_scope_constraints
    ALTER COLUMN created_at SET DEFAULT CURRENT_TIMESTAMP,
    ALTER COLUMN created_at SET NOT NULL;

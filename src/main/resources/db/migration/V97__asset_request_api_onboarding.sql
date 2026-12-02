-- API onboarding reuses the asset request (SFTP/API) flow. A provider or org admin can
-- submit an API for review before it is catalogued, so the request no longer has to point
-- at an existing catalogue asset.
--
-- asset_id becomes optional. The partial unique index on (user_id, asset_id) for active
-- requests still applies when asset_id is set; rows without an asset_id never conflict.
--
-- org_id: the organisation the onboarding request belongs to (optional).
-- requester_id: the user the request is raised for, when it differs from the submitter
--               (optional; user_id stays the submitting user).

ALTER TABLE asset_request
    ALTER COLUMN asset_id DROP NOT NULL,
    ADD COLUMN IF NOT EXISTS org_id UUID,
    ADD COLUMN IF NOT EXISTS requester_id UUID;

CREATE INDEX IF NOT EXISTS idx_asset_request_org_id ON asset_request (org_id);

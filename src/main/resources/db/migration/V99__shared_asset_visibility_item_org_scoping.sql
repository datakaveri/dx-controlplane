-- Snapshot the shared item's owning organization and hierarchy node on each share row,
-- mirroring request.item_organization_id / request.item_hierarchy_node_id, so that
-- org_admins and dept_admins can list the shares made on their organization's / subtree's
-- items without a catalogue lookup per row.
--
-- New rows get both values from the item's catalogue document at share time.

ALTER TABLE shared_asset_visibility
    ADD COLUMN IF NOT EXISTS item_organization_id UUID,
    ADD COLUMN IF NOT EXISTS item_hierarchy_node_id UUID;

-- Backfill existing rows from the sharer's organization membership. Only the item owner can
-- share, and an item's organizationId / hierarchyNodeId are taken from its provider's
-- membership when it is created, so this matches the catalogue for all but items whose
-- provider has since moved department. Sharers with no membership (independent providers)
-- are left NULL. organization_users.user_id is unique, so the join is one-to-one.
UPDATE shared_asset_visibility sav
SET item_organization_id   = ou.organization_id,
    item_hierarchy_node_id = ou.hierarchy_node_id
FROM organization_users ou
WHERE ou.user_id = sav.shared_by
  AND sav.item_organization_id IS NULL;

CREATE INDEX IF NOT EXISTS idx_sav_shared_by
    ON shared_asset_visibility (shared_by);

CREATE INDEX IF NOT EXISTS idx_sav_item_org
    ON shared_asset_visibility (item_organization_id);

CREATE INDEX IF NOT EXISTS idx_sav_item_node
    ON shared_asset_visibility (item_hierarchy_node_id);

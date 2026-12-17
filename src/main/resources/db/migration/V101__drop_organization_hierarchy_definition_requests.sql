-- The org_admin now adds departments directly, without cos_admin approval, so
-- department requests (V88, V95) are no longer used. Departments themselves
-- live in organization_hierarchy_nodes and are not affected.
DROP TABLE IF EXISTS organization_hierarchy_definition_requests;

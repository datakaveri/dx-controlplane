-- Departments can be deleted (with their sub-departments). The foreign key on
-- organization_join_requests.requested_node_id is ON DELETE SET NULL, but the
-- check from V96 required every dept_admin join request -- including granted,
-- rejected and withdrawn ones kept as history -- to name its department, so
-- deleting any department someone had ever asked to administer failed.
--
-- A department is only needed while the request can still be approved. The
-- department delete rejects pending requests for it first, so only decided
-- requests ever lose their department.

ALTER TABLE organization_join_requests
    DROP CONSTRAINT IF EXISTS organization_join_requests_requested_role_check;

ALTER TABLE organization_join_requests
    ADD CONSTRAINT organization_join_requests_requested_role_check
        CHECK (
            requested_role IN ('member', 'dept_admin')
            AND (
                requested_role = 'member'
                OR requested_node_id IS NOT NULL
                OR status <> 'pending'
            )
        );

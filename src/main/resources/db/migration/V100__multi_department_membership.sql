-- Multi-department membership:
--   1. a member can belong to several departments, and administer several
--      (organization_user_departments replaces organization_users'
--      single hierarchy_node_id / admin_of_node_id)
--   2. organization_users.role keeps 'dept_admin' in step with that table
--   3. dept_admin_requests become department_membership_requests: an existing member asks
--      to join another department, as a member or as its dept_admin
-- A member may also belong to no department at all (org-level member), even in
-- an organisation that has departments.


-- 1. One row per (member, department). dept_admin implies membership, so a
-- department a user administers has a single row with role 'dept_admin'.
CREATE TABLE IF NOT EXISTS organization_user_departments (
    id UUID DEFAULT public.gen_random_uuid() PRIMARY KEY,

    organization_id UUID NOT NULL
        REFERENCES organizations(id) ON DELETE CASCADE,

    -- organization_users.user_id is unique: leaving the organisation removes
    -- every department membership with it.
    user_id UUID NOT NULL
        REFERENCES organization_users(user_id) ON DELETE CASCADE,

    node_id UUID NOT NULL
        REFERENCES organization_hierarchy_nodes(id) ON DELETE CASCADE,

    role VARCHAR NOT NULL DEFAULT 'member'
        CHECK (role IN ('member', 'dept_admin')),

    created_at TIMESTAMP WITHOUT TIME ZONE NOT NULL
        DEFAULT CURRENT_TIMESTAMP,

    updated_at TIMESTAMP WITHOUT TIME ZONE NOT NULL
        DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT organization_user_departments_user_node_key UNIQUE (user_id, node_id)
);

CREATE INDEX IF NOT EXISTS organization_user_departments_org_node_idx
    ON organization_user_departments (organization_id, node_id);

CREATE INDEX IF NOT EXISTS organization_user_departments_org_role_idx
    ON organization_user_departments (organization_id, role);

-- Backfill from the single-department columns. A dept_admin of the department
-- they belong to gets one 'dept_admin' row; one who administers a different
-- department keeps a 'member' row for their own and a 'dept_admin' row for it.
DO $$
BEGIN
    IF EXISTS (SELECT 1
               FROM information_schema.columns
               WHERE table_name = 'organization_users'
                 AND column_name = 'hierarchy_node_id') THEN

        INSERT INTO organization_user_departments (organization_id, user_id, node_id, role)
        SELECT ou.organization_id,
               ou.user_id,
               ou.hierarchy_node_id,
               CASE WHEN ou.admin_of_node_id = ou.hierarchy_node_id
                    THEN 'dept_admin' ELSE 'member' END
        FROM organization_users ou
        JOIN organization_hierarchy_nodes n
          ON n.id = ou.hierarchy_node_id AND n.organization_id = ou.organization_id
        WHERE ou.hierarchy_node_id IS NOT NULL
        ON CONFLICT (user_id, node_id) DO NOTHING;

        INSERT INTO organization_user_departments (organization_id, user_id, node_id, role)
        SELECT ou.organization_id, ou.user_id, ou.admin_of_node_id, 'dept_admin'
        FROM organization_users ou
        JOIN organization_hierarchy_nodes n
          ON n.id = ou.admin_of_node_id AND n.organization_id = ou.organization_id
        WHERE ou.admin_of_node_id IS NOT NULL
        ON CONFLICT (user_id, node_id) DO UPDATE SET role = 'dept_admin';
    END IF;
END $$;


-- 2. organization_users.role is the member's highest role: 'admin' (the
-- org_admin, set explicitly), else 'dept_admin' while they administer at least
-- one department, else 'member'. Kept in step here so that every change --
-- including departments deleted by cascade -- updates it.
CREATE OR REPLACE FUNCTION sync_org_user_dept_admin_role() RETURNS trigger AS $$
DECLARE
    affected_user UUID;
BEGIN
    IF TG_OP = 'DELETE' THEN
        affected_user := OLD.user_id;
    ELSE
        affected_user := NEW.user_id;
    END IF;

    UPDATE organization_users ou
    SET role = CASE
                   WHEN EXISTS (SELECT 1
                                FROM organization_user_departments d
                                WHERE d.user_id = affected_user
                                  AND d.role = 'dept_admin')
                   THEN 'dept_admin'
                   ELSE 'member'
               END
    WHERE ou.user_id = affected_user
      AND ou.role <> 'admin';

    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS organization_user_departments_sync_role
    ON organization_user_departments;

CREATE TRIGGER organization_user_departments_sync_role
    AFTER INSERT OR UPDATE OF role OR DELETE ON organization_user_departments
    FOR EACH ROW EXECUTE FUNCTION sync_org_user_dept_admin_role();

-- Bring existing roles in line (e.g. a 'dept_admin' whose department was
-- deleted, which the old ON DELETE SET NULL left behind).
UPDATE organization_users ou
SET role = CASE
               WHEN EXISTS (SELECT 1
                            FROM organization_user_departments d
                            WHERE d.user_id = ou.user_id
                              AND d.role = 'dept_admin')
               THEN 'dept_admin'
               ELSE 'member'
           END
WHERE ou.role <> 'admin';

ALTER TABLE organization_users
    DROP COLUMN IF EXISTS hierarchy_node_id,
    DROP COLUMN IF EXISTS admin_of_node_id;


-- 3. Department requests from existing members: join another department as a
-- member, or become its dept_admin. Existing rows were dept_admin requests.
ALTER TABLE IF EXISTS dept_admin_requests RENAME TO department_membership_requests;

ALTER INDEX IF EXISTS dept_admin_requests_org_status_idx
    RENAME TO department_membership_requests_org_status_idx;
ALTER INDEX IF EXISTS dept_admin_requests_user_idx
    RENAME TO department_membership_requests_user_idx;

ALTER TABLE department_membership_requests
    ADD COLUMN IF NOT EXISTS requested_role VARCHAR NOT NULL DEFAULT 'dept_admin',
    ADD COLUMN IF NOT EXISTS additional_info JSONB;

ALTER TABLE department_membership_requests
    ALTER COLUMN requested_role SET DEFAULT 'member';

ALTER TABLE department_membership_requests
    DROP CONSTRAINT IF EXISTS department_membership_requests_requested_role_check;

ALTER TABLE department_membership_requests
    ADD CONSTRAINT department_membership_requests_requested_role_check
        CHECK (requested_role IN ('member', 'dept_admin'));

-- "<requested_role>:<requested_node_id>", as on organization_join_requests: a
-- dept_admin's list matches member requests anywhere in their subtrees but
-- dept_admin requests only strictly below a department they administer.
ALTER TABLE department_membership_requests
    ADD COLUMN IF NOT EXISTS approval_scope TEXT
        GENERATED ALWAYS AS (requested_role || ':' || requested_node_id::text) STORED;

CREATE INDEX IF NOT EXISTS department_membership_requests_approval_scope_idx
    ON department_membership_requests (organization_id, approval_scope);

-- Permissions
GRANT USAGE ON SCHEMA ${flyway:defaultSchema} TO ${authUser};

GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE organization_user_departments TO ${authUser};
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE department_membership_requests TO ${authUser};

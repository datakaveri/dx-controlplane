package org.cdpg.dx.aaa.organization.dao;

import io.vertx.core.Future;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.models.DepartmentCounts;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.database.postgres.base.dao.BaseDAO;

/** Department memberships of organisation members (organization_user_departments). */
public interface OrganizationUserDepartmentDAO extends BaseDAO<OrganizationUserDepartment> {

  /** Every department the user belongs to in the organisation (any role). */
  Future<List<OrganizationUserDepartment>> getByUser(UUID organizationId, UUID userId);

  /** Memberships of all the given users, for enriching a page of members. */
  Future<List<OrganizationUserDepartment>> getByUsers(UUID organizationId, Collection<UUID> userIds);

  /** Distinct members of any of the given departments. */
  Future<List<UUID>> getUserIdsInNodes(UUID organizationId, Collection<String> nodeIds);

  /**
   * Admin and user counts of every department of the given organisations that has members, keyed
   * by department id, in one query. Departments without members are absent.
   */
  Future<Map<UUID, DepartmentCounts>> countsByDepartment(Collection<UUID> organizationIds);

  /** Every dept_admin membership in the organisation. */
  Future<List<OrganizationUserDepartment>> getDeptAdmins(UUID organizationId);

  /** Adds the user to the department as a member; keeps an existing membership (any role). */
  Future<Void> addMember(UUID organizationId, UUID userId, UUID nodeId);

  /** Makes the user the department's dept_admin, adding the membership when missing. */
  Future<Void> makeDeptAdmin(UUID organizationId, UUID userId, UUID nodeId);

  /** Turns the user's dept_admin memberships of the given departments into plain memberships. */
  Future<Void> revokeDeptAdmin(UUID organizationId, UUID userId, Collection<UUID> nodeIds);

  /** Removes the user from the department. True when they were a member of it. */
  Future<Boolean> removeMembership(UUID organizationId, UUID userId, UUID nodeId);
}

package org.cdpg.dx.aaa.organization.service;

import io.vertx.core.Future;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.models.DepartmentDeletion;
import org.cdpg.dx.aaa.organization.util.DepartmentTree;

/** Department trees for responses, and deleting departments. */
public interface DepartmentService {

  /**
   * The department tree of each given organisation, with each department's admin and user
   * counts, keyed by organisation id. Organisations without departments map to an empty tree.
   * Two queries in all, however many organisations.
   */
  Future<Map<UUID, DepartmentTree>> getDepartmentTrees(Collection<UUID> organizationIds);

  /**
   * Deletes the department and all of its sub-departments. Fails with 404 when the department is
   * not in the organisation, and with 409 -- deleting nothing -- when any user belongs to it or a
   * sub-department, or any catalogue item is owned by one of them. Pending organisation join and
   * provider-role requests for the deleted departments are rejected.
   */
  Future<DepartmentDeletion> deleteDepartment(UUID organizationId, UUID departmentId);
}

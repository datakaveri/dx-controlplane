package org.cdpg.dx.aaa.organization.service;

import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.models.DepartmentMembershipRequest;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.models.Status;
import org.cdpg.dx.common.request.PaginatedRequest;
import org.cdpg.dx.database.postgres.models.PaginatedResult;

/**
 * Department memberships of organisation members: a member may belong to any number of
 * departments (or none), and administer any number of them.
 */
public interface DeptAdminService {

  /**
   * Org_admin (or an ancestor dept_admin) directly makes {@code targetUserId} the dept_admin of
   * {@code departmentNodeId}, adding the membership when missing. Other departments the user
   * belongs to or administers are kept. {@code targetUserId} must be a member of the organisation.
   */
  Future<OrganizationUserDepartment> assignDeptAdmin(
      UUID organizationId, UUID assignerUserId, UUID targetUserId, UUID departmentNodeId);

  /**
   * An existing member asks to join {@code departmentNodeId} as {@code role} (member or
   * dept_admin). Refused when they already hold that role there or a request for that department
   * is pending; an earlier rejected request does not block.
   */
  Future<DepartmentMembershipRequest> createMembershipRequest(
      UUID organizationId,
      UUID requesterUserId,
      UUID departmentNodeId,
      Role role,
      JsonObject additionalInfo);

  Future<DepartmentMembershipRequest> getMembershipRequestById(UUID requestId);

  Future<PaginatedResult<DepartmentMembershipRequest>> getMembershipRequests(PaginatedRequest request);

  Future<List<DepartmentMembershipRequest>> getUserMembershipRequests(UUID userId);

  /** Approves or rejects a pending department request; on approval adds the membership. */
  Future<DepartmentMembershipRequest> updateMembershipRequestStatus(
      UUID organizationId, UUID requestId, UUID approverUserId, Status status, String remarks);

  Future<List<OrganizationUserDepartment>> getUserDepartments(UUID organizationId, UUID userId);

  Future<List<OrganizationUserDepartment>> getDepartmentsOfUsers(
      UUID organizationId, Collection<UUID> userIds);

  /** Distinct members of any of {@code nodeIds}. */
  Future<List<UUID>> getUserIdsInDepartments(UUID organizationId, Collection<String> nodeIds);

  /**
   * Removes the user from the department (their admin role there included). Fails with not found
   * when they were not a member of it.
   */
  Future<Void> removeFromDepartment(UUID organizationId, UUID userId, UUID departmentNodeId);

  /** Turns the user's dept_admin memberships of {@code nodeIds} into plain memberships. */
  Future<Void> revokeDeptAdmin(UUID organizationId, UUID userId, Collection<UUID> nodeIds);

  /**
   * True if {@code userId} is the org_admin, or a dept_admin of a department that is an
   * ancestor-or-self of {@code targetNodeId}. Shared by dept_admin assignment and delegated
   * department creation.
   */
  Future<Boolean> isAuthorizedOverNode(UUID organizationId, UUID userId, UUID targetNodeId);

  /**
   * Users who may approve a request for {@code targetNodeId}, for notifying them: the org_admin,
   * plus every dept_admin of that department or one above it -- strictly above when {@code
   * strict} (a request to become that department's admin). Only the org_admin when {@code
   * targetNodeId} is null (no department).
   */
  Future<List<UUID>> getApproverUserIds(UUID organizationId, UUID targetNodeId, boolean strict);
}

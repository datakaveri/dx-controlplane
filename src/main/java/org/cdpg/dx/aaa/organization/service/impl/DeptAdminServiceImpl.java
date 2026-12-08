package org.cdpg.dx.aaa.organization.service.impl;

import static org.cdpg.dx.common.util.DateTimeHelper.FORMATTER;

import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.config.Constants;
import org.cdpg.dx.aaa.organization.dao.DepartmentMembershipRequestDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDepartmentDAO;
import org.cdpg.dx.aaa.organization.models.DepartmentMembershipRequest;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.models.OrganizationUser;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.models.Status;
import org.cdpg.dx.aaa.organization.service.DeptAdminService;
import org.cdpg.dx.aaa.organization.service.OrganizationApprovalService;
import org.cdpg.dx.aaa.organization.service.OrganizationHierarchyService;
import org.cdpg.dx.auth.model.Scopes;
import org.cdpg.dx.common.exception.DxConflictException;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.cdpg.dx.common.exception.DxNotFoundException;
import org.cdpg.dx.common.exception.DxValidationException;
import org.cdpg.dx.common.request.PaginatedRequest;
import org.cdpg.dx.database.postgres.models.PaginatedResult;
import org.cdpg.dx.keycloak.service.KeycloakUserService;

public class DeptAdminServiceImpl implements DeptAdminService {

  private final OrganizationUserDAO organizationUserDAO;
  private final OrganizationUserDepartmentDAO userDepartmentDAO;
  private final OrganizationHierarchyService hierarchyService;
  private final DepartmentMembershipRequestDAO membershipRequestDAO;
  private final OrganizationApprovalService organizationApprovalService;
  private final KeycloakUserService keycloakUserService;

  public DeptAdminServiceImpl(
      OrganizationUserDAO organizationUserDAO,
      OrganizationUserDepartmentDAO userDepartmentDAO,
      OrganizationHierarchyService hierarchyService,
      DepartmentMembershipRequestDAO membershipRequestDAO,
      OrganizationApprovalService organizationApprovalService,
      KeycloakUserService keycloakUserService) {
    this.organizationUserDAO = organizationUserDAO;
    this.userDepartmentDAO = userDepartmentDAO;
    this.hierarchyService = hierarchyService;
    this.membershipRequestDAO = membershipRequestDAO;
    this.organizationApprovalService = organizationApprovalService;
    this.keycloakUserService = keycloakUserService;
  }

  @Override
  public Future<Boolean> isAuthorizedOverNode(
      UUID organizationId, UUID userId, UUID targetNodeId) {

    return organizationUserDAO
        .getByOrganizationIdAndUserId(organizationId, userId)
        .compose(
            user -> {
              if (user == null) {
                return Future.succeededFuture(false);
              }
              // The org_admin administers the whole organization -- unrestricted.
              if (user.role() == Role.ADMIN) {
                return Future.succeededFuture(true);
              }
              if (user.role() != Role.DEPT_ADMIN) {
                return Future.succeededFuture(false);
              }
              return administersAncestorOrSelf(organizationId, userId, targetNodeId, false);
            });
  }

  /** True if the user is dept_admin of {@code targetNodeId} or (strictly, when asked) above it. */
  private Future<Boolean> administersAncestorOrSelf(
      UUID organizationId, UUID userId, UUID targetNodeId, boolean strict) {
    return Future.all(
            userDepartmentDAO.getByUser(organizationId, userId),
            hierarchyService.getOrganizationNodes(organizationId))
        .map(
            all -> {
              List<OrganizationUserDepartment> memberships = all.resultAt(0);
              List<OrganizationHierarchyNode> nodes = all.resultAt(1);
              Set<UUID> above = ancestors(nodes, targetNodeId, strict);
              return memberships.stream()
                  .anyMatch(m -> m.isDeptAdmin() && above.contains(m.nodeId()));
            });
  }

  @Override
  public Future<OrganizationUserDepartment> assignDeptAdmin(
      UUID organizationId, UUID assignerUserId, UUID targetUserId, UUID departmentNodeId) {

    return isAuthorizedOverNode(organizationId, assignerUserId, departmentNodeId)
        .compose(
            authorized -> {
              if (!authorized) {
                return Future.failedFuture(
                    new DxForbiddenException(
                        "Only the org_admin or an ancestor dept_admin may assign this"
                            + " department's admin"));
              }
              return requireDepartment(organizationId, departmentNodeId);
            })
        .compose(department -> requireMember(organizationId, targetUserId))
        .compose(
            target -> {
              if (target.role() == Role.ADMIN) {
                return Future.failedFuture(
                    new DxValidationException(
                        "The org_admin already administers every department"));
              }
              return userDepartmentDAO.makeDeptAdmin(organizationId, targetUserId, departmentNodeId);
            })
        .compose(v -> grantDeptAdminScopes(targetUserId))
        .compose(v -> membershipOf(organizationId, targetUserId, departmentNodeId));
  }

  @Override
  public Future<DepartmentMembershipRequest> createMembershipRequest(
      UUID organizationId,
      UUID requesterUserId,
      UUID departmentNodeId,
      Role role,
      JsonObject additionalInfo) {

    DepartmentMembershipRequest request =
        new DepartmentMembershipRequest(
            null,
            organizationId,
            requesterUserId,
            departmentNodeId,
            role,
            additionalInfo,
            Status.PENDING.getStatus(),
            null,
            null);

    return requireMember(organizationId, requesterUserId)
        .compose(
            requester -> {
              if (requester.role() == Role.ADMIN) {
                return Future.failedFuture(
                    new DxValidationException(
                        "The org_admin already administers every department"));
              }
              return requireDepartment(organizationId, departmentNodeId);
            })
        .compose(department -> userDepartmentDAO.getByUser(organizationId, requesterUserId))
        .compose(
            memberships -> {
              String conflict = membershipConflict(memberships, departmentNodeId, request);
              if (conflict != null) {
                return Future.failedFuture(new DxConflictException(conflict));
              }
              return membershipRequestDAO.getAllWithFilters(
                  Map.of(
                      Constants.USER_ID, requesterUserId.toString(),
                      Constants.REQUESTED_NODE_ID, departmentNodeId.toString(),
                      Constants.STATUS, Status.PENDING.getStatus()));
            })
        .compose(
            pending -> {
              if (!pending.isEmpty()) {
                return Future.failedFuture(
                    new DxConflictException(
                        "A request for this department is already pending for this user"));
              }
              return membershipRequestDAO.create(request);
            })
        .compose(
            created ->
                organizationApprovalService
                    .createApproval(
                        organizationId, created.id(), created.approvalType(), departmentNodeId)
                    .map(ignored -> created));
  }

  /**
   * Why the member cannot ask for {@code request}'s role in {@code nodeId}, or null: they already
   * belong to it (for a member request) or already administer it (for a dept_admin request).
   */
  static String membershipConflict(
      List<OrganizationUserDepartment> memberships, UUID nodeId, DepartmentMembershipRequest request) {
    for (OrganizationUserDepartment membership : memberships) {
      if (!membership.nodeId().equals(nodeId)) {
        continue;
      }
      if (membership.isDeptAdmin()) {
        return "User is already the admin of this department";
      }
      if (!request.requestsDeptAdmin()) {
        return "User is already a member of this department";
      }
    }
    return null;
  }

  @Override
  public Future<DepartmentMembershipRequest> getMembershipRequestById(UUID requestId) {
    return membershipRequestDAO.get(requestId);
  }

  @Override
  public Future<PaginatedResult<DepartmentMembershipRequest>> getMembershipRequests(
      PaginatedRequest request) {
    return membershipRequestDAO.getAllWithFilters(request);
  }

  @Override
  public Future<List<DepartmentMembershipRequest>> getUserMembershipRequests(UUID userId) {
    return membershipRequestDAO.getAllWithFilters(Map.of(Constants.USER_ID, userId.toString()));
  }

  @Override
  public Future<DepartmentMembershipRequest> updateMembershipRequestStatus(
      UUID organizationId, UUID requestId, UUID approverUserId, Status status, String remarks) {

    if (status != Status.GRANTED && status != Status.REJECTED) {
      return Future.failedFuture(
          new DxValidationException("Only granted or rejected status is allowed"));
    }

    return membershipRequestDAO
        .get(requestId)
        .compose(
            request -> {
              if (request == null || !request.organizationId().equals(organizationId)) {
                return Future.failedFuture(new DxNotFoundException("Department request not found"));
              }

              if (!Status.PENDING.getStatus().equalsIgnoreCase(request.status())) {
                return Future.failedFuture(
                    new DxConflictException("Request has already been " + request.status()));
              }

              Future<?> decision =
                  status == Status.GRANTED
                      ? organizationApprovalService.approve(
                          organizationId,
                          requestId,
                          request.approvalType(),
                          request.requestedNodeId(),
                          approverUserId,
                          remarks)
                      : organizationApprovalService.reject(
                          organizationId,
                          requestId,
                          request.approvalType(),
                          request.requestedNodeId(),
                          approverUserId,
                          remarks);

              return decision
                  .compose(
                      approval ->
                          status == Status.GRANTED ? grantMembership(request) : Future.succeededFuture())
                  .compose(
                      v ->
                          membershipRequestDAO.update(
                              Map.of("id", requestId.toString()),
                              Map.of(
                                  Constants.STATUS, status.getStatus(),
                                  Constants.UPDATED_AT, LocalDateTime.now().format(FORMATTER))));
            });
  }

  private Future<Void> grantMembership(DepartmentMembershipRequest request) {
    if (request.requestsDeptAdmin()) {
      return userDepartmentDAO
          .makeDeptAdmin(request.organizationId(), request.userId(), request.requestedNodeId())
          .compose(v -> grantDeptAdminScopes(request.userId()));
    }
    return userDepartmentDAO.addMember(
        request.organizationId(), request.userId(), request.requestedNodeId());
  }

  @Override
  public Future<List<OrganizationUserDepartment>> getUserDepartments(
      UUID organizationId, UUID userId) {
    return userDepartmentDAO.getByUser(organizationId, userId);
  }

  @Override
  public Future<List<OrganizationUserDepartment>> getDepartmentsOfUsers(
      UUID organizationId, Collection<UUID> userIds) {
    return userDepartmentDAO.getByUsers(organizationId, userIds);
  }

  @Override
  public Future<List<UUID>> getUserIdsInDepartments(
      UUID organizationId, Collection<String> nodeIds) {
    return userDepartmentDAO.getUserIdsInNodes(organizationId, nodeIds);
  }

  @Override
  public Future<Void> removeFromDepartment(
      UUID organizationId, UUID userId, UUID departmentNodeId) {
    return userDepartmentDAO
        .removeMembership(organizationId, userId, departmentNodeId)
        .compose(
            removed -> {
              if (!removed) {
                return Future.failedFuture(
                    new DxNotFoundException("User is not a member of this department"));
              }
              return syncDeptAdminScopes(organizationId, userId);
            });
  }

  @Override
  public Future<Void> revokeDeptAdmin(
      UUID organizationId, UUID userId, Collection<UUID> nodeIds) {
    return userDepartmentDAO
        .revokeDeptAdmin(organizationId, userId, nodeIds)
        .compose(v -> syncDeptAdminScopes(organizationId, userId));
  }

  @Override
  public Future<List<UUID>> getApproverUserIds(
      UUID organizationId, UUID targetNodeId, boolean strict) {

    Future<Set<UUID>> approvingNodes =
        targetNodeId == null
            ? Future.succeededFuture(Set.of())
            : hierarchyService
                .getOrganizationNodes(organizationId)
                .map(nodes -> ancestors(nodes, targetNodeId, strict));

    return approvingNodes.compose(
        nodeIds ->
            Future.all(
                    organizationUserDAO.getAllWithFilters(
                        Map.of(
                            Constants.ORGANIZATION_ID, organizationId.toString(),
                            Constants.ROLE, Role.ADMIN.getRoleName())),
                    nodeIds.isEmpty()
                        ? Future.succeededFuture(List.<OrganizationUserDepartment>of())
                        : userDepartmentDAO.getDeptAdmins(organizationId))
                .map(
                    all -> {
                      List<OrganizationUser> orgAdmins = all.resultAt(0);
                      List<OrganizationUserDepartment> deptAdmins = all.resultAt(1);
                      Set<UUID> approvers = new java.util.LinkedHashSet<>();
                      orgAdmins.forEach(admin -> approvers.add(admin.userId()));
                      deptAdmins.stream()
                          .filter(admin -> nodeIds.contains(admin.nodeId()))
                          .forEach(admin -> approvers.add(admin.userId()));
                      return List.copyOf(approvers);
                    }));
  }

  /** {@code targetNodeId} and every department above it (without the target when strict). */
  static Set<UUID> ancestors(
      List<OrganizationHierarchyNode> nodes, UUID targetNodeId, boolean strict) {
    Map<UUID, OrganizationHierarchyNode> byId = new HashMap<>();
    nodes.forEach(node -> byId.put(node.id(), node));

    Set<UUID> result = new HashSet<>();
    OrganizationHierarchyNode current = byId.get(targetNodeId);
    if (current != null && strict) {
      current = current.parentId() == null ? null : byId.get(current.parentId());
    }
    while (current != null && result.add(current.id())) {
      current = current.parentId() == null ? null : byId.get(current.parentId());
    }
    return result;
  }

  private Future<OrganizationHierarchyNode> requireDepartment(
      UUID organizationId, UUID departmentNodeId) {
    return hierarchyService
        .getNode(organizationId, departmentNodeId)
        .compose(
            node ->
                node == null
                    ? Future.failedFuture(new DxNotFoundException("Department not found"))
                    : Future.succeededFuture(node));
  }

  private Future<OrganizationUser> requireMember(UUID organizationId, UUID userId) {
    return organizationUserDAO
        .getByOrganizationIdAndUserId(organizationId, userId)
        .compose(
            user ->
                user == null
                    ? Future.failedFuture(
                        new DxForbiddenException("User is not a member of this organisation"))
                    : Future.succeededFuture(user));
  }

  private Future<OrganizationUserDepartment> membershipOf(
      UUID organizationId, UUID userId, UUID nodeId) {
    return userDepartmentDAO
        .getByUser(organizationId, userId)
        .compose(
            memberships ->
                memberships.stream()
                    .filter(m -> m.nodeId().equals(nodeId))
                    .findFirst()
                    .map(Future::succeededFuture)
                    .orElseGet(
                        () ->
                            Future.failedFuture(
                                new DxNotFoundException("Department membership not found"))));
  }

  /**
   * Publishes the dept scopes to the user's Keycloak scope attribute so they appear in their
   * token (the UI gates features on it). The backend itself authorizes dept_admins from the
   * database -- see DeptAdminAccessHandler.
   */
  private Future<Void> grantDeptAdminScopes(UUID userId) {
    return keycloakUserService.addUserScopes(userId, Scopes.DEPT_ADMIN).mapEmpty();
  }

  /** Drops the dept scopes from the token once the user administers no department any more. */
  private Future<Void> syncDeptAdminScopes(UUID organizationId, UUID userId) {
    return userDepartmentDAO
        .getByUser(organizationId, userId)
        .compose(
            memberships ->
                memberships.stream().anyMatch(OrganizationUserDepartment::isDeptAdmin)
                    ? Future.succeededFuture()
                    : keycloakUserService.removeUserScopes(userId, Scopes.DEPT_ADMIN).mapEmpty());
  }
}

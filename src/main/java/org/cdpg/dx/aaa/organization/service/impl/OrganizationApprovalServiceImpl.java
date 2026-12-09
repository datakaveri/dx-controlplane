package org.cdpg.dx.aaa.organization.service.impl;

import static org.cdpg.dx.common.util.DateTimeHelper.FORMATTER;

import io.vertx.core.Future;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.cdpg.dx.aaa.organization.config.Constants;
import org.cdpg.dx.aaa.organization.dao.OrganizationApprovalDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationHierarchyNodeDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDepartmentDAO;
import org.cdpg.dx.aaa.organization.models.OrganizationApproval;
import org.cdpg.dx.aaa.organization.models.OrganizationApprovalStage;
import org.cdpg.dx.aaa.organization.models.OrganizationApprovalType;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.models.OrganizationUser;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.service.OrganizationApprovalPolicy;
import org.cdpg.dx.aaa.organization.service.OrganizationApprovalService;
import org.cdpg.dx.aaa.organization.service.OrganizationHierarchyService;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.cdpg.dx.common.exception.DxNotFoundException;
import org.cdpg.dx.common.exception.DxValidationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Approves/rejects department-scoped requests (org joins, provider-role
 * requests, dept_admin self-requests) on behalf of whichever admin is
 * authorized for the request's target department.
 *
 * <p>Authorization rule: the org_admin (who administers the whole
 * organization by role, not through any department node) or any dept_admin
 * of a department that is an ancestor-or-self of the request's {@code
 * targetNodeId} may approve (a member may administer several departments;
 * any one of them suffices). Only ever invoked for organizations that have a department tree;
 * flat organizations keep the original direct org_admin-only flow untouched
 * (see the {@code hasHierarchy} branches in {@code
 * OrganizationMembershipServiceImpl}).
 */
public class OrganizationApprovalServiceImpl implements OrganizationApprovalService {
  private static final Logger LOGGER =
      LoggerFactory.getLogger(OrganizationApprovalServiceImpl.class);

  private final OrganizationApprovalDAO approvalDAO;
  private final OrganizationHierarchyNodeDAO hierarchyNodeDAO;
  private final OrganizationUserDAO organizationUserDAO;
  private final OrganizationUserDepartmentDAO userDepartmentDAO;
  private final OrganizationApprovalPolicy approvalPolicy;
  private final OrganizationHierarchyService hierarchyService;

  public OrganizationApprovalServiceImpl(
      OrganizationApprovalDAO approvalDAO,
      OrganizationHierarchyNodeDAO hierarchyNodeDAO,
      OrganizationUserDAO organizationUserDAO,
      OrganizationUserDepartmentDAO userDepartmentDAO,
      OrganizationApprovalPolicy approvalPolicy,
      OrganizationHierarchyService hierarchyService) {

    this.approvalDAO = approvalDAO;
    this.hierarchyNodeDAO = hierarchyNodeDAO;
    this.organizationUserDAO = organizationUserDAO;
    this.userDepartmentDAO = userDepartmentDAO;
    this.approvalPolicy = approvalPolicy;
    this.hierarchyService = hierarchyService;
  }

  @Override
  public Future<OrganizationApproval> createApproval(
      UUID organizationId,
      UUID requestId,
      OrganizationApprovalType approvalType,
      UUID targetNodeId) {

    return approvalDAO
        .getPendingApproval(requestId, approvalType)
        .compose(
            existing -> {
              if (existing != null) {
                return Future.succeededFuture(existing);
              }

              OrganizationApproval approval =
                  new OrganizationApproval(
                      null,
                      organizationId,
                      requestId,
                      approvalType,
                      // Vestigial since delegation moved to ancestor-or-self path
                      // containment -- kept only because the column is NOT NULL.
                      0,
                      null,
                      null,
                      0,
                      OrganizationApprovalStage.PENDING,
                      null,
                      null,
                      null);

              return approvalDAO.create(approval);
            });
  }

  @Override
  public Future<Boolean> canApprove(
      UUID organizationId,
      UUID requestId,
      OrganizationApprovalType approvalType,
      UUID targetNodeId,
      UUID approverUserId) {

    return getApproverContext(organizationId, approverUserId)
        .compose(
            context ->
                approvalDAO
                    .getPendingApproval(requestId, approvalType)
                    .compose(
                        approval -> {
                          if (approval == null) {
                            return Future.succeededFuture(false);
                          }

                          return Future.succeededFuture(
                              approvingNode(approvalPolicy, context, approvalType, targetNodeId).isPresent());
                        }))
        .recover(throwable -> Future.succeededFuture(false));
  }

  @Override
  public Future<OrganizationApproval> approve(
      UUID organizationId,
      UUID requestId,
      OrganizationApprovalType approvalType,
      UUID targetNodeId,
      UUID approverUserId,
      String remarks) {

    return processApproval(
        organizationId,
        requestId,
        approvalType,
        targetNodeId,
        approverUserId,
        remarks,
        OrganizationApprovalStage.APPROVED);
  }

  @Override
  public Future<OrganizationApproval> reject(
      UUID organizationId,
      UUID requestId,
      OrganizationApprovalType approvalType,
      UUID targetNodeId,
      UUID approverUserId,
      String remarks) {

    return processApproval(
        organizationId,
        requestId,
        approvalType,
        targetNodeId,
        approverUserId,
        remarks,
        OrganizationApprovalStage.REJECTED);
  }

  /**
   * Who the approver acts as for {@code targetNodeId}, if they may decide it: {@link
   * Approving#ORG_ADMIN} for the org_admin, else the closest department they administer that
   * contains the target -- strictly above it for a request to become a department's admin, since
   * an admin of that same department cannot appoint a peer. A dept_admin may approve their own
   * request this way when they administer a department above the one they asked for.
   */
  static Optional<Approving> approvingNode(
      OrganizationApprovalPolicy policy,
      ApproverContext context,
      OrganizationApprovalType approvalType,
      UUID targetNodeId) {

    // The org_admin administers the whole organization and is unrestricted.
    if (context.isOrgAdmin()) {
      return Optional.of(Approving.ORG_ADMIN);
    }

    if (!policy.isDelegable(approvalType)
        || targetNodeId == null) {
      // A department-scoped approval type with no target recorded on the underlying request --
      // only the org_admin (handled above) may act.
      return Optional.empty();
    }

    boolean strict =
        approvalType == OrganizationApprovalType.DEPT_ADMIN_SELF_REQUEST
            || approvalType == OrganizationApprovalType.DEPT_ADMIN_JOIN;

    Set<UUID> above = DeptAdminServiceImpl.ancestors(context.organizationNodes(), targetNodeId, strict);

    return context.adminNodes().stream()
        .filter(node -> above.contains(node.id()))
        .max(Comparator.comparingInt(OrganizationHierarchyNode::level))
        .map(Approving::new);
  }

  /** The department an approval is decided as; {@code node} is null for the org_admin. */
  record Approving(OrganizationHierarchyNode node) {
    static final Approving ORG_ADMIN = new Approving(null);

    int level() {
      return node == null ? 0 : node.level();
    }
  }

  private Future<OrganizationApproval> processApproval(
      UUID organizationId,
      UUID requestId,
      OrganizationApprovalType approvalType,
      UUID targetNodeId,
      UUID approverUserId,
      String remarks,
      OrganizationApprovalStage resultStatus) {

    return getApproverContext(organizationId, approverUserId)
        .compose(
            context ->
                approvalDAO
                    .getPendingApproval(requestId, approvalType)
                    .compose(
                        approval -> {
                          if (approval == null) {
                            return Future.failedFuture(
                                new DxNotFoundException(
                                    "No pending approval found for request: " + requestId));
                          }

                          Optional<Approving> approving =
                              approvingNode(approvalPolicy, context, approvalType, targetNodeId);
                          return Future.succeededFuture(approving)
                              .compose(
                                  allowed -> {
                                    if (allowed.isEmpty()) {
                                      return Future.failedFuture(
                                          new DxForbiddenException(
                                              "User does not have permission to approve this"
                                                  + " request"));
                                    }

                                    Map<String, Object> updateFields = new HashMap<>();
                                    updateFields.put(
                                        Constants.PROCESSED_BY_USER_ID, approverUserId.toString());
                                    Approving as = allowed.get();
                                    if (as.node() != null) {
                                      updateFields.put(
                                          Constants.PROCESSED_BY_NODE_ID,
                                          as.node().id().toString());
                                    }
                                    updateFields.put(Constants.PROCESSED_BY_LEVEL, as.level());
                                    updateFields.put(Constants.STATUS, resultStatus.getStatus());
                                    if (remarks != null) {
                                      updateFields.put(Constants.REMARKS, remarks);
                                    }
                                    updateFields.put(Constants.UPDATED_AT, LocalDateTime.now().format(FORMATTER));

                                    Map<String, Object> conditionMap =
                                        Map.of("id", approval.id().toString());

                                    return approvalDAO
                                        .update(conditionMap, updateFields)
                                        .compose(updated -> approvalDAO.get(approval.id()))
                                        .recover(
                                            throwable -> {
                                              LOGGER.debug(
                                                  "Failed to update approval: " + approval.id());
                                              return Future.failedFuture(
                                                  new DxValidationException(
                                                      throwable.getMessage()));
                                            });
                                  });
                        }));
  }

  private Future<ApproverContext> getApproverContext(UUID organizationId, UUID userId) {

    return organizationUserDAO
        .getByOrganizationIdAndUserId(organizationId, userId)
        .compose(
            user -> {
              if (user == null) {
                return Future.failedFuture(
                    new DxForbiddenException("User is not a member of the organisation"));
              }

              if (user.role() != Role.ADMIN && user.role() != Role.DEPT_ADMIN) {
                return Future.failedFuture(
                    new DxForbiddenException(
                        "Only an organisation admin or department admin can approve this"
                            + " request"));
              }

              if (user.role() == Role.ADMIN) {
                return Future.succeededFuture(new ApproverContext(user, List.of(), List.of()));
              }

              return Future.all(
                      userDepartmentDAO.getByUser(organizationId, userId),
                      hierarchyNodeDAO.getByOrganizationId(organizationId))
                  .compose(
                      all -> {
                        List<OrganizationUserDepartment> memberships = all.resultAt(0);
                        List<OrganizationHierarchyNode> nodes = all.resultAt(1);
                        Set<UUID> adminOf =
                            memberships.stream()
                                .filter(OrganizationUserDepartment::isDeptAdmin)
                                .map(OrganizationUserDepartment::nodeId)
                                .collect(Collectors.toSet());
                        List<OrganizationHierarchyNode> adminNodes =
                            nodes.stream().filter(node -> adminOf.contains(node.id())).toList();
                        if (adminNodes.isEmpty()) {
                          return Future.failedFuture(
                              new DxForbiddenException("User does not administer any department"));
                        }
                        return Future.succeededFuture(new ApproverContext(user, adminNodes, nodes));
                      });
            });
  }

  @Override
  public Future<List<OrganizationApproval>> getApprovals(
      UUID requestId, OrganizationApprovalType approvalType) {

    return approvalDAO.getByRequest(requestId, approvalType);
  }

  /**
   * {@code adminNodes} are the departments a dept_admin administers (empty for the org_admin, who
   * sits above every department at level 0); {@code organizationNodes} is the whole tree.
   */
  record ApproverContext(
      OrganizationUser user,
      List<OrganizationHierarchyNode> adminNodes,
      List<OrganizationHierarchyNode> organizationNodes) {

    boolean isOrgAdmin() {
      return user.role() == Role.ADMIN;
    }
  }
}

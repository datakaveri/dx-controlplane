package org.cdpg.dx.aaa.organization.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import io.vertx.junit5.VertxExtension;
import io.vertx.junit5.VertxTestContext;
import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.item.service.ItemService;
import org.cdpg.dx.aaa.organization.dao.OrganizationApprovalDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationHierarchyNodeDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationJoinRequestDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDepartmentDAO;
import org.cdpg.dx.aaa.organization.models.Organization;
import org.cdpg.dx.aaa.organization.models.OrganizationApproval;
import org.cdpg.dx.aaa.organization.models.OrganizationApprovalStage;
import org.cdpg.dx.aaa.organization.models.OrganizationApprovalType;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.models.OrganizationJoinRequest;
import org.cdpg.dx.aaa.organization.models.OrganizationUser;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.models.Status;
import org.cdpg.dx.aaa.organization.service.OrganizationApprovalService;
import org.cdpg.dx.aaa.organization.service.OrganizationHierarchyService;
import org.cdpg.dx.auth.model.Scopes;
import org.cdpg.dx.common.exception.DxConflictException;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.cdpg.dx.common.exception.DxValidationException;
import org.cdpg.dx.keycloak.service.KeycloakUserService;
import org.cdpg.dx.testutil.VertxFutureAssert;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Joining an organisation: as a member or dept_admin of a department, or with no department. */
@ExtendWith({VertxExtension.class, MockitoExtension.class})
class JoinAsDeptAdminTest {

  private final UUID orgId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final UUID nodeId = UUID.randomUUID();
  private final UUID requestId = UUID.randomUUID();
  private final UUID approverId = UUID.randomUUID();

  private static Organization org(UUID id) {
    return new Organization(
        id, "Org", "logo.png", "Private", "Tech", "https://example.com", "addr",
        "cert.pdf", "pan.pdf", "doc.pdf", "documents", null, null);
  }

  private OrganizationJoinRequest joinRequest(Role role, String purpose, UUID node, Status status) {
    return new OrganizationJoinRequest(
        requestId, orgId, userId, "Test User", status.getStatus(), "Lead", "EMP1",
        "lead@example.com", node, null, null, role,
        purpose == null ? null : new io.vertx.core.json.JsonObject().put("purpose", purpose));
  }

  private OrganizationUser orgUser(UUID id, Role role) {
    return new OrganizationUser(
        UUID.randomUUID(), orgId, id, "Approver", role, "Head", "E9", null, "head@example.com",
        null, null);
  }

  @Nested
  class Membership {

    @Mock private OrganizationJoinRequestDAO joinRequestDAO;
    @Mock private OrganizationUserDAO orgUserDAO;
    @Mock private OrganizationUserDepartmentDAO userDepartmentDAO;
    @Mock private OrganizationDAO orgDAO;
    @Mock private KeycloakUserService keycloakUserService;
    @Mock private ItemService itemService;
    @Mock private OrganizationHierarchyService hierarchyService;
    @Mock private OrganizationApprovalService approvalService;

    private OrganizationMembershipServiceImpl service;

    @BeforeEach
    void setUp() {
      service =
          new OrganizationMembershipServiceImpl(
              joinRequestDAO, orgUserDAO, userDepartmentDAO, orgDAO, keycloakUserService,
              itemService, hierarchyService, approvalService);
    }

    @Test
    void flatOrganisationCannotBeJoinedAsDeptAdmin(VertxTestContext ctx) {
      when(orgDAO.get(orgId)).thenReturn(Future.succeededFuture(org(orgId)));
      when(hierarchyService.hasHierarchy(orgId)).thenReturn(Future.succeededFuture(false));

      // A flat organisation has no departments, so there is nothing to administer.
      OrganizationJoinRequest deptAdmin = joinRequest(Role.DEPT_ADMIN, "lead it", null, Status.PENDING);

      VertxFutureAssert.assertFutureFailure(
          service.joinOrganizationRequest(deptAdmin), ctx, err -> {
            assertThat(err).isInstanceOf(DxValidationException.class);
            verify(joinRequestDAO, never()).create(any());
          });
    }

    @Test
    void organisationWithDepartmentsCanBeJoinedWithoutOne(VertxTestContext ctx) {
      OrganizationJoinRequest request = joinRequest(Role.USER, null, null, Status.PENDING);
      when(orgDAO.get(orgId)).thenReturn(Future.succeededFuture(org(orgId)));
      when(hierarchyService.hasHierarchy(orgId)).thenReturn(Future.succeededFuture(true));
      when(joinRequestDAO.create(request)).thenReturn(Future.succeededFuture(request));

      VertxFutureAssert.assertFutureSuccess(
          service.joinOrganizationRequest(request), ctx,
          created -> {
            assertThat(created.requestedNodeId()).isNull();
            // Org-level: decided by the org_admin directly, no department approval task.
            verify(approvalService, never()).createApproval(any(), any(), any(), any());
          });
    }

    @Test
    void deptAdminNeedsADepartment(VertxTestContext ctx) {
      when(orgDAO.get(orgId)).thenReturn(Future.succeededFuture(org(orgId)));
      when(hierarchyService.hasHierarchy(orgId)).thenReturn(Future.succeededFuture(true));

      VertxFutureAssert.assertFutureFailure(
          service.joinOrganizationRequest(joinRequest(Role.DEPT_ADMIN, null, null, Status.PENDING)),
          ctx,
          err -> {
            assertThat(err).isInstanceOf(DxValidationException.class);
            verify(joinRequestDAO, never()).create(any());
          });
    }

    @Test
    void deptAdminJoinOpensStrictApproval(VertxTestContext ctx) {
      OrganizationJoinRequest request =
          joinRequest(Role.DEPT_ADMIN, "I lead this team", nodeId, Status.PENDING);
      when(orgDAO.get(orgId)).thenReturn(Future.succeededFuture(org(orgId)));
      when(hierarchyService.hasHierarchy(orgId)).thenReturn(Future.succeededFuture(true));
      when(hierarchyService.getNode(orgId, nodeId))
          .thenReturn(Future.succeededFuture(mock(OrganizationHierarchyNode.class)));
      when(joinRequestDAO.create(request)).thenReturn(Future.succeededFuture(request));
      when(approvalService.createApproval(
              orgId, requestId, OrganizationApprovalType.DEPT_ADMIN_JOIN, nodeId))
          .thenReturn(Future.succeededFuture(mock(OrganizationApproval.class)));

      VertxFutureAssert.assertFutureSuccess(
          service.joinOrganizationRequest(request), ctx,
          created -> assertThat(created.requestsDeptAdmin()).isTrue());
    }

    @Test
    void memberJoinKeepsRegularApproval(VertxTestContext ctx) {
      OrganizationJoinRequest request = joinRequest(Role.USER, null, nodeId, Status.PENDING);
      when(orgDAO.get(orgId)).thenReturn(Future.succeededFuture(org(orgId)));
      when(hierarchyService.hasHierarchy(orgId)).thenReturn(Future.succeededFuture(true));
      when(hierarchyService.getNode(orgId, nodeId))
          .thenReturn(Future.succeededFuture(mock(OrganizationHierarchyNode.class)));
      when(joinRequestDAO.create(request)).thenReturn(Future.succeededFuture(request));
      when(approvalService.createApproval(
              orgId, requestId, OrganizationApprovalType.ORGANIZATION_USER_JOIN, nodeId))
          .thenReturn(Future.succeededFuture(mock(OrganizationApproval.class)));

      VertxFutureAssert.assertFutureSuccess(
          service.joinOrganizationRequest(request), ctx,
          created -> assertThat(created.requestsDeptAdmin()).isFalse());
    }

    @Test
    void approvingDeptAdminJoinMakesUserAdminOfThatDepartment(VertxTestContext ctx) {
      OrganizationJoinRequest request =
          joinRequest(Role.DEPT_ADMIN, "I lead this team", nodeId, Status.PENDING);
      OrganizationApproval approved = mock(OrganizationApproval.class);
      when(approved.status()).thenReturn(OrganizationApprovalStage.APPROVED);

      when(joinRequestDAO.get(requestId)).thenReturn(Future.succeededFuture(request));
      when(orgDAO.get(orgId)).thenReturn(Future.succeededFuture(org(orgId)));
      when(hierarchyService.hasHierarchy(orgId)).thenReturn(Future.succeededFuture(true));
      when(approvalService.approve(
              orgId, requestId, OrganizationApprovalType.DEPT_ADMIN_JOIN, nodeId, approverId, null))
          .thenReturn(Future.succeededFuture(approved));
      when(joinRequestDAO.update(any(), any())).thenReturn(Future.succeededFuture(request));
      when(orgUserDAO.create(any(OrganizationUser.class)))
          .thenAnswer(inv -> Future.succeededFuture(inv.getArgument(0)));
      when(userDepartmentDAO.makeDeptAdmin(orgId, userId, nodeId))
          .thenReturn(Future.succeededFuture());
      when(keycloakUserService.setOrganisationDetails(userId, orgId, "Org"))
          .thenReturn(Future.succeededFuture(true));
      when(keycloakUserService.addUserScopes(userId, Scopes.DEPT_ADMIN))
          .thenReturn(Future.succeededFuture(true));

      VertxFutureAssert.assertFutureSuccess(
          service.updateOrganizationJoinRequestStatus(requestId, Status.GRANTED, approverId), ctx,
          ok -> {
            assertThat(ok).isTrue();
            ArgumentCaptor<OrganizationUser> user = ArgumentCaptor.forClass(OrganizationUser.class);
            verify(orgUserDAO).create(user.capture());
            // The org-level role follows the department rows (V100 trigger).
            assertThat(user.getValue().role()).isEqualTo(Role.USER);
            verify(userDepartmentDAO).makeDeptAdmin(orgId, userId, nodeId);
            verify(keycloakUserService).addUserScopes(userId, Scopes.DEPT_ADMIN);
          });
    }

    @Test
    void approvingMemberJoinAddsDepartmentAndGrantsNoDeptScopes(VertxTestContext ctx) {
      OrganizationJoinRequest request = joinRequest(Role.USER, null, nodeId, Status.PENDING);
      when(joinRequestDAO.get(requestId)).thenReturn(Future.succeededFuture(request));
      when(orgDAO.get(orgId)).thenReturn(Future.succeededFuture(org(orgId)));
      when(orgUserDAO.create(any(OrganizationUser.class)))
          .thenAnswer(inv -> Future.succeededFuture(inv.getArgument(0)));
      when(userDepartmentDAO.addMember(orgId, userId, nodeId)).thenReturn(Future.succeededFuture());
      when(keycloakUserService.setOrganisationDetails(userId, orgId, "Org"))
          .thenReturn(Future.succeededFuture(true));

      VertxFutureAssert.assertFutureSuccess(
          service.addUserToOrganizationFromRequest(requestId), ctx,
          ok -> {
            verify(userDepartmentDAO).addMember(orgId, userId, nodeId);
            verify(keycloakUserService, never()).addUserScopes(any(), any());
          });
    }

    @Test
    void approvingOrgLevelJoinAddsNoDepartment(VertxTestContext ctx) {
      OrganizationJoinRequest request = joinRequest(Role.USER, null, null, Status.PENDING);
      when(joinRequestDAO.get(requestId)).thenReturn(Future.succeededFuture(request));
      when(orgDAO.get(orgId)).thenReturn(Future.succeededFuture(org(orgId)));
      when(hierarchyService.hasHierarchy(orgId)).thenReturn(Future.succeededFuture(true));
      when(orgUserDAO.getByOrganizationIdAndUserId(orgId, approverId))
          .thenReturn(Future.succeededFuture(orgUser(approverId, Role.ADMIN)));
      when(joinRequestDAO.update(anyMap(), anyMap())).thenReturn(Future.succeededFuture(request));
      when(orgUserDAO.create(any(OrganizationUser.class)))
          .thenAnswer(inv -> Future.succeededFuture(inv.getArgument(0)));
      when(keycloakUserService.setOrganisationDetails(userId, orgId, "Org"))
          .thenReturn(Future.succeededFuture(true));

      VertxFutureAssert.assertFutureSuccess(
          service.updateOrganizationJoinRequestStatus(requestId, Status.GRANTED, approverId), ctx,
          ok -> {
            assertThat(ok).isTrue();
            verify(orgUserDAO).create(any(OrganizationUser.class));
            verify(approvalService, never()).approve(any(), any(), any(), any(), any(), any());
            verify(userDepartmentDAO, never()).addMember(any(), any(), any());
            verify(userDepartmentDAO, never()).makeDeptAdmin(any(), any(), any());
          });
    }

    @Test
    void deptAdminCannotDecideOrgLevelJoin(VertxTestContext ctx) {
      when(joinRequestDAO.get(requestId))
          .thenReturn(Future.succeededFuture(joinRequest(Role.USER, null, null, Status.PENDING)));
      when(orgDAO.get(orgId)).thenReturn(Future.succeededFuture(org(orgId)));
      when(hierarchyService.hasHierarchy(orgId)).thenReturn(Future.succeededFuture(true));
      when(orgUserDAO.getByOrganizationIdAndUserId(orgId, approverId))
          .thenReturn(Future.succeededFuture(orgUser(approverId, Role.DEPT_ADMIN)));

      VertxFutureAssert.assertFutureFailure(
          service.updateOrganizationJoinRequestStatus(requestId, Status.GRANTED, approverId), ctx,
          err -> {
            assertThat(err).isInstanceOf(DxForbiddenException.class);
            verify(orgUserDAO, never()).create(any());
          });
    }

    @Test
    void withdrawnJoinRequestCannotBeApproved(VertxTestContext ctx) {
      when(joinRequestDAO.get(requestId))
          .thenReturn(Future.succeededFuture(joinRequest(Role.USER, null, nodeId, Status.WITHDRAWN)));

      VertxFutureAssert.assertFutureFailure(
          service.updateOrganizationJoinRequestStatus(requestId, Status.GRANTED, approverId), ctx,
          err -> {
            assertThat(err).isInstanceOf(DxConflictException.class);
            verify(approvalService, never()).approve(any(), any(), any(), any(), any(), any());
            verify(orgUserDAO, never()).create(any());
          });
    }
  }

  /**
   * The approval engine against a real tree: L1 > L2 > L3 > L4, with the approver as dept_admin
   * of L3 (and, in one case, also of an unrelated department).
   */
  @Nested
  class ApprovalRule {

    @Mock private OrganizationApprovalDAO approvalDAO;
    @Mock private OrganizationHierarchyNodeDAO nodeDAO;
    @Mock private OrganizationUserDAO orgUserDAO;
    @Mock private OrganizationUserDepartmentDAO userDepartmentDAO;
    @Mock private OrganizationHierarchyService hierarchyService;

    private OrganizationApprovalServiceImpl service;

    private final UUID l1 = UUID.randomUUID();
    private final UUID l2 = UUID.randomUUID();
    private final UUID l3 = UUID.randomUUID();
    private final UUID l4 = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();

    @BeforeEach
    void setUp() {
      service =
          new OrganizationApprovalServiceImpl(
              approvalDAO, nodeDAO, orgUserDAO, userDepartmentDAO,
              new OrganizationApprovalPolicyImpl(), hierarchyService);
      when(orgUserDAO.getByOrganizationIdAndUserId(orgId, approverId))
          .thenReturn(Future.succeededFuture(orgUser(approverId, Role.DEPT_ADMIN)));
      when(nodeDAO.getByOrganizationId(orgId))
          .thenReturn(
              Future.succeededFuture(
                  List.of(
                      node(l1, null, 1, "l1"),
                      node(l2, l1, 2, "l1.l2"),
                      node(l3, l2, 3, "l1.l2.l3"),
                      node(l4, l3, 4, "l1.l2.l3.l4"),
                      node(other, null, 1, "other"))));
    }

    private OrganizationHierarchyNode node(UUID id, UUID parent, int level, String path) {
      return new OrganizationHierarchyNode(id, orgId, parent, path, level, path, null, null);
    }

    private void approverAdministers(UUID... nodes) {
      List<OrganizationUserDepartment> memberships =
          java.util.Arrays.stream(nodes)
              .map(
                  n ->
                      new OrganizationUserDepartment(
                          UUID.randomUUID(), orgId, approverId, n, Role.DEPT_ADMIN, null, null))
              .toList();
      when(userDepartmentDAO.getByUser(orgId, approverId))
          .thenReturn(Future.succeededFuture(memberships));
    }

    private void pendingApproval(OrganizationApprovalType type) {
      when(approvalDAO.getPendingApproval(requestId, type))
          .thenReturn(Future.succeededFuture(mock(OrganizationApproval.class)));
    }

    private Future<Boolean> canApprove(OrganizationApprovalType type, UUID target) {
      return service.canApprove(orgId, requestId, type, target, approverId);
    }

    @Test
    void deptAdminRequestForOwnDepartmentNeedsSomeoneAbove(VertxTestContext ctx) {
      approverAdministers(l3);
      pendingApproval(OrganizationApprovalType.DEPT_ADMIN_JOIN);
      VertxFutureAssert.assertFutureSuccess(
          canApprove(OrganizationApprovalType.DEPT_ADMIN_JOIN, l3), ctx,
          allowed -> assertThat(allowed).isFalse());
    }

    @Test
    void levelThreeAdminApprovesOwnRequestToAdministerLevelFour(VertxTestContext ctx) {
      // The requester is the approver: an L3 dept_admin asking to also administer L4.
      approverAdministers(l3);
      pendingApproval(OrganizationApprovalType.DEPT_ADMIN_SELF_REQUEST);
      VertxFutureAssert.assertFutureSuccess(
          canApprove(OrganizationApprovalType.DEPT_ADMIN_SELF_REQUEST, l4), ctx,
          allowed -> assertThat(allowed).isTrue());
    }

    @Test
    void memberRequestAllowsOwnDepartmentAdmin(VertxTestContext ctx) {
      approverAdministers(l3);
      pendingApproval(OrganizationApprovalType.DEPARTMENT_MEMBER_REQUEST);
      VertxFutureAssert.assertFutureSuccess(
          canApprove(OrganizationApprovalType.DEPARTMENT_MEMBER_REQUEST, l3), ctx,
          allowed -> assertThat(allowed).isTrue());
    }

    @Test
    void requestAboveTheAdministeredDepartmentIsRefused(VertxTestContext ctx) {
      approverAdministers(l3);
      pendingApproval(OrganizationApprovalType.ORGANIZATION_USER_JOIN);
      VertxFutureAssert.assertFutureSuccess(
          canApprove(OrganizationApprovalType.ORGANIZATION_USER_JOIN, l2), ctx,
          allowed -> assertThat(allowed).isFalse());
    }

    @Test
    void anyAdministeredDepartmentCanApprove(VertxTestContext ctx) {
      // Admin of an unrelated department and of L3: L3 covers the L4 request.
      approverAdministers(other, l3);
      pendingApproval(OrganizationApprovalType.ORGANIZATION_USER_JOIN);
      VertxFutureAssert.assertFutureSuccess(
          canApprove(OrganizationApprovalType.ORGANIZATION_USER_JOIN, l4), ctx,
          allowed -> assertThat(allowed).isTrue());
    }

    @Test
    void approvalRecordsTheClosestAdministeredDepartment(VertxTestContext ctx) {
      approverAdministers(l1, l3);
      OrganizationApproval pending = mock(OrganizationApproval.class);
      UUID approvalId = UUID.randomUUID();
      when(pending.id()).thenReturn(approvalId);
      when(approvalDAO.getPendingApproval(requestId, OrganizationApprovalType.DEPT_ADMIN_SELF_REQUEST))
          .thenReturn(Future.succeededFuture(pending));
      when(approvalDAO.update(anyMap(), anyMap())).thenReturn(Future.succeededFuture(pending));
      when(approvalDAO.get(approvalId)).thenReturn(Future.succeededFuture(pending));

      VertxFutureAssert.assertFutureSuccess(
          service.approve(
              orgId, requestId, OrganizationApprovalType.DEPT_ADMIN_SELF_REQUEST, l4, approverId,
              null),
          ctx,
          approval -> {
            @SuppressWarnings("unchecked")
            ArgumentCaptor<java.util.Map<String, Object>> fields =
                ArgumentCaptor.forClass(java.util.Map.class);
            verify(approvalDAO).update(anyMap(), fields.capture());
            assertThat(fields.getValue())
                .containsEntry("processed_by_node_id", l3.toString())
                .containsEntry("processed_by_level", 3);
          });
    }
  }
}

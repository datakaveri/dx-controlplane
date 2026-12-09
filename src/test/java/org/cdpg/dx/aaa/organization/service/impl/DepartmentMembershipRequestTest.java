package org.cdpg.dx.aaa.organization.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;
import io.vertx.junit5.VertxExtension;
import io.vertx.junit5.VertxTestContext;
import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.dao.DepartmentMembershipRequestDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDepartmentDAO;
import org.cdpg.dx.aaa.organization.models.DepartmentMembershipRequest;
import org.cdpg.dx.aaa.organization.models.OrganizationApproval;
import org.cdpg.dx.aaa.organization.models.OrganizationApprovalType;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** An existing member asking to join another department, as a member or as its dept_admin. */
@ExtendWith({VertxExtension.class, MockitoExtension.class})
class DepartmentMembershipRequestTest {

  @Mock private OrganizationUserDAO orgUserDAO;
  @Mock private OrganizationUserDepartmentDAO userDepartmentDAO;
  @Mock private OrganizationHierarchyService hierarchyService;
  @Mock private DepartmentMembershipRequestDAO requestDAO;
  @Mock private OrganizationApprovalService approvalService;
  @Mock private KeycloakUserService keycloakUserService;

  private DeptAdminServiceImpl service;

  private final UUID orgId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final UUID approverId = UUID.randomUUID();
  private final UUID levelThree = UUID.randomUUID();
  private final UUID levelFour = UUID.randomUUID();
  private final UUID requestId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    service =
        new DeptAdminServiceImpl(
            orgUserDAO,
            userDepartmentDAO,
            hierarchyService,
            requestDAO,
            approvalService,
            keycloakUserService);
  }

  private OrganizationUser orgUser(Role role) {
    return new OrganizationUser(
        UUID.randomUUID(), orgId, userId, "name", role, "t", "e", null, "a@b.c", null, null);
  }

  private OrganizationUserDepartment membership(UUID node, Role role) {
    return new OrganizationUserDepartment(UUID.randomUUID(), orgId, userId, node, role, null, null);
  }

  private DepartmentMembershipRequest request(UUID node, Role role, Status status) {
    return new DepartmentMembershipRequest(
        requestId, orgId, userId, node, role, null, status.getStatus(), null, null);
  }

  @Nested
  class Create {

    private void givenMemberOf(Role orgRole, List<OrganizationUserDepartment> memberships) {
      when(orgUserDAO.getByOrganizationIdAndUserId(orgId, userId))
          .thenReturn(Future.succeededFuture(orgUser(orgRole)));
      when(hierarchyService.getNode(orgId, levelFour))
          .thenReturn(Future.succeededFuture(mock(OrganizationHierarchyNode.class)));
      when(userDepartmentDAO.getByUser(orgId, userId))
          .thenReturn(Future.succeededFuture(memberships));
    }

    private void givenNothingPendingAndCreatable() {
      when(requestDAO.getAllWithFilters(anyMap())).thenReturn(Future.succeededFuture(List.of()));
      when(requestDAO.create(any()))
          .thenAnswer(
              inv -> {
                DepartmentMembershipRequest r = inv.getArgument(0);
                return Future.succeededFuture(
                    new DepartmentMembershipRequest(
                        requestId, r.organizationId(), r.userId(), r.requestedNodeId(),
                        r.requestedRole(), r.additionalInfo(), r.status(), null, null));
              });
      when(approvalService.createApproval(eq(orgId), eq(requestId), any(), eq(levelFour)))
          .thenReturn(Future.succeededFuture(mock(OrganizationApproval.class)));
    }

    @Test
    void memberOfOneDepartmentCanAskToJoinAnother(VertxTestContext ctx) {
      givenMemberOf(Role.USER, List.of(membership(levelThree, Role.USER)));
      givenNothingPendingAndCreatable();

      VertxFutureAssert.assertFutureSuccess(
          service.createMembershipRequest(orgId, userId, levelFour, Role.USER, null),
          ctx,
          created -> {
            assertThat(created.requestedRole()).isEqualTo(Role.USER);
            verify(approvalService)
                .createApproval(
                    orgId, requestId, OrganizationApprovalType.DEPARTMENT_MEMBER_REQUEST, levelFour);
          });
    }

    @Test
    void levelThreeAdminCanAskToAdministerLevelFour(VertxTestContext ctx) {
      givenMemberOf(Role.DEPT_ADMIN, List.of(membership(levelThree, Role.DEPT_ADMIN)));
      givenNothingPendingAndCreatable();

      VertxFutureAssert.assertFutureSuccess(
          service.createMembershipRequest(
              orgId, userId, levelFour, Role.DEPT_ADMIN, new JsonObject().put("purpose", "lead")),
          ctx,
          created -> {
            assertThat(created.requestsDeptAdmin()).isTrue();
            verify(approvalService)
                .createApproval(
                    orgId, requestId, OrganizationApprovalType.DEPT_ADMIN_SELF_REQUEST, levelFour);
          });
    }

    @Test
    void memberOfADepartmentCanAskToBecomeItsAdmin(VertxTestContext ctx) {
      givenMemberOf(Role.USER, List.of(membership(levelFour, Role.USER)));
      givenNothingPendingAndCreatable();

      VertxFutureAssert.assertFutureSuccess(
          service.createMembershipRequest(orgId, userId, levelFour, Role.DEPT_ADMIN, null),
          ctx,
          created -> assertThat(created.requestsDeptAdmin()).isTrue());
    }

    @Test
    void alreadyAMemberOfTheDepartment(VertxTestContext ctx) {
      givenMemberOf(Role.USER, List.of(membership(levelFour, Role.USER)));

      VertxFutureAssert.assertFutureFailure(
          service.createMembershipRequest(orgId, userId, levelFour, Role.USER, null),
          ctx,
          err -> {
            assertThat(err).isInstanceOf(DxConflictException.class);
            verify(requestDAO, never()).create(any());
          });
    }

    @Test
    void alreadyTheAdminOfTheDepartment(VertxTestContext ctx) {
      givenMemberOf(Role.DEPT_ADMIN, List.of(membership(levelFour, Role.DEPT_ADMIN)));

      VertxFutureAssert.assertFutureFailure(
          service.createMembershipRequest(orgId, userId, levelFour, Role.DEPT_ADMIN, null),
          ctx,
          err -> assertThat(err).isInstanceOf(DxConflictException.class));
    }

    @Test
    void pendingRequestForTheSameDepartmentBlocks(VertxTestContext ctx) {
      givenMemberOf(Role.USER, List.of());
      when(requestDAO.getAllWithFilters(anyMap()))
          .thenReturn(
              Future.succeededFuture(List.of(request(levelFour, Role.USER, Status.PENDING))));

      VertxFutureAssert.assertFutureFailure(
          service.createMembershipRequest(orgId, userId, levelFour, Role.DEPT_ADMIN, null),
          ctx,
          err -> {
            assertThat(err).isInstanceOf(DxConflictException.class);
            verify(requestDAO, never()).create(any());
          });
    }

    @Test
    void orgAdminDoesNotNeedDepartments(VertxTestContext ctx) {
      when(orgUserDAO.getByOrganizationIdAndUserId(orgId, userId))
          .thenReturn(Future.succeededFuture(orgUser(Role.ADMIN)));

      VertxFutureAssert.assertFutureFailure(
          service.createMembershipRequest(orgId, userId, levelFour, Role.USER, null),
          ctx,
          err -> assertThat(err).isInstanceOf(DxValidationException.class));
    }

    @Test
    void nonMemberCannotAsk(VertxTestContext ctx) {
      when(orgUserDAO.getByOrganizationIdAndUserId(orgId, userId))
          .thenReturn(Future.succeededFuture(null));

      VertxFutureAssert.assertFutureFailure(
          service.createMembershipRequest(orgId, userId, levelFour, Role.USER, null),
          ctx,
          err -> assertThat(err).isInstanceOf(DxForbiddenException.class));
    }
  }

  @Nested
  class Decide {

    private void givenPending(Role role) {
      when(requestDAO.get(requestId))
          .thenReturn(Future.succeededFuture(request(levelFour, role, Status.PENDING)));
      when(requestDAO.update(anyMap(), anyMap()))
          .thenReturn(Future.succeededFuture(request(levelFour, role, Status.GRANTED)));
    }

    @Test
    void grantingADeptAdminRequestMakesThemAdminOfThatDepartment(VertxTestContext ctx) {
      givenPending(Role.DEPT_ADMIN);
      when(approvalService.approve(
              orgId, requestId, OrganizationApprovalType.DEPT_ADMIN_SELF_REQUEST, levelFour,
              approverId, "ok"))
          .thenReturn(Future.succeededFuture(mock(OrganizationApproval.class)));
      when(userDepartmentDAO.makeDeptAdmin(orgId, userId, levelFour))
          .thenReturn(Future.succeededFuture());
      when(keycloakUserService.addUserScopes(userId, Scopes.DEPT_ADMIN))
          .thenReturn(Future.succeededFuture(true));

      VertxFutureAssert.assertFutureSuccess(
          service.updateMembershipRequestStatus(orgId, requestId, approverId, Status.GRANTED, "ok"),
          ctx,
          updated -> {
            verify(userDepartmentDAO).makeDeptAdmin(orgId, userId, levelFour);
            verify(keycloakUserService).addUserScopes(userId, Scopes.DEPT_ADMIN);
          });
    }

    @Test
    void grantingAMemberRequestAddsTheDepartment(VertxTestContext ctx) {
      givenPending(Role.USER);
      when(approvalService.approve(
              orgId, requestId, OrganizationApprovalType.DEPARTMENT_MEMBER_REQUEST, levelFour,
              approverId, null))
          .thenReturn(Future.succeededFuture(mock(OrganizationApproval.class)));
      when(userDepartmentDAO.addMember(orgId, userId, levelFour))
          .thenReturn(Future.succeededFuture());

      VertxFutureAssert.assertFutureSuccess(
          service.updateMembershipRequestStatus(orgId, requestId, approverId, Status.GRANTED, null),
          ctx,
          updated -> {
            verify(userDepartmentDAO).addMember(orgId, userId, levelFour);
            verify(keycloakUserService, never()).addUserScopes(any(), any());
          });
    }

    @Test
    void rejectingAddsNothing(VertxTestContext ctx) {
      givenPending(Role.DEPT_ADMIN);
      when(approvalService.reject(
              orgId, requestId, OrganizationApprovalType.DEPT_ADMIN_SELF_REQUEST, levelFour,
              approverId, null))
          .thenReturn(Future.succeededFuture(mock(OrganizationApproval.class)));

      VertxFutureAssert.assertFutureSuccess(
          service.updateMembershipRequestStatus(
              orgId, requestId, approverId, Status.REJECTED, null),
          ctx,
          updated -> {
            verify(userDepartmentDAO, never()).makeDeptAdmin(any(), any(), any());
            verify(userDepartmentDAO, never()).addMember(any(), any(), any());
          });
    }

    @Test
    void decidedRequestCannotBeDecidedAgain(VertxTestContext ctx) {
      when(requestDAO.get(requestId))
          .thenReturn(Future.succeededFuture(request(levelFour, Role.USER, Status.REJECTED)));

      VertxFutureAssert.assertFutureFailure(
          service.updateMembershipRequestStatus(orgId, requestId, approverId, Status.GRANTED, null),
          ctx,
          err -> {
            assertThat(err).isInstanceOf(DxConflictException.class);
            verify(approvalService, never()).approve(any(), any(), any(), any(), any(), any());
          });
    }

    @Test
    void approverOutsideTheDepartmentIsRefused(VertxTestContext ctx) {
      when(requestDAO.get(requestId))
          .thenReturn(Future.succeededFuture(request(levelFour, Role.USER, Status.PENDING)));
      when(approvalService.approve(any(), any(), any(), any(), any(), any()))
          .thenReturn(Future.failedFuture(new DxForbiddenException("not allowed")));

      VertxFutureAssert.assertFutureFailure(
          service.updateMembershipRequestStatus(orgId, requestId, approverId, Status.GRANTED, null),
          ctx,
          err -> {
            assertThat(err).isInstanceOf(DxForbiddenException.class);
            verify(userDepartmentDAO, never()).addMember(any(), any(), any());
            verify(requestDAO, never()).update(anyMap(), anyMap());
          });
    }
  }
}

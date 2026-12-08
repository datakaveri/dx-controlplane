package org.cdpg.dx.aaa.organization.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.item.service.ItemService;
import org.cdpg.dx.aaa.organization.dao.DepartmentMembershipRequestDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationJoinRequestDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDepartmentDAO;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.models.OrganizationUser;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.service.OrganizationApprovalService;
import org.cdpg.dx.aaa.organization.service.OrganizationHierarchyService;
import org.cdpg.dx.auth.model.Scopes;
import org.cdpg.dx.keycloak.service.KeycloakUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Dept-admin scopes are kept in step with the user's Keycloak scope attribute. */
@ExtendWith(MockitoExtension.class)
class DeptAdminScopeSyncTest {

  @Mock private OrganizationUserDAO organizationUserDAO;
  @Mock private OrganizationUserDepartmentDAO userDepartmentDAO;
  @Mock private OrganizationHierarchyService hierarchyService;
  @Mock private DepartmentMembershipRequestDAO membershipRequestDAO;
  @Mock private OrganizationApprovalService approvalService;
  @Mock private KeycloakUserService keycloakUserService;
  @Mock private OrganizationJoinRequestDAO joinRequestDAO;
  @Mock private OrganizationDAO organizationDAO;
  @Mock private ItemService itemService;

  private DeptAdminServiceImpl deptAdminService;
  private OrganizationMembershipServiceImpl membershipService;

  private final UUID orgId = UUID.randomUUID();
  private final UUID orgAdminId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final UUID nodeId = UUID.randomUUID();
  private final UUID otherNodeId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    deptAdminService =
        new DeptAdminServiceImpl(
            organizationUserDAO,
            userDepartmentDAO,
            hierarchyService,
            membershipRequestDAO,
            approvalService,
            keycloakUserService);
    membershipService =
        new OrganizationMembershipServiceImpl(
            joinRequestDAO,
            organizationUserDAO,
            userDepartmentDAO,
            organizationDAO,
            keycloakUserService,
            itemService,
            hierarchyService,
            approvalService);
  }

  private OrganizationUser member(UUID id, Role role) {
    return new OrganizationUser(
        UUID.randomUUID(), orgId, id, "name", role, "title", "emp", null, "a@b.c", null, null);
  }

  private OrganizationUserDepartment membership(UUID node, Role role) {
    return new OrganizationUserDepartment(UUID.randomUUID(), orgId, userId, node, role, null, null);
  }

  private void givenAssignable() {
    when(organizationUserDAO.getByOrganizationIdAndUserId(orgId, orgAdminId))
        .thenReturn(Future.succeededFuture(member(orgAdminId, Role.ADMIN)));
    when(hierarchyService.getNode(orgId, nodeId))
        .thenReturn(
            Future.succeededFuture(
                new OrganizationHierarchyNode(nodeId, orgId, null, "dept", 1, "dept", null, null)));
    when(organizationUserDAO.getByOrganizationIdAndUserId(orgId, userId))
        .thenReturn(Future.succeededFuture(member(userId, Role.USER)));
    when(userDepartmentDAO.makeDeptAdmin(orgId, userId, nodeId))
        .thenReturn(Future.succeededFuture());
  }

  @Test
  @DisplayName("assigning a dept_admin adds the department and publishes the dept scopes")
  void assignGrantsScopes() {
    givenAssignable();
    when(keycloakUserService.addUserScopes(userId, Scopes.DEPT_ADMIN))
        .thenReturn(Future.succeededFuture(true));
    OrganizationUserDepartment granted = membership(nodeId, Role.DEPT_ADMIN);
    when(userDepartmentDAO.getByUser(orgId, userId))
        .thenReturn(
            Future.succeededFuture(List.of(membership(otherNodeId, Role.DEPT_ADMIN), granted)));

    Future<OrganizationUserDepartment> result =
        deptAdminService.assignDeptAdmin(orgId, orgAdminId, userId, nodeId);

    assertThat(result.succeeded()).isTrue();
    assertThat(result.result()).isEqualTo(granted);
    verify(userDepartmentDAO).makeDeptAdmin(orgId, userId, nodeId);
    verify(keycloakUserService).addUserScopes(userId, Scopes.DEPT_ADMIN);
  }

  @Test
  @DisplayName("a failed Keycloak update fails the assignment so it can be retried")
  void assignFailsWhenKeycloakFails() {
    givenAssignable();
    when(keycloakUserService.addUserScopes(userId, Scopes.DEPT_ADMIN))
        .thenReturn(Future.failedFuture(new RuntimeException("keycloak down")));

    assertThat(deptAdminService.assignDeptAdmin(orgId, orgAdminId, userId, nodeId).failed())
        .isTrue();
  }

  @Test
  @DisplayName("setting the member role revokes every administered department and the scopes")
  void roleChangeRevokesScopes() {
    when(organizationUserDAO.update(anyMap(), anyMap()))
        .thenReturn(Future.succeededFuture(member(userId, Role.USER)));
    when(userDepartmentDAO.getByUser(orgId, userId))
        .thenReturn(
            Future.succeededFuture(
                List.of(
                    membership(nodeId, Role.DEPT_ADMIN),
                    membership(otherNodeId, Role.USER))));
    when(userDepartmentDAO.revokeDeptAdmin(orgId, userId, List.of(nodeId)))
        .thenReturn(Future.succeededFuture());
    when(keycloakUserService.removeUserScopes(userId, Scopes.DEPT_ADMIN))
        .thenReturn(Future.succeededFuture(true));

    assertThat(membershipService.updateUserRole(orgId, userId, Role.USER).succeeded()).isTrue();
    verify(userDepartmentDAO).revokeDeptAdmin(orgId, userId, List.of(nodeId));
    verify(keycloakUserService).removeUserScopes(userId, Scopes.DEPT_ADMIN);
  }

  @Test
  @DisplayName("removing a member from their only administered department drops the scopes")
  void removalFromLastAdministeredDepartmentRevokesScopes() {
    when(userDepartmentDAO.removeMembership(orgId, userId, nodeId))
        .thenReturn(Future.succeededFuture(true));
    when(userDepartmentDAO.getByUser(orgId, userId))
        .thenReturn(Future.succeededFuture(List.of(membership(otherNodeId, Role.USER))));
    when(keycloakUserService.removeUserScopes(userId, Scopes.DEPT_ADMIN))
        .thenReturn(Future.succeededFuture(true));

    assertThat(deptAdminService.removeFromDepartment(orgId, userId, nodeId).succeeded()).isTrue();
    verify(keycloakUserService).removeUserScopes(userId, Scopes.DEPT_ADMIN);
  }

  @Test
  @DisplayName("a member who still administers another department keeps the scopes")
  void removalKeepsScopesWhileStillAdmin() {
    when(userDepartmentDAO.removeMembership(orgId, userId, nodeId))
        .thenReturn(Future.succeededFuture(true));
    when(userDepartmentDAO.getByUser(orgId, userId))
        .thenReturn(Future.succeededFuture(List.of(membership(otherNodeId, Role.DEPT_ADMIN))));

    assertThat(deptAdminService.removeFromDepartment(orgId, userId, nodeId).succeeded()).isTrue();
    verify(keycloakUserService, never()).removeUserScopes(any(), any());
  }

  @Test
  @DisplayName("removing a member from a department they are not in is not found")
  void removalFromUnknownDepartmentFails() {
    when(userDepartmentDAO.removeMembership(orgId, userId, nodeId))
        .thenReturn(Future.succeededFuture(false));

    assertThat(deptAdminService.removeFromDepartment(orgId, userId, nodeId).failed()).isTrue();
  }

  @Test
  @DisplayName("removing a member from the organisation removes the dept scopes from Keycloak")
  void memberRemovalRevokesScopes() {
    when(organizationUserDAO.deleteUserByOrgId(orgId, userId))
        .thenReturn(Future.succeededFuture(true));
    when(keycloakUserService.updateUserAttributes(eq(userId), anyMap()))
        .thenReturn(Future.succeededFuture(true));
    when(keycloakUserService.removeUserScopes(userId, Scopes.DEPT_ADMIN))
        .thenReturn(Future.succeededFuture(true));

    assertThat(membershipService.deleteOrganizationUser(orgId, userId).result()).isTrue();
    verify(keycloakUserService).removeUserScopes(userId, Scopes.DEPT_ADMIN);
  }

  @Test
  @DisplayName("a member that was not deleted leaves Keycloak untouched")
  void noRemovalNoRevoke() {
    when(organizationUserDAO.deleteUserByOrgId(orgId, userId))
        .thenReturn(Future.succeededFuture(false));

    assertThat(membershipService.deleteOrganizationUser(orgId, userId).result()).isFalse();
    verify(keycloakUserService, never()).removeUserScopes(any(), any());
  }
}

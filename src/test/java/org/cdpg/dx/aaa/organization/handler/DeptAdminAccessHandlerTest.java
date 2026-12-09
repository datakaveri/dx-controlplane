package org.cdpg.dx.aaa.organization.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import io.vertx.core.Handler;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.auth.User;
import io.vertx.ext.web.RoutingContext;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDepartmentDAO;
import org.cdpg.dx.aaa.organization.models.DeptAdminScope;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.models.OrganizationUser;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.service.DeptAdminScopeResolver;
import org.cdpg.dx.aaa.organization.service.OrganizationHierarchyService;
import org.cdpg.dx.auth.model.Scopes;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class DeptAdminAccessHandlerTest {

  @Mock private OrganizationUserDAO organizationUserDAO;
  @Mock private OrganizationUserDepartmentDAO userDepartmentDAO;
  @Mock private OrganizationHierarchyService hierarchyService;
  @Mock private RoutingContext ctx;
  @Mock private Handler<RoutingContext> scopeCheck;

  private DeptAdminAccessHandler guard;

  private final UUID orgId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final UUID adminNode = UUID.randomUUID();
  private final UUID childNode = UUID.randomUUID();
  private final UUID secondNode = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    guard =
        new DeptAdminAccessHandler(
            new DeptAdminScopeResolver(organizationUserDAO, userDepartmentDAO, hierarchyService),
            hierarchyService);
  }

  private JsonObject principal;

  private void givenPrincipal(JsonObject extraClaims) {
    principal =
        new JsonObject()
            .put("sub", userId.toString())
            .put("scopes", new JsonArray().add("data-access"))
            .mergeIn(extraClaims);
    when(ctx.user()).thenReturn(User.create(principal));
  }

  private OrganizationUser member(Role role) {
    return new OrganizationUser(
        UUID.randomUUID(), orgId, userId, "name", role, "title", "emp", null, "a@b.c", null, null);
  }

  private void givenAdministers(UUID... nodes) {
    when(userDepartmentDAO.getByUser(orgId, userId))
        .thenReturn(
            Future.succeededFuture(
                java.util.Arrays.stream(nodes)
                    .map(
                        n ->
                            new OrganizationUserDepartment(
                                UUID.randomUUID(), orgId, userId, n, Role.DEPT_ADMIN, null, null))
                    .toList()));
    when(hierarchyService.getOrganizationNodes(orgId))
        .thenReturn(
            Future.succeededFuture(
                List.of(
                    new OrganizationHierarchyNode(adminNode, orgId, null, "a", 1, "a", null, null),
                    new OrganizationHierarchyNode(
                        childNode, orgId, adminNode, "c", 2, "a.c", null, null),
                    new OrganizationHierarchyNode(
                        secondNode, orgId, null, "s", 1, "s", null, null))));
  }

  @Test
  @DisplayName("a dept_admin is granted the dept scopes with their department subtree published")
  void deptAdminGrantedScopes() {
    givenPrincipal(new JsonObject().put("organisation_id", orgId.toString()));
    when(organizationUserDAO.getByOrganizationIdAndUserId(orgId, userId))
        .thenReturn(Future.succeededFuture(member(Role.DEPT_ADMIN)));
    givenAdministers(adminNode);

    guard.withDeptScopes(scopeCheck).handle(ctx);

    ArgumentCaptor<DeptAdminScope> scope = ArgumentCaptor.forClass(DeptAdminScope.class);
    verify(ctx).put(eq(DeptAdminAccessHandler.DEPT_ADMIN_SCOPE_KEY), scope.capture());
    verify(scopeCheck).handle(ctx);
    assertThat(scope.getValue().organizationId()).isEqualTo(orgId);
    assertThat(scope.getValue().nodeIds()).containsExactly(adminNode, childNode);
    assertThat(principal.getJsonArray("scopes").getList())
        .containsExactlyInAnyOrderElementsOf(
            Stream.concat(
                    Stream.of("data-access"), Scopes.DEPT_ADMIN.stream())
                .toList());
  }

  @Test
  @DisplayName("a plain member reaches the scope check with only their token's scopes")
  void memberNotGranted() {
    givenPrincipal(new JsonObject().put("organisation_id", orgId.toString()));
    when(organizationUserDAO.getByOrganizationIdAndUserId(orgId, userId))
        .thenReturn(Future.succeededFuture(member(Role.USER)));

    guard.withDeptScopes(scopeCheck).handle(ctx);

    verify(scopeCheck).handle(ctx);
    verify(ctx, never()).put(any(), any());
    assertThat(principal.getJsonArray("scopes").getList()).containsExactly("data-access");
  }

  @Test
  @DisplayName("an org_admin is not granted the dept scopes")
  void orgAdminNotGranted() {
    givenPrincipal(new JsonObject().put("organisation_id", orgId.toString()));
    when(organizationUserDAO.getByOrganizationIdAndUserId(orgId, userId))
        .thenReturn(Future.succeededFuture(member(Role.ADMIN)));

    guard.withDeptScopes(scopeCheck).handle(ctx);

    verify(scopeCheck).handle(ctx);
    assertThat(principal.getJsonArray("scopes").getList()).containsExactly("data-access");
  }

  @Test
  @DisplayName("a caller with no organisation reaches the scope check without a membership lookup")
  void noOrganisationNotGranted() {
    givenPrincipal(new JsonObject());

    guard.withDeptScopes(scopeCheck).handle(ctx);

    verify(scopeCheck).handle(ctx);
    verifyNoInteractions(organizationUserDAO, userDepartmentDAO, hierarchyService);
  }

  @Test
  @DisplayName("a delegated principal is never granted the dept scopes")
  void delegateNotGranted() {
    givenPrincipal(
        new JsonObject()
            .put("organisation_id", orgId.toString())
            .put("delegatee_sub", UUID.randomUUID().toString()));

    guard.withDeptScopes(scopeCheck).handle(ctx);

    verify(scopeCheck).handle(ctx);
    verifyNoInteractions(organizationUserDAO, userDepartmentDAO, hierarchyService);
    assertThat(principal.getJsonArray("scopes").getList()).containsExactly("data-access");
  }

  @Test
  @DisplayName("a failed membership lookup fails the request instead of reaching the scope check")
  void lookupFailureFailsClosed() {
    givenPrincipal(new JsonObject().put("organisation_id", orgId.toString()));
    RuntimeException dbError = new RuntimeException("db down");
    when(organizationUserDAO.getByOrganizationIdAndUserId(orgId, userId))
        .thenReturn(Future.failedFuture(dbError));

    guard.withDeptScopes(scopeCheck).handle(ctx);

    verify(ctx).fail(dbError);
    verifyNoInteractions(scopeCheck);
  }

  @Test
  @DisplayName("a dept_admin of several departments gets the union of their subtrees")
  void severalDepartmentsPublishUnion() {
    givenPrincipal(new JsonObject().put("organisation_id", orgId.toString()));
    when(organizationUserDAO.getByOrganizationIdAndUserId(orgId, userId))
        .thenReturn(Future.succeededFuture(member(Role.DEPT_ADMIN)));
    givenAdministers(adminNode, secondNode);

    guard.withDeptScopes(scopeCheck).handle(ctx);

    ArgumentCaptor<DeptAdminScope> scope = ArgumentCaptor.forClass(DeptAdminScope.class);
    verify(ctx).put(eq(DeptAdminAccessHandler.DEPT_ADMIN_SCOPE_KEY), scope.capture());
    assertThat(scope.getValue().adminOfNodeIds()).containsExactlyInAnyOrder(adminNode, secondNode);
    assertThat(scope.getValue().nodeIds())
        .containsExactlyInAnyOrder(adminNode, childNode, secondNode);
  }

  @Test
  @DisplayName("a member who belongs to departments but administers none is not granted")
  void plainDepartmentMemberNotGranted() {
    givenPrincipal(new JsonObject().put("organisation_id", orgId.toString()));
    // organization_users.role says dept_admin, but no admin row survives (e.g. a deleted department).
    when(organizationUserDAO.getByOrganizationIdAndUserId(orgId, userId))
        .thenReturn(Future.succeededFuture(member(Role.DEPT_ADMIN)));
    when(userDepartmentDAO.getByUser(orgId, userId))
        .thenReturn(
            Future.succeededFuture(
                List.of(
                    new OrganizationUserDepartment(
                        UUID.randomUUID(), orgId, userId, adminNode, Role.USER, null, null))));

    guard.withDeptScopes(scopeCheck).handle(ctx);

    verify(scopeCheck).handle(ctx);
    verify(ctx, never()).put(any(), any());
  }
}

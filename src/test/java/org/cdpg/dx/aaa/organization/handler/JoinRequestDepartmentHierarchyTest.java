package org.cdpg.dx.aaa.organization.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import io.vertx.core.MultiMap;
import io.vertx.core.http.HttpServerRequest;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.auth.User;
import io.vertx.ext.web.RoutingContext;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.cdpg.dx.aaa.email.util.EmailComposer;
import org.cdpg.dx.aaa.organization.audit.OrganizationAuditHelper;
import org.cdpg.dx.aaa.organization.models.DepartmentCounts;
import org.cdpg.dx.aaa.organization.models.DeptAdminScope;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.models.OrganizationJoinRequest;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.service.OrganizationService;
import org.cdpg.dx.aaa.organization.util.DepartmentTree;
import org.cdpg.dx.aaa.user.service.UserService;
import org.cdpg.dx.common.URNGenerator;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.cdpg.dx.common.request.PaginatedRequest;
import org.cdpg.dx.common.response.ResponseBuilder;
import org.cdpg.dx.common.util.CpRoutingContextHelper;
import org.cdpg.dx.common.util.PaginationInfo;
import org.cdpg.dx.database.postgres.models.PaginatedResult;
import org.cdpg.dx.keycloak.config.KeycloakConstants;
import org.cdpg.dx.keycloak.service.KeycloakUserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/** Join request listings show the requested department with its hierarchy nested. */
class JoinRequestDepartmentHierarchyTest {

  private final OrganizationService organizationService = mock(OrganizationService.class);
  private final UserService userService = mock(UserService.class);
  private final DeptAdminAccessHandler deptAdminAccess = mock(DeptAdminAccessHandler.class);
  private final RoutingContext ctx = mock(RoutingContext.class);
  private final UUID userId = UUID.randomUUID();

  private final UUID org = UUID.randomUUID();
  private final UUID google = UUID.randomUUID();
  private final UUID engineering = UUID.randomUUID();
  private final UUID platform = UUID.randomUUID();
  private final UUID finance = UUID.randomUUID();
  private final UUID otherOrg = UUID.randomUUID();
  private final UUID otherDept = UUID.randomUUID();

  private MockedStatic<ResponseBuilder> responses;
  private MockedStatic<OrganizationAuditHelper> audit;
  private MockedStatic<CpRoutingContextHelper> routing;
  private OrganizationJoinRequestHandler handler;

  @BeforeEach
  void setUp() {
    responses = mockStatic(ResponseBuilder.class);
    audit = mockStatic(OrganizationAuditHelper.class);
    routing = mockStatic(CpRoutingContextHelper.class);
    handler =
        new OrganizationJoinRequestHandler(
            organizationService,
            userService,
            mock(KeycloakUserService.class),
            mock(EmailComposer.class),
            mock(URNGenerator.class),
            deptAdminAccess);
  }

  @AfterEach
  void tearDown() {
    responses.close();
    audit.close();
    routing.close();
  }

  private void principal(UUID organisationId) {
    User user = mock(User.class);
    JsonObject principal = new JsonObject().put(KeycloakConstants.CLAIM_SUB, userId.toString());
    if (organisationId != null) {
      principal.put(KeycloakConstants.ORGANISATION_ID, organisationId.toString());
    }
    when(user.principal()).thenReturn(principal);
    when(ctx.user()).thenReturn(user);
  }

  private static OrganizationHierarchyNode node(
      UUID id, UUID orgId, UUID parentId, String name, int level, String path) {
    return new OrganizationHierarchyNode(
        id, orgId, parentId, name, level, path, LocalDateTime.parse("2026-11-20T09:30"), null);
  }

  private DepartmentTree orgTree() {
    return new DepartmentTree(
        List.of(
            node(finance, org, null, "Finance", 1, "finance"),
            node(google, org, null, "Google", 1, "google"),
            node(engineering, org, google, "Engineering", 2, "google.engineering"),
            node(platform, org, engineering, "Platform", 3, "google.engineering.platform")),
        Map.of(engineering, new DepartmentCounts(1, 8), platform, new DepartmentCounts(0, 2)));
  }

  private OrganizationJoinRequest joinRequest(UUID orgId, UUID nodeId, Role role) {
    return new OrganizationJoinRequest(
        UUID.randomUUID(), orgId, userId, "Rahul", "pending", "job", "emp", "r@example.org",
        nodeId, LocalDateTime.parse("2026-11-20T09:30"), null, role, null);
  }

  private Object sentResult() {
    ArgumentCaptor<Object> result = ArgumentCaptor.forClass(Object.class);
    responses.verify(
        () -> ResponseBuilder.sendSuccess(eq(ctx), result.capture(), any(URNGenerator.class)));
    return result.getValue();
  }

  @Test
  @SuppressWarnings("unchecked")
  void consumerSeesEachRequestsDepartmentNestedFromOneLookup() {
    principal(null);
    when(organizationService.getOrganizationJoinRequestsByUser(userId))
        .thenReturn(
            Future.succeededFuture(
                List.of(
                    joinRequest(org, platform, Role.DEPT_ADMIN),
                    joinRequest(otherOrg, otherDept, Role.USER),
                    // a flat organisation: no department
                    joinRequest(UUID.randomUUID(), null, Role.USER))));
    when(organizationService.getDepartmentTrees(anyList()))
        .thenReturn(
            Future.succeededFuture(
                Map.of(
                    org,
                    orgTree(),
                    otherOrg,
                    new DepartmentTree(
                        List.of(node(otherDept, otherOrg, null, "Sales", 1, "sales")), Map.of()))));

    handler.getUserJoinOrganisationRequests(ctx);

    ArgumentCaptor<List<UUID>> orgIds = ArgumentCaptor.forClass(List.class);
    verify(organizationService).getDepartmentTrees(orgIds.capture());
    assertThat(orgIds.getValue()).containsExactlyInAnyOrder(org, otherOrg);

    List<JsonObject> result = (List<JsonObject>) sentResult();
    JsonObject department = result.get(0).getJsonObject("department");
    assertThat(department.getString("name")).isEqualTo("Platform");
    JsonObject top = department.getJsonObject("hierarchy");
    assertThat(top.getString("name")).isEqualTo("Google");
    JsonObject eng = top.getJsonArray("subDepartments").getJsonObject(0);
    assertThat(eng.getInteger("userCount")).isEqualTo(8);
    JsonObject plat = eng.getJsonArray("subDepartments").getJsonObject(0);
    assertThat(plat.getString("id")).isEqualTo(platform.toString());
    assertThat(plat.getJsonArray("subDepartments")).isEmpty();

    assertThat(result.get(1).getJsonObject("department").getJsonObject("hierarchy").getString("name"))
        .isEqualTo("Sales");
    assertThat(result.get(2).containsKey("department")).isFalse();
  }

  @Test
  void consumerWithoutDepartmentRequestsNeedsNoLookup() {
    principal(null);
    when(organizationService.getOrganizationJoinRequestsByUser(userId))
        .thenReturn(Future.succeededFuture(List.of(joinRequest(org, null, Role.USER))));

    handler.getUserJoinOrganisationRequests(ctx);

    verify(organizationService, never()).getDepartmentTrees(any());
    assertThat((List<?>) sentResult()).hasSize(1);
  }

  /** A dept_admin of Engineering (so also Platform below it), not of Google or Finance. */
  private DeptAdminScope engineeringAdmin() {
    return new DeptAdminScope(
        org, userId, List.of(engineering), List.of(engineering, platform), List.of(platform));
  }

  private void noQueryParams() {
    HttpServerRequest request = mock(HttpServerRequest.class);
    MultiMap none = MultiMap.caseInsensitiveMultiMap();
    when(request.params(any(Boolean.class))).thenReturn(none);
    when(request.params()).thenReturn(none);
    when(ctx.request()).thenReturn(request);
    when(ctx.queryParams()).thenReturn(none);
    when(ctx.queryParam(any())).thenReturn(List.of());
  }

  @Test
  @SuppressWarnings("unchecked")
  void deptAdminListIsLimitedToRequestsTheyCanApprove() {
    principal(org);
    noQueryParams();
    when(ctx.pathParam("id")).thenReturn(org.toString());
    when(ctx.get(DeptAdminAccessHandler.DEPT_ADMIN_SCOPE_KEY)).thenReturn(engineeringAdmin());
    when(deptAdminAccess.departmentNodeIds(ctx, org))
        .thenReturn(Future.succeededFuture(engineeringAdmin().nodeIdStrings()));
    when(organizationService.getOrganizationPendingJoinRequests(any()))
        .thenReturn(
            Future.succeededFuture(
                new PaginatedResult<>(
                    PaginationInfo.from(1, 10, 1),
                    List.of(joinRequest(org, platform, Role.DEPT_ADMIN)))));
    when(organizationService.getDepartmentTrees(List.of(org)))
        .thenReturn(Future.succeededFuture(Map.of(org, orgTree())));
    when(userService.enrichWithUserRoles(anyList(), any(), any()))
        .thenAnswer(
            inv -> {
              List<OrganizationJoinRequest> items = inv.getArgument(0);
              Function<OrganizationJoinRequest, JsonObject> mapper = inv.getArgument(2);
              return Future.succeededFuture(items.stream().map(mapper).toList());
            });

    handler.getDepartmentJoinRequests(ctx);

    ArgumentCaptor<PaginatedRequest> request = ArgumentCaptor.forClass(PaginatedRequest.class);
    verify(organizationService).getOrganizationPendingJoinRequests(request.capture());
    // Member requests anywhere in their subtree; dept_admin requests only strictly below
    // Engineering. Nothing for Google, Finance or Engineering's own admin role.
    assertThat((List<String>) request.getValue().filters().get("approval_scope"))
        .containsExactlyInAnyOrder(
            "member:" + engineering, "member:" + platform, "dept_admin:" + platform);
    assertThat(request.getValue().filters()).containsEntry("organization_id", org.toString());

    ArgumentCaptor<Object> result = ArgumentCaptor.forClass(Object.class);
    responses.verify(
        () ->
            ResponseBuilder.sendSuccess(
                eq(ctx), result.capture(), any(PaginationInfo.class), any(URNGenerator.class)));
    JsonObject department =
        ((List<JsonObject>) result.getValue()).getFirst().getJsonObject("department");
    assertThat(department.getJsonObject("hierarchy").getString("name")).isEqualTo("Google");
  }

  @Test
  void deptAdminCannotListAnotherOrganisationsRequests() {
    principal(org);
    when(ctx.pathParam("id")).thenReturn(otherOrg.toString());
    when(ctx.get(DeptAdminAccessHandler.DEPT_ADMIN_SCOPE_KEY)).thenReturn(engineeringAdmin());

    handler.getDepartmentJoinRequests(ctx);

    ArgumentCaptor<Throwable> failure = ArgumentCaptor.forClass(Throwable.class);
    verify(ctx).fail(failure.capture());
    assertThat(failure.getValue()).isInstanceOf(DxForbiddenException.class);
    verify(organizationService, never()).getOrganizationPendingJoinRequests(any());
  }

  @Test
  void nonDeptAdminCannotUseTheDepartmentList() {
    principal(org);
    when(ctx.pathParam("id")).thenReturn(org.toString());

    handler.getDepartmentJoinRequests(ctx);

    ArgumentCaptor<Throwable> failure = ArgumentCaptor.forClass(Throwable.class);
    verify(ctx).fail(failure.capture());
    assertThat(failure.getValue()).isInstanceOf(DxForbiddenException.class);
  }

  @Test
  void departmentOutsideTheirSubtreeIsRefused() {
    principal(org);
    when(ctx.pathParam("id")).thenReturn(org.toString());
    when(ctx.get(DeptAdminAccessHandler.DEPT_ADMIN_SCOPE_KEY)).thenReturn(engineeringAdmin());
    DxForbiddenException outside =
        new DxForbiddenException("Department is outside the departments you administer");
    when(deptAdminAccess.departmentNodeIds(ctx, org)).thenReturn(Future.failedFuture(outside));

    handler.getDepartmentJoinRequests(ctx);

    verify(ctx).fail(outside);
    verify(organizationService, never()).getOrganizationPendingJoinRequests(any());
  }
}

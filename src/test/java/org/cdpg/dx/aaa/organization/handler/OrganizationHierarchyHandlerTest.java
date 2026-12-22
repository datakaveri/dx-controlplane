package org.cdpg.dx.aaa.organization.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.auth.User;
import io.vertx.ext.web.RequestBody;
import io.vertx.ext.web.RoutingContext;
import java.util.Arrays;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.cdpg.dx.aaa.organization.audit.OrganizationAuditHelper;
import org.cdpg.dx.aaa.organization.models.DepartmentCounts;
import org.cdpg.dx.aaa.organization.models.DepartmentDeletion;
import org.cdpg.dx.aaa.organization.models.DepartmentDeletion.AffectedRequest;
import org.cdpg.dx.aaa.organization.models.DeptAdminScope;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.models.ProposedDepartmentNode;
import org.cdpg.dx.aaa.organization.service.OrganizationService;
import org.cdpg.dx.aaa.organization.util.DepartmentTree;
import org.cdpg.dx.common.URNGenerator;
import org.cdpg.dx.common.exception.DxBadRequestException;
import org.cdpg.dx.common.exception.DxConflictException;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.cdpg.dx.common.exception.DxNotFoundException;
import org.cdpg.dx.common.response.ResponseBuilder;
import org.cdpg.dx.common.util.CpRoutingContextHelper;
import org.cdpg.dx.keycloak.config.KeycloakConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockedStatic;
import org.mockito.junit.jupiter.MockitoExtension;

/** The org_admin department reads only serve the caller's own organisation. */
@ExtendWith(MockitoExtension.class)
class OrganizationHierarchyHandlerTest {

  @Mock private OrganizationService organizationService;
  @Mock private URNGenerator urnGenerator;
  @Mock private RoutingContext ctx;
  @Mock private User user;

  private MockedStatic<ResponseBuilder> responseBuilder;
  private MockedStatic<OrganizationAuditHelper> auditHelper;
  private MockedStatic<CpRoutingContextHelper> routingHelper;

  private OrganizationHierarchyHandler handler;
  private final UUID ownOrgId = UUID.randomUUID();
  private final UUID otherOrgId = UUID.randomUUID();
  private final UUID departmentId = UUID.randomUUID();

  @BeforeEach
  void setUp() {
    responseBuilder = mockStatic(ResponseBuilder.class);
    auditHelper = mockStatic(OrganizationAuditHelper.class);
    routingHelper = mockStatic(CpRoutingContextHelper.class);
    handler = new OrganizationHierarchyHandler(organizationService, urnGenerator);

    lenient().when(ctx.user()).thenReturn(user);
    lenient()
        .when(user.principal())
        .thenReturn(
            new JsonObject()
                .put(KeycloakConstants.CLAIM_SUB, UUID.randomUUID().toString())
                .put(KeycloakConstants.ORGANISATION_ID, ownOrgId.toString()));
    lenient().when(ctx.pathParam("department_id")).thenReturn(departmentId.toString());
  }

  @AfterEach
  void tearDown() {
    responseBuilder.close();
    auditHelper.close();
    routingHelper.close();
  }

  private List<Consumer<RoutingContext>> allReads() {
    return List.of(
        handler::getHierarchyNodes,
        handler::getHierarchyNode,
        handler::getHierarchyNodeChildren,
        handler::getHierarchyNodeDescendants);
  }

  private Throwable failure() {
    ArgumentCaptor<Throwable> captor = ArgumentCaptor.forClass(Throwable.class);
    verify(ctx).fail(captor.capture());
    return captor.getValue();
  }

  @Test
  void everyReadRejectsAnotherOrganisation() {
    when(ctx.pathParam("organization_id")).thenReturn(otherOrgId.toString());

    for (Consumer<RoutingContext> read : allReads()) {
      org.mockito.Mockito.clearInvocations(ctx);
      read.accept(ctx);
      assertThat(failure()).isInstanceOf(DxForbiddenException.class);
    }
    verifyNoInteractions(organizationService);
  }

  @Test
  void rejectsCallerWithoutAnOrganisation() {
    when(user.principal())
        .thenReturn(new JsonObject().put(KeycloakConstants.CLAIM_SUB, UUID.randomUUID().toString()));
    when(ctx.pathParam("organization_id")).thenReturn(ownOrgId.toString());

    handler.getHierarchyNodes(ctx);

    assertThat(failure()).isInstanceOf(DxForbiddenException.class);
    verifyNoInteractions(organizationService);
  }

  @Test
  void invalidOrganisationIdIsBadRequest() {
    when(ctx.pathParam("organization_id")).thenReturn("not-a-uuid");

    handler.getHierarchyNodes(ctx);

    assertThat(failure()).isInstanceOf(DxBadRequestException.class);
    verifyNoInteractions(organizationService);
  }

  @Test
  void invalidDepartmentIdIsBadRequest() {
    when(ctx.pathParam("organization_id")).thenReturn(ownOrgId.toString());
    when(ctx.pathParam("department_id")).thenReturn("not-a-uuid");

    handler.getHierarchyNodeChildren(ctx);

    assertThat(failure()).isInstanceOf(DxBadRequestException.class);
    verifyNoInteractions(organizationService);
  }

  @Test
  void ownOrganisationIsServed() {
    when(ctx.pathParam("organization_id")).thenReturn(ownOrgId.toString());
    when(organizationService.getDepartmentTrees(List.of(ownOrgId)))
        .thenReturn(Future.succeededFuture(Map.of()));
    when(organizationService.getHierarchyNodeChildren(ownOrgId, departmentId))
        .thenReturn(Future.succeededFuture(List.of()));
    when(organizationService.getHierarchyNodeDescendants(ownOrgId, departmentId))
        .thenReturn(Future.succeededFuture(List.of()));

    handler.getHierarchyNodes(ctx);
    handler.getHierarchyNodeChildren(ctx);
    handler.getHierarchyNodeDescendants(ctx);

    verify(organizationService).getDepartmentTrees(List.of(ownOrgId));
    verify(organizationService).getHierarchyNodeChildren(ownOrgId, departmentId);
    verify(organizationService).getHierarchyNodeDescendants(ownOrgId, departmentId);
    verify(ctx, org.mockito.Mockito.never()).fail(any(Throwable.class));
  }

  private static OrganizationHierarchyNode node(
      UUID id, UUID orgId, UUID parentId, String name, int level, String path) {
    return new OrganizationHierarchyNode(
        id, orgId, parentId, name, level, path, LocalDateTime.parse("2026-11-20T09:30"), null);
  }

  @SuppressWarnings("unchecked")
  private List<JsonObject> sentList() {
    ArgumentCaptor<Object> result = ArgumentCaptor.forClass(Object.class);
    responseBuilder.verify(
        () -> ResponseBuilder.sendSuccess(eq(ctx), result.capture(), any(URNGenerator.class)));
    return (List<JsonObject>) result.getValue();
  }

  @Test
  void unknownDepartmentIsNotFound() {
    when(ctx.pathParam("organization_id")).thenReturn(ownOrgId.toString());
    when(organizationService.getHierarchyNode(ownOrgId, departmentId))
        .thenReturn(Future.succeededFuture(null));

    handler.getHierarchyNode(ctx);

    assertThat(failure()).isInstanceOf(DxNotFoundException.class);
    responseBuilder.verifyNoInteractions();
  }

  @Test
  void departmentsAreListedAsANestedTree() {
    UUID google = UUID.randomUUID();
    UUID engineering = UUID.randomUUID();
    UUID finance = UUID.randomUUID();
    when(ctx.pathParam("organization_id")).thenReturn(ownOrgId.toString());
    when(organizationService.getDepartmentTrees(List.of(ownOrgId)))
        .thenReturn(
            Future.succeededFuture(
                Map.of(
                    ownOrgId,
                    new DepartmentTree(
                        List.of(
                            node(finance, ownOrgId, null, "Finance", 1, "finance"),
                            node(google, ownOrgId, null, "Google", 1, "google"),
                            node(engineering, ownOrgId, google, "Engineering", 2, "google.engineering")),
                        Map.of(engineering, new DepartmentCounts(1, 4))))));

    handler.getHierarchyNodes(ctx);

    List<JsonObject> roots = sentList();
    assertThat(roots).extracting(r -> r.getString("name")).containsExactly("Finance", "Google");
    JsonObject eng = roots.get(1).getJsonArray("subDepartments").getJsonObject(0);
    assertThat(eng.getString("name")).isEqualTo("Engineering");
    assertThat(eng.getInteger("adminCount")).isEqualTo(1);
    assertThat(eng.getInteger("userCount")).isEqualTo(4);
    assertThat(roots.get(0).getJsonArray("subDepartments")).isEmpty();
  }

  @Test
  void organisationWithoutDepartmentsListsNone() {
    when(ctx.pathParam("organization_id")).thenReturn(ownOrgId.toString());
    when(organizationService.getDepartmentTrees(List.of(ownOrgId)))
        .thenReturn(Future.succeededFuture(Map.of()));

    handler.getHierarchyNodes(ctx);

    assertThat(sentList()).isEmpty();
  }

  @Test
  void deptAdminSeesTheDepartmentsTheyAdministerAsTrees() {
    UUID google = UUID.randomUUID();
    UUID engineering = UUID.randomUUID();
    UUID platform = UUID.randomUUID();
    UUID finance = UUID.randomUUID();
    when(ctx.pathParam("organization_id")).thenReturn(ownOrgId.toString());
    // Administers Engineering (and so Platform below it), not Google or Finance.
    when(ctx.get(DeptAdminAccessHandler.DEPT_ADMIN_SCOPE_KEY))
        .thenReturn(
            new DeptAdminScope(
                ownOrgId,
                UUID.randomUUID(),
                List.of(engineering),
                List.of(engineering, platform),
                List.of(platform)));
    when(organizationService.getDepartmentTrees(List.of(ownOrgId)))
        .thenReturn(
            Future.succeededFuture(
                Map.of(
                    ownOrgId,
                    new DepartmentTree(
                        List.of(
                            node(finance, ownOrgId, null, "Finance", 1, "finance"),
                            node(google, ownOrgId, null, "Google", 1, "google"),
                            node(engineering, ownOrgId, google, "Engineering", 2, "google.engineering"),
                            node(platform, ownOrgId, engineering, "Platform", 3,
                                "google.engineering.platform")),
                        Map.of()))));

    handler.getDepartmentHierarchy(ctx);

    List<JsonObject> roots = sentList();
    assertThat(roots).extracting(r -> r.getString("name")).containsExactly("Engineering");
    assertThat(roots.getFirst().getJsonArray("subDepartments").getJsonObject(0).getString("name"))
        .isEqualTo("Platform");
  }

  @Test
  void deletesADepartmentOfTheOwnOrganisation() {
    when(ctx.pathParam("organization_id")).thenReturn(ownOrgId.toString());
    UUID child = UUID.randomUUID();
    AffectedRequest join1 = affected(departmentId, null);
    AffectedRequest join2 = affected(child, null);
    AffectedRequest provider = affected(child, null);
    AffectedRequest deptAdmin = affected(child, "dept_admin");
    AffectedRequest member = affected(departmentId, "member");
    when(organizationService.deleteDepartment(ownOrgId, departmentId))
        .thenReturn(
            Future.succeededFuture(
                new DepartmentDeletion(
                    true,
                    0,
                    List.of(departmentId, child),
                    List.of(join1, join2),
                    List.of(provider),
                    List.of(deptAdmin, member))));

    handler.deleteDepartment(ctx);

    ArgumentCaptor<Object> result = ArgumentCaptor.forClass(Object.class);
    responseBuilder.verify(
        () ->
            ResponseBuilder.sendSuccess(
                eq(ctx), eq("Department deleted successfully"), result.capture(), any(URNGenerator.class)));
    JsonObject json = (JsonObject) result.getValue();
    assertThat(json.getJsonArray("deletedDepartmentIds"))
        .containsExactly(departmentId.toString(), child.toString());
    assertThat(json.getInteger("rejectedJoinRequests")).isEqualTo(2);
    assertThat(json.getInteger("rejectedProviderRequests")).isEqualTo(1);
    verify(ctx, org.mockito.Mockito.never()).fail(any(Throwable.class));

    // One record for the department, one per request it closed.
    ArgumentCaptor<JsonObject> contexts = ArgumentCaptor.forClass(JsonObject.class);
    auditHelper.verify(
        () ->
            OrganizationAuditHelper.buildOrganisationAudit(
                eq(ctx), any(JsonObject.class), any(), contexts.capture()),
        org.mockito.Mockito.times(6));
    assertThat(contexts.getAllValues())
        .extracting(c -> c.getString("event"))
        .containsExactly(
            "department.deleted",
            "org_join_request.rejected",
            "org_join_request.rejected",
            "provider_request.rejected",
            "dept_admin_request.deleted",
            "dept_member_request.deleted");
    JsonObject first = contexts.getAllValues().get(0);
    assertThat(first.getString("nodeId")).isEqualTo(departmentId.toString());
    JsonObject rejected = contexts.getAllValues().get(2);
    assertThat(rejected.getString("requestId")).isEqualTo(join2.id().toString());
    assertThat(rejected.getString("requesterId")).isEqualTo(join2.userId().toString());
    assertThat(rejected.getString("organizationId")).isEqualTo(ownOrgId.toString());
    assertThat(rejected.getString("nodeId")).isEqualTo(child.toString());
    assertThat(rejected.getString("status")).isEqualTo("rejected");
    assertThat(contexts.getAllValues().get(4).containsKey("status")).isFalse();
  }

  private static AffectedRequest affected(UUID nodeId, String role) {
    return new AffectedRequest(UUID.randomUUID(), UUID.randomUUID(), nodeId, role);
  }

  @Test
  void deleteRefusalIsPassedOn() {
    when(ctx.pathParam("organization_id")).thenReturn(ownOrgId.toString());
    DxConflictException conflict = new DxConflictException("users belong to it");
    when(organizationService.deleteDepartment(ownOrgId, departmentId))
        .thenReturn(Future.failedFuture(conflict));

    handler.deleteDepartment(ctx);

    assertThat(failure()).isSameAs(conflict);
  }

  @Test
  void cannotDeleteADepartmentOfAnotherOrganisation() {
    when(ctx.pathParam("organization_id")).thenReturn(otherOrgId.toString());

    handler.deleteDepartment(ctx);

    assertThat(failure()).isInstanceOf(DxForbiddenException.class);
    verifyNoInteractions(organizationService);
  }

  @Test
  void deleteWithAnInvalidDepartmentIdIsBadRequest() {
    when(ctx.pathParam("organization_id")).thenReturn(ownOrgId.toString());
    when(ctx.pathParam("department_id")).thenReturn("not-a-uuid");

    handler.deleteDepartment(ctx);

    assertThat(failure()).isInstanceOf(DxBadRequestException.class);
    verifyNoInteractions(organizationService);
  }

  private void body(JsonObject json) {
    RequestBody body = mock(RequestBody.class);
    when(body.asJsonObject()).thenReturn(json);
    when(ctx.body()).thenReturn(body);
  }

  @Test
  void addsDepartmentsUnderTheGivenParent() {
    when(ctx.pathParam("organization_id")).thenReturn(ownOrgId.toString());
    body(
        new JsonObject()
            .put("parentDepartmentId", departmentId.toString())
            .put("departments", new JsonArray().add(new JsonObject().put("name", "Audit"))));
    List<ProposedDepartmentNode> audit = List.of(new ProposedDepartmentNode("Audit", null));
    when(organizationService.addDepartments(ownOrgId, departmentId, audit))
        .thenReturn(Future.succeededFuture(List.of()));

    handler.addDepartments(ctx);

    verify(organizationService).addDepartments(ownOrgId, departmentId, audit);
    responseBuilder.verify(
        () -> ResponseBuilder.sendCreated(any(), anyString(), any(), any()));
  }

  @Test
  void addedDepartmentsAreReturnedAsANestedTree() {
    when(ctx.pathParam("organization_id")).thenReturn(ownOrgId.toString());
    body(
        new JsonObject()
            .put("parentDepartmentId", departmentId.toString())
            .put("departments", new JsonArray().add(new JsonObject().put("name", "Audit"))));
    UUID audit = UUID.randomUUID();
    UUID internal = UUID.randomUUID();
    LocalDateTime now = LocalDateTime.parse("2026-12-21T09:30");
    // The parent they were added under is not among the created departments.
    when(organizationService.addDepartments(eq(ownOrgId), eq(departmentId), any()))
        .thenReturn(
            Future.succeededFuture(
                List.of(
                    new OrganizationHierarchyNode(
                        audit, ownOrgId, departmentId, "Audit", 2, "finance.audit", now, now),
                    new OrganizationHierarchyNode(
                        internal, ownOrgId, audit, "Internal", 3, "finance.audit.internal", now,
                        now))));

    handler.addDepartments(ctx);

    ArgumentCaptor<Object> result = ArgumentCaptor.forClass(Object.class);
    responseBuilder.verify(
        () -> ResponseBuilder.sendCreated(any(), anyString(), result.capture(), any()));
    JsonObject nested =
        new JsonObject()
            .put("id", internal.toString())
            .put("name", "Internal")
            .put("path", "finance.audit.internal")
            .put("level", 3)
            .put("createdAt", now.toString())
            .put("adminCount", 0)
            .put("userCount", 0)
            .put("subDepartments", new JsonArray());
    JsonObject root =
        new JsonObject()
            .put("id", audit.toString())
            .put("name", "Audit")
            .put("path", "finance.audit")
            .put("level", 2)
            .put("createdAt", now.toString())
            .put("adminCount", 0)
            .put("userCount", 0)
            .put("subDepartments", new JsonArray().add(nested));
    assertThat(result.getValue()).isEqualTo(List.of(root));
  }

  @Test
  void cannotAddDepartmentsToAnotherOrganisation() {
    when(ctx.pathParam("organization_id")).thenReturn(otherOrgId.toString());

    handler.addDepartments(ctx);

    assertThat(failure()).isInstanceOf(DxForbiddenException.class);
    verifyNoInteractions(organizationService);
  }

  @Test
  void invalidAdditionsAreBadRequests() {
    when(ctx.pathParam("organization_id")).thenReturn(ownOrgId.toString());
    JsonArray audit = new JsonArray().add(new JsonObject().put("name", "Audit"));

    for (JsonObject invalid :
        Arrays.asList(
            null,
            new JsonObject(),
            new JsonObject().put("departments", new JsonArray()),
            new JsonObject().put("departments", "Audit"),
            new JsonObject().put("departments", new JsonArray().add("Audit")),
            new JsonObject().put("departments", audit).put("parentDepartmentId", "nope"))) {
      org.mockito.Mockito.clearInvocations(ctx);
      body(invalid);
      handler.addDepartments(ctx);
      assertThat(failure()).isInstanceOf(DxBadRequestException.class);
    }
    verifyNoInteractions(organizationService);
  }
}

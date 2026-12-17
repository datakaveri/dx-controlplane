package org.cdpg.dx.aaa.organization.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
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
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.cdpg.dx.aaa.organization.audit.OrganizationAuditHelper;
import org.cdpg.dx.aaa.organization.models.ProposedDepartmentNode;
import org.cdpg.dx.aaa.organization.service.OrganizationService;
import org.cdpg.dx.common.URNGenerator;
import org.cdpg.dx.common.exception.DxBadRequestException;
import org.cdpg.dx.common.exception.DxForbiddenException;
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
    when(organizationService.getHierarchyNodes(ownOrgId)).thenReturn(Future.succeededFuture(List.of()));
    when(organizationService.getHierarchyNodeChildren(ownOrgId, departmentId))
        .thenReturn(Future.succeededFuture(List.of()));
    when(organizationService.getHierarchyNodeDescendants(ownOrgId, departmentId))
        .thenReturn(Future.succeededFuture(List.of()));

    handler.getHierarchyNodes(ctx);
    handler.getHierarchyNodeChildren(ctx);
    handler.getHierarchyNodeDescendants(ctx);

    verify(organizationService).getHierarchyNodes(ownOrgId);
    verify(organizationService).getHierarchyNodeChildren(ownOrgId, departmentId);
    verify(organizationService).getHierarchyNodeDescendants(ownOrgId, departmentId);
    verify(ctx, org.mockito.Mockito.never()).fail(any(Throwable.class));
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

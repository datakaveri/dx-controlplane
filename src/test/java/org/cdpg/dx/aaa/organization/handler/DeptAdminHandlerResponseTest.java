package org.cdpg.dx.aaa.organization.handler;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;
import io.vertx.core.json.jackson.DatabindCodec;
import io.vertx.ext.auth.User;
import io.vertx.ext.web.RequestBody;
import io.vertx.ext.web.RoutingContext;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.audit.OrganizationAuditHelper;
import org.cdpg.dx.aaa.organization.models.DepartmentMembershipRequest;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.service.OrganizationService;
import org.cdpg.dx.aaa.user.service.UserService;
import org.cdpg.dx.common.URNGenerator;
import org.cdpg.dx.common.model.DxUser;
import org.cdpg.dx.common.response.ResponseBuilder;
import org.cdpg.dx.common.util.CpRoutingContextHelper;
import org.cdpg.dx.keycloak.config.KeycloakConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

/** Department membership responses carry the user's and the department's details. */
class DeptAdminHandlerResponseTest {

  private final OrganizationService organizationService = mock(OrganizationService.class);
  private final UserService userService = mock(UserService.class);
  private final RoutingContext ctx = mock(RoutingContext.class);
  private final UUID orgId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final UUID finance = UUID.randomUUID();

  private MockedStatic<ResponseBuilder> responses;
  private MockedStatic<OrganizationAuditHelper> audit;
  private MockedStatic<CpRoutingContextHelper> routing;
  private DeptAdminHandler handler;

  /** As the API server does at startup. */
  @BeforeAll
  static void configureJackson() {
    DatabindCodec.mapper()
        .registerModule(new JavaTimeModule())
        .configure(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS, false);
  }

  @BeforeEach
  void setUp() {
    responses = mockStatic(ResponseBuilder.class);
    audit = mockStatic(OrganizationAuditHelper.class);
    routing = mockStatic(CpRoutingContextHelper.class);
    handler =
        new DeptAdminHandler(
            organizationService,
            userService,
            mock(URNGenerator.class),
            mock(DeptAdminAccessHandler.class));

    User user = mock(User.class);
    when(user.principal())
        .thenReturn(
            new JsonObject()
                .put(KeycloakConstants.CLAIM_SUB, userId.toString())
                .put(KeycloakConstants.ORGANISATION_ID, orgId.toString()));
    when(ctx.user()).thenReturn(user);
    when(ctx.pathParam("organization_id")).thenReturn(orgId.toString());
    lenient().when(ctx.pathParam("user_id")).thenReturn(userId.toString());
    RequestBody body = mock(RequestBody.class);
    when(body.asJsonObject())
        .thenReturn(new JsonObject().put("departmentId", finance.toString()));
    when(ctx.body()).thenReturn(body);

    when(organizationService.getHierarchyNodesByOrganizationIds(List.of(orgId)))
        .thenReturn(
            Future.succeededFuture(
                Map.of(
                    orgId,
                    List.of(
                        new OrganizationHierarchyNode(
                            finance, orgId, null, "Finance", 1, "finance", null, null)))));
    DxUser alice = mockUser();
    when(userService.getUserInfoByID(userId)).thenReturn(Future.succeededFuture(alice));
  }

  private DxUser mockUser() {
    return new DxUser(
        List.of(), orgId.toString(), "Org", userId, true, true, "Alice Rao", "alice", "Alice",
        "Rao", "alice@example.com", List.of(), null, null, null, null, null, null, true, null,
        null, null, null, null);
  }

  @AfterEach
  void tearDown() {
    responses.close();
    audit.close();
    routing.close();
  }

  private DepartmentMembershipRequest request() {
    return new DepartmentMembershipRequest(
        UUID.randomUUID(), orgId, userId, finance, Role.USER, null, "pending", null, null);
  }

  private Object sent() {
    ArgumentCaptor<Object> result = ArgumentCaptor.forClass(Object.class);
    responses.verify(
        () -> ResponseBuilder.sendSuccess(eq(ctx), result.capture(), any(URNGenerator.class)));
    return result.getValue();
  }

  private void assertDetails(JsonObject json) {
    assertThat(json.getJsonObject("user"))
        .isEqualTo(
            new JsonObject()
                .put("id", userId.toString())
                .put("name", "Alice Rao")
                .put("first_name", "Alice")
                .put("last_name", "Rao")
                .put("email", "alice@example.com"));
    assertThat(json.getJsonObject("department").getString("name")).isEqualTo("Finance");
  }

  @Test
  void createdRequestHasUserAndDepartment() {
    when(organizationService.createMembershipRequest(orgId, userId, finance, Role.USER, null))
        .thenReturn(Future.succeededFuture(request()));

    handler.createMembershipRequest(ctx);

    JsonObject json = (JsonObject) sent();
    assertDetails(json);
    assertThat(json.getString("user_id")).isEqualTo(userId.toString());
  }

  @Test
  void createdRequestIsStillReturnedWhenLookupsFail() {
    when(organizationService.createMembershipRequest(orgId, userId, finance, Role.USER, null))
        .thenReturn(Future.succeededFuture(request()));
    when(userService.getUserInfoByID(userId)).thenReturn(Future.failedFuture("keycloak down"));
    when(organizationService.getHierarchyNodesByOrganizationIds(any()))
        .thenReturn(Future.failedFuture("db down"));

    handler.createMembershipRequest(ctx);

    JsonObject json = (JsonObject) sent();
    assertThat(json.getString("status")).isEqualTo("pending");
    assertThat(json.containsKey("user")).isFalse();
    assertThat(json.containsKey("department")).isFalse();
  }

  @Test
  void assignedDeptAdminHasUserAndDepartment() {
    when(organizationService.assignDeptAdmin(orgId, userId, userId, finance))
        .thenReturn(
            Future.succeededFuture(
                new OrganizationUserDepartment(
                    UUID.randomUUID(), orgId, userId, finance, Role.DEPT_ADMIN,
                    LocalDateTime.parse("2026-12-17T10:00:01"), null)));

    handler.assignDeptAdmin(ctx);

    JsonObject json = (JsonObject) sent();
    assertDetails(json);
    assertThat(json.getString("nodeId")).isEqualTo(finance.toString());
    assertThat(json.getString("createdAt")).isEqualTo("2026-12-17T10:00:01");
  }

  @Test
  void myRequestsHaveUserAndDepartment() {
    when(organizationService.getUserMembershipRequests(userId))
        .thenReturn(Future.succeededFuture(List.of(request())));

    handler.getUserMembershipRequests(ctx);

    assertDetails((JsonObject) ((List<?>) sent()).getFirst());
  }
}

package org.cdpg.dx.auditing.v2.util;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;

import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.RoutingContext;
import java.util.UUID;
import org.cdpg.dx.aaa.credit.models.CreditRequestAuditOperation;
import org.cdpg.dx.aaa.credit.util.CreditRequestAuditLogHelper;
import org.cdpg.dx.aaa.organization.audit.OrganizationAuditHelper;
import org.cdpg.dx.aaa.organization.models.OrganisationAuditOperation;
import org.cdpg.dx.acl.accessRequest.dao.model.AccessRequestDto;
import org.cdpg.dx.acl.accessRequest.model.AccessRequestAuditOperation;
import org.cdpg.dx.acl.accessRequest.util.AccessRequestAuditLogHelper;
import org.cdpg.dx.auditing.v2.model.UserActivityAuditLogBuilder;
import org.cdpg.dx.auditing.v2.util.DashboardAuditContext.Event;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class DashboardAuditContextTest {

  private final RoutingContext ctx = mock(RoutingContext.class);
  private MockedStatic<AuditLogHelper> base;

  @BeforeEach
  void stubBaseAudit() {
    base = mockStatic(AuditLogHelper.class);
    base.when(() -> AuditLogHelper.createBaseAudit(any()))
        .thenAnswer(inv -> new UserActivityAuditLogBuilder.Builder().withContext(new JsonObject()));
  }

  @AfterEach
  void close() {
    base.close();
  }

  @Test
  void keepsSetKeysAndDropsEmptyOnes() {
    UUID id = UUID.randomUUID();
    JsonObject json =
        DashboardAuditContext.event("org_join_request.created")
            .requestId(id)
            .status("pending")
            .requesterId(null)
            .organizationName(" ")
            .nodeId(id)
            .toJson();

    assertThat(json.getMap())
        .containsOnlyKeys("event", "requestId", "status", "nodeId")
        .containsEntry("requestId", id.toString())
        .containsEntry("nodeId", id.toString());
  }

  @Test
  void decidedMapsGrantedToApprovedAndElseRejected() {
    assertThat(Event.decided(Event.COMPUTE_REQUEST, "granted"))
        .isEqualTo("compute_request.approved");
    assertThat(Event.decided(Event.ACCESS_REQUEST, "GRANTED")).isEqualTo("access_request.approved");
    assertThat(Event.decided(Event.PROVIDER_REQUEST, "rejected"))
        .isEqualTo("provider_request.rejected");
  }

  @Test
  void organisationAuditKeepsActionAndRequestIdAndAddsContext() {
    UUID id = UUID.randomUUID();
    JsonObject body = new JsonObject().put("id", id.toString());
    JsonObject context = DashboardAuditContext.event("org_join_request.created").toJson();

    JsonObject before =
        OrganizationAuditHelper.buildOrganisationAudit(
                ctx, body, OrganisationAuditOperation.REQUEST_ORG_JOIN)
            .toJson();
    JsonObject after =
        OrganizationAuditHelper.buildOrganisationAudit(
                ctx, body, OrganisationAuditOperation.REQUEST_ORG_JOIN, context)
            .toJson();

    assertThat(before.getJsonObject("context")).isEqualTo(new JsonObject());
    assertThat(after.getJsonObject("context")).isEqualTo(context);
    assertSameExceptContext(before, after);
    assertThat(after.getString("action")).isEqualTo("Request for joining an organisation");
    assertThat(after.getString("request_id")).isEqualTo(id.toString());
  }

  @Test
  void computeAuditKeepsActionAndRequestIdAndAddsContext() {
    UUID id = UUID.randomUUID();
    JsonObject body = new JsonObject().put("id", id.toString());
    JsonObject context = DashboardAuditContext.event("compute_request.reopened").toJson();

    JsonObject before =
        CreditRequestAuditLogHelper.buildAudit(
                ctx, body, CreditRequestAuditOperation.REQUEST_COMPUTE)
            .toJson();
    JsonObject after =
        CreditRequestAuditLogHelper.buildAudit(
                ctx, body, CreditRequestAuditOperation.REQUEST_COMPUTE, context)
            .toJson();

    assertThat(before.getJsonObject("context")).isEqualTo(new JsonObject());
    assertThat(after.getJsonObject("context")).isEqualTo(context);
    assertSameExceptContext(before, after);
    assertThat(after.getString("action")).isEqualTo("Request for compute role");
    assertThat(after.getString("request_id")).isEqualTo(id.toString());
  }

  @Test
  void accessAuditKeepsActionAndRequestIdAndAddsContext() {
    UUID id = UUID.randomUUID();
    AccessRequestDto dto = new AccessRequestDto();
    dto.setRequestId(id.toString());
    dto.setItemId(UUID.randomUUID().toString());
    JsonObject context = DashboardAuditContext.event("access_request.revoked").toJson();

    JsonObject before =
        AccessRequestAuditLogHelper.buildAudit(ctx, dto, AccessRequestAuditOperation.REVOKE)
            .toJson();
    JsonObject after =
        AccessRequestAuditLogHelper.buildAudit(
                ctx, dto, AccessRequestAuditOperation.REVOKE, context)
            .toJson();

    assertThat(before.getJsonObject("context")).isEqualTo(new JsonObject());
    assertThat(after.getJsonObject("context")).isEqualTo(context);
    assertSameExceptContext(before, after);
    assertThat(after.getString("action")).isEqualTo("Download Access Revoked");
    assertThat(after.getString("request_id")).isEqualTo(id.toString());
    assertThat(after.getString("log_type")).isEqualTo("ASSET");
  }

  private static void assertSameExceptContext(JsonObject before, JsonObject after) {
    JsonObject a = before.copy();
    JsonObject b = after.copy();
    a.remove("context");
    b.remove("context");
    a.remove("id");
    b.remove("id");
    assertThat(b).isEqualTo(a);
  }
}

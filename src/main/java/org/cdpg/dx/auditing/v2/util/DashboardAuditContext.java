package org.cdpg.dx.auditing.v2.util;

import io.vertx.core.json.JsonObject;

/**
 * The audit record's {@code context} keys the dashboard counts requests from (dx-dashboard-go
 * docs/AUDIT_EVENTS.md). Additive only: {@code action} and {@code request_id} stay as they are, so
 * the activity log, its reports and the leaderboard read records as before. Null values are left
 * out.
 */
public final class DashboardAuditContext {

  /** Fixed event codes, {@code <resource>.<event>}. */
  public static final class Event {
    public static final String ORG_CREATE_REQUEST = "org_create_request";
    public static final String ORG_JOIN_REQUEST = "org_join_request";
    public static final String PROVIDER_REQUEST = "provider_request";
    public static final String PLATFORM_PROVIDER_REQUEST = "platform_provider_request";
    public static final String COMPUTE_REQUEST = "compute_request";
    public static final String DEPT_ADMIN_REQUEST = "dept_admin_request";
    public static final String DEPT_MEMBER_REQUEST = "dept_member_request";
    public static final String ACCESS_REQUEST = "access_request";

    public static final String CREATED = "created";
    public static final String APPROVED = "approved";
    public static final String REJECTED = "rejected";
    public static final String WITHDRAWN = "withdrawn";
    public static final String DELETED = "deleted";
    public static final String REOPENED = "reopened";
    public static final String REVOKED = "revoked";

    public static final String PROVIDER_ROLE_GRANTED = "provider_role.granted";
    public static final String ORG_MEMBER_REMOVED = "org_member.removed";
    public static final String ORGANIZATION_DELETED = "organization.deleted";
    public static final String DEPARTMENT_DELETED = "department.deleted";

    private Event() {}

    /** {@code resource.event}, e.g. {@code compute_request.approved}. */
    public static String of(String resource, String event) {
      return resource + "." + event;
    }

    /** The decision event for a new status: approved when granted, else rejected. */
    public static String decided(String resource, String status) {
      return of(resource, "granted".equalsIgnoreCase(status) ? APPROVED : REJECTED);
    }
  }

  private final JsonObject json = new JsonObject();

  private DashboardAuditContext(String event) {
    put("event", event);
  }

  /** Starts a context for the event code. */
  public static DashboardAuditContext event(String event) {
    return new DashboardAuditContext(event);
  }

  /** The request's own id. */
  public DashboardAuditContext requestId(Object id) {
    return put("requestId", id);
  }

  /** The request's new status. */
  public DashboardAuditContext status(Object status) {
    return put("status", status);
  }

  /** The user who made the request. */
  public DashboardAuditContext requesterId(Object id) {
    return put("requesterId", id);
  }

  /** The organisation the request or action belongs to. */
  public DashboardAuditContext organizationId(Object id) {
    return put("organizationId", id);
  }

  /** The name of an organisation created by an approved request. */
  public DashboardAuditContext organizationName(String name) {
    return put("organizationName", name);
  }

  /** The department (hierarchy node) the request is scoped to. */
  public DashboardAuditContext nodeId(Object id) {
    return put("nodeId", id);
  }

  /** The user an admin action is about. */
  public DashboardAuditContext userId(Object id) {
    return put("userId", id);
  }

  public JsonObject toJson() {
    return json.copy();
  }

  private DashboardAuditContext put(String key, Object value) {
    if (value != null && !value.toString().isBlank()) {
      json.put(key, value.toString());
    }
    return this;
  }
}

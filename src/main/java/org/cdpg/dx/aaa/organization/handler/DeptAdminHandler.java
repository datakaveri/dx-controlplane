package org.cdpg.dx.aaa.organization.handler;

import static org.cdpg.dx.aaa.organization.config.Constants.ALLOWED_FILTER_MAP_FOR_MEMBERSHIP_REQUESTS;
import static org.cdpg.dx.aaa.organization.config.Constants.API_TO_DB_MEMBERSHIP_REQUESTS;
import static org.cdpg.dx.aaa.organization.config.Constants.APPROVAL_SCOPE;
import static org.cdpg.dx.aaa.organization.config.Constants.CREATED_AT;
import static org.cdpg.dx.aaa.organization.config.Constants.ORGANIZATION_ID;
import static org.cdpg.dx.aaa.organization.config.Constants.REQUESTED_NODE_ID;
import static org.cdpg.dx.database.postgres.util.Constants.DEFAULT_SORTING_ORDER;

import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.RoutingContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cdpg.dx.aaa.organization.audit.OrganizationAuditHelper;
import org.cdpg.dx.aaa.organization.models.DepartmentMembershipRequest;
import org.cdpg.dx.aaa.organization.models.DeptAdminScope;
import org.cdpg.dx.aaa.organization.models.OrganisationAuditOperation;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.models.Status;
import org.cdpg.dx.aaa.organization.service.OrganizationService;
import org.cdpg.dx.aaa.organization.util.DepartmentPaths;
import org.cdpg.dx.aaa.organization.util.DepartmentTree;
import org.cdpg.dx.aaa.user.service.UserService;
import org.cdpg.dx.auditing.v2.model.UserActivityAuditLogBuilder;
import org.cdpg.dx.auditing.v2.util.DashboardAuditContext;
import org.cdpg.dx.auditing.v2.util.DashboardAuditContext.Event;
import org.cdpg.dx.common.URNGenerator;
import org.cdpg.dx.common.exception.DxBadRequestException;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.cdpg.dx.common.model.DxUser;
import org.cdpg.dx.common.request.PaginatedRequest;
import org.cdpg.dx.common.request.PaginationRequestBuilder;
import org.cdpg.dx.common.response.ResponseBuilder;
import org.cdpg.dx.common.util.CpRoutingContextHelper;
import org.cdpg.dx.common.util.RoutingContextHelper;

/**
 * Department memberships of existing organisation members:
 *
 * <ul>
 *   <li>assigning a dept_admin directly (org_admin or an ancestor dept_admin);
 *   <li>membership requests -- a member asks to join another department as a member or as its
 *       dept_admin. Approved by the org_admin, or a dept_admin of that department or one above it
 *       (strictly above for a dept_admin request). A dept_admin may approve their own request for
 *       a department below one they administer.
 * </ul>
 */
public class DeptAdminHandler {

  private static final Logger LOGGER = LogManager.getLogger(DeptAdminHandler.class);

  static final String USER = "user";

  private final OrganizationService organizationService;
  private final UserService userService;
  private final URNGenerator urnGenerator;
  private final DeptAdminAccessHandler deptAdminAccess;

  public DeptAdminHandler(
      OrganizationService organizationService,
      UserService userService,
      URNGenerator urnGenerator,
      DeptAdminAccessHandler deptAdminAccess) {
    this.organizationService = organizationService;
    this.userService = userService;
    this.urnGenerator = urnGenerator;
    this.deptAdminAccess = deptAdminAccess;
  }

  public void assignDeptAdmin(RoutingContext ctx) {
    UUID organizationId;
    UUID targetUserId;
    try {
      organizationId = UUID.fromString(ctx.pathParam("organization_id"));
      targetUserId = UUID.fromString(ctx.pathParam("user_id"));
    } catch (IllegalArgumentException e) {
      ctx.fail(new DxBadRequestException("Invalid organization ID or user ID"));
      return;
    }

    JsonObject body = bodyOf(ctx);
    if (body == null) {
      return;
    }

    UUID departmentId;
    try {
      departmentId = requiredUuid(body, "departmentId");
    } catch (DxBadRequestException e) {
      ctx.fail(e);
      return;
    }

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);

    organizationService
        .assignDeptAdmin(organizationId, dxUser.sub(), targetUserId, departmentId)
        .onSuccess(
            membership -> {
              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx, membership.toJson(), OrganisationAuditOperation.ASSIGN_DEPT_ADMIN);
              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              withUserAndDepartment(
                      JsonObject.mapFrom(membership), organizationId, targetUserId, departmentId)
                  .onSuccess(result -> ResponseBuilder.sendSuccess(ctx, result, urnGenerator));
            })
        .onFailure(ctx::fail);
  }

  /** An existing member asks to join a department as a member (default) or as its dept_admin. */
  public void createMembershipRequest(RoutingContext ctx) {
    UUID organizationId;
    try {
      organizationId = UUID.fromString(ctx.pathParam("organization_id"));
    } catch (IllegalArgumentException e) {
      ctx.fail(new DxBadRequestException("Invalid organization ID"));
      return;
    }

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    if (!organizationId.toString().equals(dxUser.organisationId())) {
      ctx.fail(
          new DxForbiddenException("The org id of the user and the path parameter are not same"));
      return;
    }

    JsonObject body = bodyOf(ctx);
    if (body == null) {
      return;
    }

    UUID departmentId;
    Role role;
    JsonObject additionalInfo;
    try {
      departmentId = requiredUuid(body, "departmentId");
      role = departmentRole(body.getString("departmentRole"));
      Object info = body.getValue("additionalInfo");
      if (info != null && !(info instanceof JsonObject)) {
        throw new DxBadRequestException("additionalInfo must be a JSON object");
      }
      additionalInfo = (JsonObject) info;
    } catch (DxBadRequestException e) {
      ctx.fail(e);
      return;
    }

    organizationService
        .createMembershipRequest(organizationId, dxUser.sub(), departmentId, role, additionalInfo)
        .onSuccess(
            request -> {
              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx,
                      request.toJson(),
                      OrganisationAuditOperation.REQUEST_DEPT_MEMBERSHIP,
                      DashboardAuditContext.event(
                              Event.of(membershipResource(request.requestedRole()), Event.CREATED))
                          .requestId(request.id())
                          .status(Status.PENDING.getStatus())
                          .requesterId(request.userId())
                          .organizationId(request.organizationId())
                          .nodeId(request.requestedNodeId())
                          .toJson());
              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              withUserAndRequestDepartment(
                      request.toJson(), organizationId, dxUser.sub(), departmentId)
                  .onSuccess(result -> ResponseBuilder.sendSuccess(ctx, result, urnGenerator));
            })
        .onFailure(ctx::fail);
  }

  /**
   * Membership requests the caller can act on: every request of the organisation for the
   * org_admin; for a dept_admin, member requests in their subtrees and dept_admin requests
   * strictly below a department they administer -- including their own. {@code ?departmentId=}
   * narrows to that department and its sub-departments; {@code ?departmentScope=} narrows a
   * dept_admin's list.
   */
  public void getMembershipRequests(RoutingContext ctx) {
    UUID organizationId;
    try {
      organizationId = UUID.fromString(ctx.pathParam("organization_id"));
    } catch (IllegalArgumentException e) {
      ctx.fail(new DxBadRequestException("Invalid organization ID"));
      return;
    }

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    if (!organizationId.toString().equals(dxUser.organisationId())) {
      ctx.fail(
          new DxForbiddenException("The org id of the user and the path parameter are not same"));
      return;
    }

    DeptAdminScope scope = DeptAdminAccessHandler.scopeOf(ctx);
    Map<String, String> allowedFilters =
        scope == null
            ? DeptAdminAccessHandler.withDepartmentIdParam(
                ALLOWED_FILTER_MAP_FOR_MEMBERSHIP_REQUESTS, REQUESTED_NODE_ID)
            : DeptAdminAccessHandler.withDepartmentParams(
                ALLOWED_FILTER_MAP_FOR_MEMBERSHIP_REQUESTS, APPROVAL_SCOPE);

    deptAdminAccess
        .departmentNodeIds(ctx, organizationId)
        .onSuccess(
            nodeIds -> {
              Map<String, Object> additionalFilters = new HashMap<>();
              additionalFilters.put(ORGANIZATION_ID, organizationId.toString());
              if (scope != null) {
                additionalFilters.put(APPROVAL_SCOPE, scope.approvableScopes(nodeIds));
              } else if (nodeIds != null) {
                additionalFilters.put(REQUESTED_NODE_ID, nodeIds);
              }
              listMembershipRequests(ctx, organizationId, allowedFilters, additionalFilters);
            })
        .onFailure(ctx::fail);
  }

  private void listMembershipRequests(
      RoutingContext ctx,
      UUID organizationId,
      Map<String, String> allowedFilters,
      Map<String, Object> additionalFilters) {
    PaginatedRequest request;
    try {
      request =
          PaginationRequestBuilder.from(ctx)
              .allowedFiltersDbMap(allowedFilters)
              .apiToDbMap(API_TO_DB_MEMBERSHIP_REQUESTS)
              .additionalFilters(additionalFilters)
              .allowedTimeFields(Set.of(CREATED_AT))
              .defaultTimeField(CREATED_AT)
              .defaultSort(CREATED_AT, DEFAULT_SORTING_ORDER)
              .allowedSortFields(API_TO_DB_MEMBERSHIP_REQUESTS.keySet())
              .build();
    } catch (RuntimeException e) {
      ctx.fail(e);
      return;
    }

    organizationService
        .getMembershipRequests(request)
        .compose(
            result ->
                departmentTree(organizationId)
                    .compose(
                        departments ->
                            userService.enrichWithUser(
                                result.data(),
                                DepartmentMembershipRequest::userId,
                                (r, user) ->
                                    toJsonWithDepartment(r, departments)
                                        .put(USER, userDetails(user))))
                    .map(enriched -> Map.entry(enriched, result.paginationInfo())))
        .onSuccess(
            entry -> {
              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx, new JsonObject(), OrganisationAuditOperation.GET_DEPT_MEMBERSHIP_REQUESTS);
              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              ResponseBuilder.sendSuccess(ctx, entry.getKey(), entry.getValue(), urnGenerator);
            })
        .onFailure(ctx::fail);
  }

  /** The caller's own membership requests, newest first. */
  public void getUserMembershipRequests(RoutingContext ctx) {
    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    String orgIdStr = dxUser.organisationId();
    if (orgIdStr == null || orgIdStr.isBlank()) {
      ResponseBuilder.sendSuccess(ctx, List.of(), urnGenerator);
      return;
    }
    UUID organizationId = UUID.fromString(orgIdStr);

    organizationService
        .getUserMembershipRequests(dxUser.sub())
        .compose(
            requests ->
                Future.all(departmentTree(organizationId), findUserDetails(dxUser.sub()))
                    .map(
                        all -> {
                          DepartmentTree departments = all.resultAt(0);
                          JsonObject user = all.resultAt(1);
                          return requests.stream()
                                .filter(r -> r.organizationId().equals(organizationId))
                                .sorted(
                                    (a, b) ->
                                        b.createdAt() == null || a.createdAt() == null
                                            ? 0
                                            : b.createdAt().compareTo(a.createdAt()))
                                .map(
                                    r -> addUser(toJsonWithDepartment(r, departments), user))
                                .toList();
                        }))
        .onSuccess(
            result -> {
              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx, new JsonObject(), OrganisationAuditOperation.GET_DEPT_MEMBERSHIP_REQUESTS);
              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              ResponseBuilder.sendSuccess(ctx, result, urnGenerator);
            })
        .onFailure(ctx::fail);
  }

  public void updateMembershipRequestStatus(RoutingContext ctx) {
    UUID organizationId;
    UUID requestId;
    try {
      organizationId = UUID.fromString(ctx.pathParam("organization_id"));
      requestId = UUID.fromString(ctx.pathParam("request_id"));
    } catch (IllegalArgumentException e) {
      ctx.fail(new DxBadRequestException("Invalid organization ID or request ID"));
      return;
    }

    JsonObject body = bodyOf(ctx);
    if (body == null) {
      return;
    }

    Status status;
    try {
      status = Status.fromString(body.getString("status"));
    } catch (IllegalArgumentException e) {
      ctx.fail(new DxBadRequestException("Invalid status"));
      return;
    }

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);

    organizationService
        .updateMembershipRequestStatus(
            organizationId, requestId, dxUser.sub(), status, body.getString("remarks"))
        .onSuccess(
            updated -> {
              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx,
                      new JsonObject().put("id", requestId.toString()),
                      OrganisationAuditOperation.UPDATE_DEPT_MEMBERSHIP_REQUEST,
                      DashboardAuditContext.event(
                              Event.decided(
                                  membershipResource(
                                      updated == null ? null : updated.requestedRole()),
                                  status.getStatus()))
                          .requestId(requestId)
                          .status(status.getStatus())
                          .requesterId(updated == null ? null : updated.userId())
                          .organizationId(organizationId)
                          .nodeId(updated == null ? null : updated.requestedNodeId())
                          .toJson());
              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              String message =
                  status == Status.GRANTED
                      ? "Department membership request approved successfully"
                      : "Department membership request rejected successfully";
              ResponseBuilder.sendSuccess(ctx, message, urnGenerator);
            })
        .onFailure(ctx::fail);
  }

  /** A request to administer a department, or to join it as a member. */
  private static String membershipResource(Role role) {
    return role == Role.DEPT_ADMIN ? Event.DEPT_ADMIN_REQUEST : Event.DEPT_MEMBER_REQUEST;
  }

  private Future<DepartmentPaths> departmentPaths(UUID organizationId) {
    return organizationService
        .getHierarchyNodesByOrganizationIds(List.of(organizationId))
        .map(nodesByOrg -> new DepartmentPaths(nodesByOrg.getOrDefault(organizationId, List.of())));
  }

  /** The organisation's departments, nested, with admin and user counts. */
  private Future<DepartmentTree> departmentTree(UUID organizationId) {
    return organizationService
        .getDepartmentTrees(List.of(organizationId))
        .map(trees -> trees.getOrDefault(organizationId, DepartmentTree.empty()));
  }

  /**
   * {@code json} plus {@code "user"} and the request's {@code "department"} with its nested
   * hierarchy, as the membership request listings show it. Used after the request is saved, so
   * this never fails: details that cannot be looked up are left out.
   */
  private Future<JsonObject> withUserAndRequestDepartment(
      JsonObject json, UUID organizationId, UUID userId, UUID departmentId) {
    Future<DepartmentTree> departments =
        departmentTree(organizationId)
            .otherwise(
                err -> {
                  LOGGER.warn("Departments not found for response: {}", err.getMessage());
                  return DepartmentTree.empty();
                });
    return Future.all(departments, findUserDetails(userId))
        .map(
            all ->
                addUser(
                    all.<DepartmentTree>resultAt(0).addTo(json, departmentId), all.resultAt(1)));
  }

  /**
   * {@code json} plus {@code "user"} and {@code "department"} details. Used after the change is
   * already saved, so this never fails: details that cannot be looked up are left out.
   */
  private Future<JsonObject> withUserAndDepartment(
      JsonObject json, UUID organizationId, UUID userId, UUID departmentId) {
    Future<DepartmentPaths> departments =
        departmentPaths(organizationId)
            .otherwise(
                err -> {
                  LOGGER.warn("Departments not found for response: {}", err.getMessage());
                  return new DepartmentPaths(List.of());
                });
    return Future.all(departments, findUserDetails(userId))
        .map(
            all ->
                addUser(
                    all.<DepartmentPaths>resultAt(0).addTo(json, departmentId), all.resultAt(1)));
  }

  /** {@link #userDetails} of the user, or null when they cannot be looked up. */
  private Future<JsonObject> findUserDetails(UUID userId) {
    return userService
        .getUserInfoByID(userId)
        .map(DeptAdminHandler::userDetails)
        .otherwise(
            err -> {
              LOGGER.warn("User {} not found for response: {}", userId, err.getMessage());
              return null;
            });
  }

  private static JsonObject addUser(JsonObject json, JsonObject user) {
    return user == null ? json : json.put(USER, user.copy());
  }

  static JsonObject userDetails(DxUser user) {
    return new JsonObject()
        .put("id", user.sub().toString())
        .put("name", user.name())
        .put("first_name", user.givenName())
        .put("last_name", user.familyName())
        .put("email", user.email());
  }

  /** The request plus {@code "department"} (name and nested hierarchy). */
  static JsonObject toJsonWithDepartment(
      DepartmentMembershipRequest request, DepartmentTree departments) {
    return departments.addTo(request.toJson(), request.requestedNodeId());
  }

  /** {@code departmentRole}: member (default) or dept_admin. */
  static Role departmentRole(String value) {
    if (value == null || value.isBlank()) {
      return Role.USER;
    }
    try {
      Role role = Role.fromString(value.trim());
      if (role == Role.ADMIN) {
        throw new IllegalArgumentException(value);
      }
      return role;
    } catch (IllegalArgumentException e) {
      throw new DxBadRequestException("departmentRole must be either member or dept_admin");
    }
  }

  private static UUID requiredUuid(JsonObject body, String field) {
    String value = body.getString(field);
    if (value == null || value.isBlank()) {
      throw new DxBadRequestException(field + " is required");
    }
    try {
      return UUID.fromString(value.trim());
    } catch (IllegalArgumentException e) {
      throw new DxBadRequestException("Invalid " + field);
    }
  }

  /** The JSON body, or null after failing the request when it is missing or not an object. */
  private static JsonObject bodyOf(RoutingContext ctx) {
    JsonObject body = null;
    try {
      body = ctx.body() == null || ctx.body().isEmpty() ? null : ctx.body().asJsonObject();
    } catch (RuntimeException e) {
      // falls through to the error below
    }
    if (body == null) {
      ctx.fail(new DxBadRequestException("Request Body is required and must be valid JSON."));
    }
    return body;
  }
}

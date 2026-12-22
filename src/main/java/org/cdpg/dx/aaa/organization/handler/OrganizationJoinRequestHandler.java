package org.cdpg.dx.aaa.organization.handler;

import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.auth.User;
import io.vertx.ext.web.RoutingContext;

import java.util.*;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cdpg.dx.aaa.email.util.EmailComposer;
import org.cdpg.dx.aaa.organization.audit.OrganizationAuditHelper;
import org.cdpg.dx.aaa.organization.models.DeptAdminScope;
import org.cdpg.dx.aaa.organization.models.OrganisationAuditOperation;
import org.cdpg.dx.aaa.organization.models.OrganizationJoinRequest;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.models.Status;
import org.cdpg.dx.aaa.organization.service.OrganizationService;
import org.cdpg.dx.aaa.organization.util.DepartmentTree;
import org.cdpg.dx.aaa.user.service.UserService;
import org.cdpg.dx.auditing.v2.model.UserActivityAuditLogBuilder;
import org.cdpg.dx.auditing.v2.util.DashboardAuditContext;
import org.cdpg.dx.auditing.v2.util.DashboardAuditContext.Event;
import org.cdpg.dx.common.URNGenerator;
import org.cdpg.dx.common.model.DxUser;
import org.cdpg.dx.common.util.RoutingContextHelper;
import org.cdpg.dx.common.exception.DxBadRequestException;
import org.cdpg.dx.common.exception.DxConflictException;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.cdpg.dx.common.exception.DxNotFoundException;
import org.cdpg.dx.common.request.PaginatedRequest;
import org.cdpg.dx.common.request.PaginationRequestBuilder;
import org.cdpg.dx.common.response.ResponseBuilder;
import org.cdpg.dx.common.util.CpRoutingContextHelper;
import org.cdpg.dx.common.util.RequestHelper;
import org.cdpg.dx.keycloak.service.KeycloakUserService;

import static org.cdpg.dx.aaa.common.Constants.ID;
import static org.cdpg.dx.aaa.organization.config.Constants.*;
import static org.cdpg.dx.aaa.organization.config.Constants.API_TO_DB_ORG_JOIN_REQUEST;
import static org.cdpg.dx.aaa.organization.config.Constants.REQUESTED_AT;
import static org.cdpg.dx.database.postgres.util.Constants.DEFAULT_SORTING_ORDER;

public class OrganizationJoinRequestHandler {
  private static final Logger LOGGER = LogManager.getLogger(OrganizationJoinRequestHandler.class);

  private final OrganizationService organizationService;
  private final UserService userService;
  private final EmailComposer emailComposer;
  private final URNGenerator urnGenerator;
  private final KeycloakUserService keycloakUserService;
  private final DeptAdminAccessHandler deptAdminAccess;

  public OrganizationJoinRequestHandler(
      OrganizationService organizationService,
      UserService userService,
      KeycloakUserService keycloakUserService,
      EmailComposer emailComposer,
      URNGenerator urnGenerator,
      DeptAdminAccessHandler deptAdminAccess) {
    this.deptAdminAccess = deptAdminAccess;
    this.organizationService = organizationService;
    this.userService = userService;
    this.emailComposer = emailComposer;
    this.urnGenerator = urnGenerator;
    this.keycloakUserService = keycloakUserService;
  }

  public void joinOrganisationRequest(RoutingContext ctx) {

    UUID orgId = RequestHelper.getPathParamAsUUID(ctx, "id");
    JsonObject orgRequestJson = ctx.body().asJsonObject();

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    UUID userId = dxUser.sub();
    User user = ctx.user();

    keycloakUserService.getUserById(userId)
      .compose(keycloakUser -> {

        orgRequestJson.put("user_id", userId.toString());
        orgRequestJson.put("user_name", keycloakUser.name());
        orgRequestJson.put("organization_id", orgId.toString());

        // Public request body uses "departmentId" (department vocabulary);
        // translate it to the internal requested_node_id column key that
        // OrganizationJoinRequest.fromJson expects. Omitted/null means the
        // user joins without a department -- an org-level member, approved by
        // the org_admin. Required only when asking for dept_admin.
        String departmentId = orgRequestJson.getString("departmentId");
        if (departmentId != null && !departmentId.isBlank()) {
          orgRequestJson.put(REQUESTED_NODE_ID, departmentId);
        }

        // Role in the selected department: "member" (default) or "dept_admin".
        // Validated by OrganizationJoinRequest.
        orgRequestJson.remove(REQUESTED_ROLE);
        String departmentRole = orgRequestJson.getString("departmentRole");
        if (departmentRole != null) {
          orgRequestJson.put(REQUESTED_ROLE, departmentRole);
        }

        // Optional free-form details the UI collects (e.g. a purpose for an
        // Admin request). Only accepted as "additionalInfo" and must be a JSON
        // object; stored and returned as-is.
        orgRequestJson.remove(ADDITIONAL_INFO);
        Object additionalInfo = orgRequestJson.getValue("additionalInfo");
        if (additionalInfo != null) {
          if (!(additionalInfo instanceof JsonObject)) {
            return Future.failedFuture(
              new DxBadRequestException("additionalInfo must be a JSON object"));
          }
          orgRequestJson.put(ADDITIONAL_INFO, additionalInfo);
        }

        OrganizationJoinRequest organizationJoinRequest =
          OrganizationJoinRequest.fromJson(orgRequestJson);

        String officialEmailStr = organizationJoinRequest.officialEmail();

        return organizationService
          .getAllOrganizationJoinRequests()
          .compose(joinRequests -> {
            Optional<DxConflictException> conflict =
              findConflict(joinRequests, orgId, userId, officialEmailStr);
            if (conflict.isPresent()) {
              return Future.failedFuture(conflict.get());
            }
            return organizationService.joinOrganizationRequest(organizationJoinRequest);
          });
      })
      .onSuccess(createdRequest -> {

        UserActivityAuditLogBuilder auditLogBuilder =
          OrganizationAuditHelper.buildOrganisationAudit(
            ctx,
            createdRequest.toJson(),
            OrganisationAuditOperation.REQUEST_ORG_JOIN,
            DashboardAuditContext.event(Event.of(Event.ORG_JOIN_REQUEST, Event.CREATED))
                .requestId(createdRequest.id())
                .status(Status.PENDING.getStatus())
                .requesterId(createdRequest.userId())
                .organizationId(createdRequest.organizationId())
                .nodeId(createdRequest.requestedNodeId())
                .toJson());
        CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);
        ResponseBuilder.sendSuccess(ctx, "Created Join request", urnGenerator);

        emailComposer.sendEmailForJoiningOrg(createdRequest, user);
      })
      .onFailure(ctx::fail);
  }

  /** Statuses of an earlier request that still block a new one (rejected/withdrawn do not). */
  private static final Set<String> ACTIVE_STATUSES =
    Set.of(Status.PENDING.getStatus(), Status.GRANTED.getStatus());

  /**
   * Why a new join request must be refused, if it must: the user already has an active
   * (pending/granted) request for this organisation, or the official email is used by another
   * active request. A rejected or withdrawn request never blocks, so the user can ask again.
   */
  static Optional<DxConflictException> findConflict(
    List<OrganizationJoinRequest> existing, UUID orgId, UUID userId, String officialEmail) {

    for (OrganizationJoinRequest request : existing) {
      if (!ACTIVE_STATUSES.contains(request.status())) {
        continue;
      }
      if (request.organizationId().equals(orgId) && request.userId().equals(userId)) {
        return Optional.of(new DxConflictException(
          "User already has a pending/granted join request for this organization;"
            + " a member joins another department through a department request"));
      }
      if (Objects.equals(request.officialEmail(), officialEmail)) {
        return Optional.of(new DxConflictException("This email has been used already!"));
      }
    }
    return Optional.empty();
  }

  public void getJoinOrganisationRequests(RoutingContext ctx) {

    UUID orgId = RequestHelper.getPathParamAsUUID(ctx, "id");
    String orgIdparam = ctx.pathParam("id");

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    if (!orgIdparam.equals(dxUser.organisationId())) {
      ctx.fail(new DxForbiddenException(
        "The org id of the user and the path parameter are not same"));
      return;
    }

    // Optional ?departmentId= narrows to that department and its sub-departments.
    deptAdminAccess
      .departmentNodeIds(ctx, orgId)
      .onSuccess(
        nodeIds -> {
          Map<String, Object> additionalFilters = new HashMap<>();
          additionalFilters.put(ORGANIZATION_ID, orgId.toString());
          if (nodeIds != null) {
            additionalFilters.put(REQUESTED_NODE_ID, nodeIds);
          }
          listJoinRequests(
            ctx,
            DeptAdminAccessHandler.withDepartmentIdParam(
              ALLOWED_FILTER_MAP_FOR_ORG_JOIN_REQUEST, REQUESTED_NODE_ID),
            additionalFilters);
        })
      .onFailure(ctx::fail);
  }

  /**
   * Dept Admin: join requests for the departments the caller administers and
   * all of their sub-departments, narrowable by {@code ?departmentScope=}. Only
   * reachable by a dept_admin (the route guard publishes their subtree).
   */
  public void getDepartmentJoinRequests(RoutingContext ctx) {

    UUID orgId = RequestHelper.getPathParamAsUUID(ctx, "id");
    DeptAdminScope deptAdminScope = DeptAdminAccessHandler.scopeOf(ctx);

    if (deptAdminScope == null || !deptAdminScope.organizationId().equals(orgId)) {
      ctx.fail(new DxForbiddenException(
        "The org id of the user and the path parameter are not same"));
      return;
    }

    // Always within the caller's subtree; ?departmentScope= / ?departmentId= narrow it.
    deptAdminAccess
      .departmentNodeIds(ctx, orgId)
      .onSuccess(
        nodeIds ->
          listJoinRequests(
            ctx,
            DeptAdminAccessHandler.withDepartmentParams(
              ALLOWED_FILTER_MAP_FOR_ORG_JOIN_REQUEST, APPROVAL_SCOPE),
            Map.of(
              ORGANIZATION_ID, orgId.toString(),
              APPROVAL_SCOPE, deptAdminScope.approvableScopes(nodeIds))))
      .onFailure(ctx::fail);
  }

  private void listJoinRequests(
    RoutingContext ctx,
    Map<String, String> allowedFilters,
    Map<String, Object> additionalFilters) {

    PaginatedRequest request;
    try {
      request =
        PaginationRequestBuilder.from(ctx)
          .allowedFiltersDbMap(allowedFilters)
          .apiToDbMap(API_TO_DB_ORG_JOIN_REQUEST)
          .additionalFilters(additionalFilters)
          .allowedTimeFields(Set.of(REQUESTED_AT))
          .defaultTimeField(REQUESTED_AT)
          .defaultSort(REQUESTED_AT, DEFAULT_SORTING_ORDER)
          .allowedSortFields(API_TO_DB_ORG_JOIN_REQUEST.keySet())
          .build();
    } catch (RuntimeException e) {
      // Called from an async callback: fail the request rather than throw.
      ctx.fail(e);
      return;
    }

    organizationService
      .getOrganizationPendingJoinRequests(request)
      .compose(
        result ->
          departmentTrees(result.data())
            .compose(departments -> userService
            .enrichWithUserRoles(
              result.data(),
              OrganizationJoinRequest::userId,
              joinRequest -> toJsonWithDepartment(joinRequest, departments)))
            .map(
              enriched ->
                Map.entry(
                  enriched,
                  result.paginationInfo())))
      .onSuccess(entry -> {

        UserActivityAuditLogBuilder auditLogBuilder =
          OrganizationAuditHelper.buildOrganisationAudit(
            ctx, new JsonObject(), OrganisationAuditOperation.GET);
        CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

        ResponseBuilder.sendSuccess(
          ctx,
          entry.getKey(),
          entry.getValue(),
          urnGenerator);
      })
      .onFailure(ctx::fail);
  }

  public void getUserJoinOrganisationRequests(RoutingContext ctx) {

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    UUID userId = dxUser.sub();

    organizationService
        .getOrganizationJoinRequestsByUser(userId)
        .compose(
            requests ->
                departmentTrees(requests)
                    .map(
                        departments ->
                            requests.stream()
                                .map(request -> toJsonWithDepartment(request, departments))
                                .collect(Collectors.toList())))
        .onSuccess(
            result -> {
              UserActivityAuditLogBuilder auditLogBuilder =
                OrganizationAuditHelper.buildOrganisationAudit(
                  ctx, new JsonObject(), OrganisationAuditOperation.GET);
              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              ResponseBuilder.sendSuccess(ctx, result, urnGenerator);
            })
        .onFailure(
            err -> {
              LOGGER.error(
                  "Failed to fetch join organisation requests for user {}: {}",
                  userId,
                  err.getMessage());
              ctx.fail(err);
            });
  }

  /**
   * Department trees of every organisation the requests name a department in, keyed by
   * organisation id; loaded together whatever the number of organisations.
   */
  private Future<Map<UUID, DepartmentTree>> departmentTrees(
      List<OrganizationJoinRequest> requests) {
    List<UUID> orgIds =
        requests.stream()
            .filter(request -> request.requestedNodeId() != null)
            .map(OrganizationJoinRequest::organizationId)
            .distinct()
            .toList();
    if (orgIds.isEmpty()) {
      return Future.succeededFuture(Map.of());
    }
    return organizationService.getDepartmentTrees(orgIds);
  }

  /**
   * The request plus {@code "department"} (name and nested hierarchy) when one was selected.
   */
  private static JsonObject toJsonWithDepartment(
      OrganizationJoinRequest request, Map<UUID, DepartmentTree> departments) {
    return departments
        .getOrDefault(request.organizationId(), DepartmentTree.empty())
        .addTo(request.toJson(), request.requestedNodeId());
  }

  public void deleteUserJoinOrganisationRequests(RoutingContext ctx) {

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    UUID userId = dxUser.sub();

    UUID requestId = UUID.fromString(ctx.pathParam("id"));

    organizationService
        .getOrganizationJoinRequestById(requestId)
        .compose(
            request -> {
              if (request == null) {
                return Future.failedFuture(
                    new DxBadRequestException("Join organisation request not found"));
              }

              if (!request.status().equals(Status.PENDING.getStatus())) {
                return Future.failedFuture(
                    new DxBadRequestException("Only pending requests can be deleted"));
              }

              if (!request.userId().equals(userId)) {
                return Future.failedFuture(
                    new DxForbiddenException("User is not authorized to delete this request"));
              }

              return organizationService
                  .deleteOrganizationJoinRequestById(requestId)
                  .compose(
                      deleted -> {
                        if (!deleted) {
                          return Future.failedFuture(
                              new DxNotFoundException(
                                  "Failed to delete join organisation request with ID: "
                                      + requestId));
                        }
                        UserActivityAuditLogBuilder auditLogBuilder =
                          OrganizationAuditHelper.buildOrganisationAudit(
                            ctx,
                            new JsonObject().put(ID, requestId.toString()),
                            OrganisationAuditOperation.DELETE_PENDING_ORG_JOIN_REQUEST,
                            DashboardAuditContext.event(
                                    Event.of(Event.ORG_JOIN_REQUEST, Event.DELETED))
                                .requestId(requestId)
                                .requesterId(userId)
                                .organizationId(request.organizationId())
                                .nodeId(request.requestedNodeId())
                                .toJson());
                        CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

                        ResponseBuilder.sendSuccess(
                            ctx, "Join organisation request deleted successfully", urnGenerator);
                        return Future.succeededFuture(true);
                      });
            })
        .onFailure(ctx::fail);
  }

  public void approveJoinOrganisationRequests(RoutingContext ctx) {

    String orgIdparam = ctx.pathParam("org_id");

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    if (orgIdparam != null && !orgIdparam.equals(dxUser.organisationId())) {
      ctx.fail(new DxForbiddenException(
        "The org id of the user and the path parameter are not same"));
      return;
    }

    JsonObject orgRequestJson = ctx.body().asJsonObject();
    UUID requestId = RequestHelper.getPathParamAsUUID(ctx, "req_id");
    Status status = Status.fromString(orgRequestJson.getString("status"));

    // The request must belong to the caller's own organisation -- a flat
    // organisation's update path has no approver check of its own.
    // (Whether a dept_admin covers its department is enforced by the
    // approval engine in the service.)
    organizationService
      .getOrganizationJoinRequestById(requestId)
      .compose(
        joinRequest -> {
          if (joinRequest == null
            || !joinRequest.organizationId().toString().equals(dxUser.organisationId())) {
            return Future.failedFuture(new DxNotFoundException("Request Not Found"));
          }
          return organizationService
            .updateOrganizationJoinRequestStatus(requestId, status, dxUser.sub())
            .map(approved -> approved ? joinRequest : null);
        })
      .onSuccess(
        joinRequest -> {
          if (joinRequest == null) {
            ctx.fail(
              new DxNotFoundException("Request Not Found"));
            return;
          }

          UserActivityAuditLogBuilder auditLogBuilder =
            OrganizationAuditHelper.buildOrganisationAudit(
              ctx,
              new JsonObject().put(ID, requestId.toString()),
              OrganisationAuditOperation.UPDATE_ORG_JOIN_REQUEST,
              DashboardAuditContext.event(
                      Event.decided(Event.ORG_JOIN_REQUEST, status.getStatus()))
                  .requestId(requestId)
                  .status(status.getStatus())
                  .requesterId(joinRequest.userId())
                  .organizationId(joinRequest.organizationId())
                  .nodeId(joinRequest.requestedNodeId())
                  .toJson());
          CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

          emailComposer
            .sendUserEmailForOrgJoinRequestApproval(
              requestId, status)
            .onFailure(
              err ->
                LOGGER.error(
                  "Email send failed", err));

          String message = status == Status.GRANTED
            ? "Organisation join request approved successfully"
            : "Organisation join request rejected successfully";
          ResponseBuilder.sendSuccess(ctx, message, urnGenerator);
        })
      .onFailure(ctx::fail);
  }

  public void withdrawJoinRequest(RoutingContext ctx) {

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    UUID userId = dxUser.sub();
    UUID orgJoinReqId = UUID.fromString(ctx.pathParam("id"));

    organizationService
      .withdrawJoinRequest(userId, orgJoinReqId)
      .onSuccess(res -> {

        UserActivityAuditLogBuilder auditLogBuilder =
          OrganizationAuditHelper.buildOrganisationAudit(
            ctx,
            new JsonObject().put(ID, orgJoinReqId.toString()),
            OrganisationAuditOperation.WITHDRAW_PENDING_ORG_JOIN_REQUEST,
            DashboardAuditContext.event(Event.of(Event.ORG_JOIN_REQUEST, Event.WITHDRAWN))
                .requestId(orgJoinReqId)
                .status(Status.WITHDRAWN.getStatus())
                .requesterId(userId)
                .organizationId(res == null ? null : res.organizationId())
                .nodeId(res == null ? null : res.requestedNodeId())
                .toJson());
        CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

        ResponseBuilder.sendSuccess(ctx, "Organisation join request withdrawn successfully", urnGenerator);
      })
      .onFailure(ctx::fail);
  }
}
package org.cdpg.dx.aaa.organization.handler;

import static org.cdpg.dx.aaa.common.Constants.ID;
import static org.cdpg.dx.aaa.organization.config.Constants.ALLOWED_FILTER_MAP_FOR_ORG_USERS;
import static org.cdpg.dx.aaa.organization.config.Constants.API_TO_DB_ORG_USERS;
import static org.cdpg.dx.aaa.organization.config.Constants.CREATED_AT;
import static org.cdpg.dx.aaa.organization.config.Constants.ORGANIZATION_ID;
import static org.cdpg.dx.aaa.organization.config.Constants.USER_ID;
import static org.cdpg.dx.aaa.organization.config.Constants.USER_NAME;
import static org.cdpg.dx.database.postgres.util.Constants.DEFAULT_SORTING_ORDER;

import io.vertx.core.Future;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.RoutingContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cdpg.dx.aaa.organization.audit.OrganizationAuditHelper;
import org.cdpg.dx.aaa.organization.models.DeptAdminScope;
import org.cdpg.dx.aaa.organization.models.OrganisationAuditOperation;
import org.cdpg.dx.aaa.organization.models.OrganizationUser;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.service.OrganizationService;
import org.cdpg.dx.aaa.organization.util.DepartmentPaths;
import org.cdpg.dx.aaa.user.service.UserService;
import org.cdpg.dx.auditing.v2.model.UserActivityAuditLogBuilder;
import org.cdpg.dx.auditing.v2.util.DashboardAuditContext;
import org.cdpg.dx.auditing.v2.util.DashboardAuditContext.Event;
import org.cdpg.dx.common.URNGenerator;
import org.cdpg.dx.common.model.DxUser;
import org.cdpg.dx.common.util.RoutingContextHelper;
import org.cdpg.dx.common.exception.DxBadRequestException;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.cdpg.dx.common.exception.DxNotFoundException;
import org.cdpg.dx.common.request.PaginatedRequest;
import org.cdpg.dx.common.request.PaginationRequestBuilder;
import org.cdpg.dx.common.response.ResponseBuilder;
import org.cdpg.dx.common.util.CpRoutingContextHelper;
import org.cdpg.dx.common.util.RequestHelper;
import org.cdpg.dx.keycloak.config.KeycloakConstants;

public class OrganizationUserHandler {
  private static final Logger LOGGER = LogManager.getLogger(OrganizationUserHandler.class);

  private final OrganizationService organizationService;
  private final UserService userService;
  private final URNGenerator urnGenerator;
  private final DeptAdminAccessHandler deptAdminAccess;

  public OrganizationUserHandler(
      OrganizationService organizationService,
      UserService userService,
      URNGenerator urnGenerator,
      DeptAdminAccessHandler deptAdminAccess) {
    this.organizationService = organizationService;
    this.userService = userService;
    this.urnGenerator = urnGenerator;
    this.deptAdminAccess = deptAdminAccess;
  }

  public void getOrganisationUserInfo(RoutingContext ctx) {
    UUID orgId = RequestHelper.getPathParamAsUUID(ctx, "id");
    UUID userId = RequestHelper.getPathParamAsUUID(ctx, "user_id");

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    if (!orgId.toString().equals(dxUser.organisationId())) {
      ctx.fail(
          new DxForbiddenException("The org id of the user and the path parameter are not same"));
      return;
    }
    requireMemberInDeptScope(DeptAdminAccessHandler.scopeOf(ctx), userId)
        .compose(member -> userService.getUserInfoByID(userId))
        .onSuccess(
            users -> {
              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx, users.toJson(), OrganisationAuditOperation.GET_USER_INFO);
              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              ResponseBuilder.sendSuccess(ctx, users, urnGenerator);
            })
        .onFailure(ctx::fail);
  }

  public void getOrganisationUsers(RoutingContext ctx) {
    UUID orgId = RequestHelper.getPathParamAsUUID(ctx, "id");

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    if (!orgId.toString().equals(dxUser.organisationId())) {
      ctx.fail(
          new DxForbiddenException("The org id of the user and the path parameter are not same"));
      return;
    }

    listOrganisationUsers(
        ctx,
        orgId,
        DeptAdminAccessHandler.withDepartmentIdParam(ALLOWED_FILTER_MAP_FOR_ORG_USERS, USER_ID));
  }

  /**
   * Dept Admin: members of the departments the caller administers and all of their
   * sub-departments, narrowable by {@code ?departmentScope=}. Only reachable by a dept_admin (the
   * route guard publishes their subtree).
   */
  public void getDepartmentUsers(RoutingContext ctx) {
    UUID orgId = RequestHelper.getPathParamAsUUID(ctx, "id");
    DeptAdminScope deptAdminScope = DeptAdminAccessHandler.scopeOf(ctx);

    if (deptAdminScope == null || !deptAdminScope.organizationId().equals(orgId)) {
      ctx.fail(
          new DxForbiddenException("The org id of the user and the path parameter are not same"));
      return;
    }

    listOrganisationUsers(
        ctx,
        orgId,
        DeptAdminAccessHandler.withDepartmentParams(ALLOWED_FILTER_MAP_FOR_ORG_USERS, USER_ID));
  }

  /**
   * Organisation members, restricted to members of {@code ?departmentId=} (and its
   * sub-departments) when given, and always to members of the caller's subtrees for a dept_admin.
   * Each row lists every department the member belongs to, with their role in it.
   */
  private void listOrganisationUsers(
      RoutingContext ctx, UUID orgId, Map<String, String> allowedFilters) {
    deptAdminAccess
        .departmentNodeIds(ctx, orgId)
        .compose(
            nodeIds ->
                nodeIds == null
                    ? Future.succeededFuture((List<String>) null)
                    : organizationService
                        .getUserIdsInDepartments(orgId, nodeIds)
                        .map(ids -> ids.stream().map(UUID::toString).toList()))
        .compose(
            userIds -> {
              Map<String, Object> additionalFilters = new HashMap<>();
              additionalFilters.put(ORGANIZATION_ID, orgId.toString());
              if (userIds != null) {
                additionalFilters.put(USER_ID, narrowToRequestedUser(ctx, userIds));
              }
              return organizationService
                  .getHierarchyNodesByOrganizationIds(List.of(orgId))
                  .map(
                      nodesByOrg ->
                          new DepartmentPaths(nodesByOrg.getOrDefault(orgId, List.of())))
                  .map(departments -> Map.entry(additionalFilters, departments));
            })
        .onSuccess(
            entry ->
                listOrganisationUsers(
                    ctx, orgId, allowedFilters, entry.getKey(), entry.getValue()))
        .onFailure(ctx::fail);
  }

  /**
   * The department's members, further narrowed by a {@code ?userId=} filter -- the department
   * filter overrides the user_id column, so the requested user is applied here. Never empty: an
   * empty list filter is dropped by the query builder and would widen the listing.
   */
  static List<String> narrowToRequestedUser(RoutingContext ctx, List<String> userIds) {
    String requested = ctx.queryParams().get("userId");
    List<String> ids =
        requested == null || requested.isBlank()
            ? userIds
            : userIds.stream().filter(id -> id.equals(requested.trim())).toList();
    return ids.isEmpty() ? List.of(DeptAdminScope.NO_DEPARTMENT) : ids;
  }

  private void listOrganisationUsers(
      RoutingContext ctx,
      UUID orgId,
      Map<String, String> allowedFilters,
      Map<String, Object> additionalFilters,
      DepartmentPaths departments) {
    PaginatedRequest request;
    try {
      request =
        PaginationRequestBuilder.from(ctx)
            .allowedFiltersDbMap(allowedFilters)
            .fuzzyFiltersDbMap(Map.of("userName", USER_NAME))
            .apiToDbMap(API_TO_DB_ORG_USERS)
            .additionalFilters(additionalFilters)
            .allowedTimeFields(Set.of(CREATED_AT))
            .defaultTimeField(CREATED_AT)
            .defaultSort(CREATED_AT, DEFAULT_SORTING_ORDER)
            .allowedSortFields(API_TO_DB_ORG_USERS.keySet())
            .build();
    } catch (RuntimeException e) {
      ctx.fail(e);
      return;
    }
    organizationService
        .getOrganizationUsers(request)
        .compose(
            res ->
                organizationService
                    .getDepartmentsOfUsers(
                        orgId, res.data().stream().map(OrganizationUser::userId).toList())
                    .compose(
                        memberships -> {
                          Map<UUID, List<OrganizationUserDepartment>> byUser =
                              memberships.stream()
                                  .collect(
                                      Collectors.groupingBy(OrganizationUserDepartment::userId));
                          return userService.enrichWithUserRoles(
                              res.data(),
                              OrganizationUser::userId,
                              user ->
                                  toJsonWithDepartments(
                                      user,
                                      byUser.getOrDefault(user.userId(), List.of()),
                                      departments));
                        })
                    .map(enriched -> Map.entry(enriched, res.paginationInfo())))
        .onSuccess(
            entry -> {
              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx, new JsonObject(), OrganisationAuditOperation.GET_USERS);
              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              ResponseBuilder.sendSuccess(ctx, entry.getKey(), entry.getValue(), urnGenerator);
            })
        .onFailure(ctx::fail);
  }

  /**
   * The member plus {@code "departments"}: every department they belong to, described as in
   * {@link DepartmentPaths#describe} with their {@code "role"} in it (member or dept_admin).
   * Empty for an org-level member who belongs to no department.
   */
  static JsonObject toJsonWithDepartments(
      OrganizationUser user,
      List<OrganizationUserDepartment> memberships,
      DepartmentPaths departments) {
    JsonArray list = new JsonArray();
    for (OrganizationUserDepartment membership : memberships) {
      JsonObject department = departments.describe(membership.nodeId());
      if (department != null) {
        list.add(department.put("role", membership.role().getRoleName()));
      }
    }
    return user.toJson().put(DEPARTMENTS, list);
  }

  static final String DEPARTMENTS = "departments";

  public void updateOrganisationUserRole(RoutingContext ctx) {

    JsonObject OrgRequestJson = ctx.body().asJsonObject();

    Role role;
    role = Role.fromString(OrgRequestJson.getString("role"));

    if (role == Role.DEPT_ADMIN) {
      ctx.fail(
          new DxBadRequestException(
              "Use the dept-admin assignment endpoint to make a user a department admin --"
                  + " it also records which department they administer"));
      return;
    }

    UUID orgId = RequestHelper.getPathParamAsUUID(ctx, "id");
    UUID userId = RequestHelper.getPathParamAsUUID(ctx, "user_id");

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    if (!orgId.toString().equals(dxUser.organisationId())) {
      ctx.fail(
          new DxForbiddenException("The org id of the user and the path parameter are not same"));
      return;
    }

    DeptAdminScope deptAdminScope = DeptAdminAccessHandler.scopeOf(ctx);
    if (deptAdminScope != null && role != Role.USER) {
      // A dept_admin may only demote within their subtree, never grant org_admin.
      ctx.fail(new DxForbiddenException("A department admin can only set the member role"));
      return;
    }

    requireManageableByDeptAdmin(deptAdminScope, userId)
        .compose(v -> organizationService.updateUserRole(orgId, userId, role))
        .onSuccess(
            updated -> {
              if (updated) {
                UserActivityAuditLogBuilder auditLogBuilder =
                    OrganizationAuditHelper.buildOrganisationAudit(
                        ctx,
                        new JsonObject().put(ID, userId.toString()),
                        OrganisationAuditOperation.UPDATE_USER_INFO);
                CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

                ResponseBuilder.sendSuccess(ctx, "Updated Organisation User Role", urnGenerator);

              } else {
                ctx.fail(new DxNotFoundException("Organisation User Not Found"));
              }
            })
        .onFailure(ctx::fail);
  }

  public void deleteOrganisationUserById(RoutingContext ctx) {

    UUID orgId = RequestHelper.getPathParamAsUUID(ctx, "id");
    UUID userId = RequestHelper.getPathParamAsUUID(ctx, "user_id");

    if (orgId == null || userId == null) {
      ctx.fail(new DxNotFoundException("Organization ID or User ID is missing"));
      return;
    }

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    if (!orgId.toString().equals(dxUser.organisationId())) {
      ctx.fail(
          new DxForbiddenException("The org id of the user and the path parameter are not same"));
      return;
    }

    // A removed provider's items are handed over to the org_admin -- the
    // caller themself when they are the org_admin.
    DeptAdminScope deptAdminScope = DeptAdminAccessHandler.scopeOf(ctx);

    requireManageableByDeptAdmin(deptAdminScope, userId)
        .compose(
            v ->
                deptAdminScope == null
                    ? Future.succeededFuture(dxUser.sub())
                    : organizationService.getUserOrgAdminId(orgId))
        .compose(
            orgAdminId ->
                userService.getUserInfoByID(userId).map(user -> Map.entry(user, orgAdminId)))
        .compose(
            userAndOrgAdmin -> {
              var user = userAndOrgAdmin.getKey();
              UUID orgAdminId = userAndOrgAdmin.getValue();
              if (user == null) {
                return Future.failedFuture(new DxNotFoundException("User not found"));
              }

              if (user.roles().contains(KeycloakConstants.ORG_ADMIN_ROLE)) {
                return Future.failedFuture(new DxBadRequestException("Cannot delete admin user"));
              }

              Future<Boolean> deletionFuture;
              if (user.roles().contains("provider")) {
                deletionFuture = organizationService.deleteProviderUser(userId, orgAdminId, orgId);
              } else {
                deletionFuture = organizationService.deleteOrganizationUser(orgId, userId);
              }

              return deletionFuture.compose(
                  deleted -> {
                    if (!deleted) {
                      return Future.failedFuture(
                          new DxNotFoundException("User not found in organization"));
                    }
                    return organizationService
                        .deleteOrganizationJoinRequest(orgId, userId)
                        .recover(
                            err -> {
                              LOGGER.warn("Failed to delete join request: {}", err.getMessage());
                              return Future.succeededFuture();
                            })
                        .compose(
                            v ->
                                organizationService
                                    .deleteProviderRoleRequest(orgId, userId)
                                    .recover(
                                        err -> {
                                          LOGGER.warn(
                                              "Failed to delete provider role request: {}",
                                              err.getMessage());
                                          return Future.succeededFuture();
                                        }))
                        .onSuccess(
                            v -> {
                              LOGGER.info(
                                  "User {} deleted completely from Organization {}", userId, orgId);

                              UserActivityAuditLogBuilder auditLogBuilder =
                                  OrganizationAuditHelper.buildOrganisationAudit(
                                      ctx,
                                      new JsonObject().put(ID, userId.toString()),
                                      OrganisationAuditOperation.DELETE_USER,
                                      DashboardAuditContext.event(Event.ORG_MEMBER_REMOVED)
                                          .userId(userId)
                                          .organizationId(orgId)
                                          .toJson());
                              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

                              ResponseBuilder.sendSuccess(
                                  ctx,
                                  "User deleted successfully from DB and Keycloak",
                                  urnGenerator);
                            });
                  });
            })
        .onFailure(ctx::fail);
  }

  /**
   * For a dept_admin caller, the target's department memberships if they belong to a department
   * in one of the caller's subtrees (fails otherwise). For any other caller, succeeds with null
   * and checks nothing -- the existing org-level behaviour.
   */
  private Future<List<OrganizationUserDepartment>> requireMemberInDeptScope(
      DeptAdminScope deptAdminScope, UUID targetUserId) {
    if (deptAdminScope == null) {
      return Future.succeededFuture(null);
    }

    return organizationService
        .getUserDepartments(deptAdminScope.organizationId(), targetUserId)
        .compose(
            memberships -> {
              if (memberships.stream().noneMatch(m -> deptAdminScope.covers(m.nodeId()))) {
                return Future.failedFuture(
                    new DxForbiddenException(
                        "User is not a member of a department you administer"));
              }
              return Future.succeededFuture(memberships);
            });
  }

  /**
   * Like {@link #requireMemberInDeptScope}, but for changes to the target's membership: a
   * dept_admin may not act on themself, the org_admin, or the admin of a department they do not
   * administer from above -- only on members and the admins of strictly lower departments.
   */
  private Future<Void> requireManageableByDeptAdmin(
      DeptAdminScope deptAdminScope, UUID targetUserId) {
    if (deptAdminScope == null) {
      return Future.succeededFuture();
    }

    if (deptAdminScope.userId().equals(targetUserId)) {
      return Future.failedFuture(
          new DxForbiddenException("A department admin cannot change their own membership"));
    }

    return organizationService
        .getOrganisationUserByUserId(targetUserId)
        .recover(err -> Future.failedFuture(new DxNotFoundException("Organisation User Not Found")))
        .compose(
            target -> {
              if (!target.organizationId().equals(deptAdminScope.organizationId())) {
                return Future.failedFuture(
                    new DxForbiddenException(
                        "User is not a member of a department you administer"));
              }
              if (target.role() == Role.ADMIN) {
                return Future.failedFuture(
                    new DxForbiddenException("Cannot change the organisation admin"));
              }
              return requireMemberInDeptScope(deptAdminScope, targetUserId);
            })
        .compose(
            memberships -> {
              boolean administersOutsideReach =
                  memberships.stream()
                      .anyMatch(
                          m -> m.isDeptAdmin() && !deptAdminScope.coversStrictly(m.nodeId()));
              if (administersOutsideReach) {
                return Future.failedFuture(
                    new DxForbiddenException(
                        "Cannot change the admin of your own or a higher department"));
              }
              return Future.succeededFuture();
            });
  }

  /**
   * Removes a member from one department (their admin role there included); their other
   * departments and their organisation membership are kept. A dept_admin may remove members of
   * departments in their subtrees, and the admin of a department strictly below one they
   * administer -- never themself.
   */
  public void removeUserFromDepartment(RoutingContext ctx) {
    UUID orgId = RequestHelper.getPathParamAsUUID(ctx, "id");
    UUID userId = RequestHelper.getPathParamAsUUID(ctx, "user_id");
    UUID departmentId = RequestHelper.getPathParamAsUUID(ctx, "department_id");

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    if (!orgId.toString().equals(dxUser.organisationId())) {
      ctx.fail(
          new DxForbiddenException("The org id of the user and the path parameter are not same"));
      return;
    }

    DeptAdminScope deptAdminScope = DeptAdminAccessHandler.scopeOf(ctx);

    requireCanRemoveFromDepartment(deptAdminScope, userId, departmentId)
        .compose(v -> organizationService.removeFromDepartment(orgId, userId, departmentId))
        .onSuccess(
            v -> {
              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx,
                      new JsonObject()
                          .put(ID, userId.toString())
                          .put("departmentId", departmentId.toString()),
                      OrganisationAuditOperation.REMOVE_FROM_DEPARTMENT);
              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              ResponseBuilder.sendSuccess(
                  ctx, "User removed from the department successfully", urnGenerator);
            })
        .onFailure(ctx::fail);
  }

  private Future<Void> requireCanRemoveFromDepartment(
      DeptAdminScope deptAdminScope, UUID targetUserId, UUID departmentId) {
    if (deptAdminScope == null) {
      return Future.succeededFuture();
    }
    if (deptAdminScope.userId().equals(targetUserId)) {
      return Future.failedFuture(
          new DxForbiddenException("A department admin cannot change their own membership"));
    }
    if (!deptAdminScope.covers(departmentId)) {
      return Future.failedFuture(
          new DxForbiddenException("Department is outside the departments you administer"));
    }
    return organizationService
        .getUserDepartments(deptAdminScope.organizationId(), targetUserId)
        .compose(
            memberships -> {
              boolean adminOfIt =
                  memberships.stream()
                      .anyMatch(m -> m.nodeId().equals(departmentId) && m.isDeptAdmin());
              if (adminOfIt && !deptAdminScope.coversStrictly(departmentId)) {
                return Future.failedFuture(
                    new DxForbiddenException(
                        "Cannot change the admin of your own or a higher department"));
              }
              return Future.succeededFuture();
            });
  }
}

package org.cdpg.dx.aaa.organization.handler;

import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.RoutingContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cdpg.dx.aaa.organization.audit.OrganizationAuditHelper;
import org.cdpg.dx.aaa.organization.models.DepartmentDeletion;
import org.cdpg.dx.aaa.organization.models.DepartmentDeletion.AffectedRequest;
import org.cdpg.dx.aaa.organization.models.DeptAdminScope;
import org.cdpg.dx.aaa.organization.models.OrganisationAuditOperation;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.models.ProposedDepartmentNode;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.service.OrganizationService;
import org.cdpg.dx.aaa.organization.util.DepartmentTree;
import org.cdpg.dx.auditing.v2.model.UserActivityAuditLogBuilder;
import org.cdpg.dx.auditing.v2.util.DashboardAuditContext;
import org.cdpg.dx.auditing.v2.util.DashboardAuditContext.Event;
import org.cdpg.dx.common.URNGenerator;
import org.cdpg.dx.common.exception.DxBadRequestException;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.cdpg.dx.common.exception.DxNotFoundException;
import org.cdpg.dx.common.model.DxUser;
import org.cdpg.dx.common.response.ResponseBuilder;
import org.cdpg.dx.common.util.CpRoutingContextHelper;
import org.cdpg.dx.common.util.RoutingContextHelper;

public class OrganizationHierarchyHandler {

  private static final Logger LOGGER = LogManager.getLogger(OrganizationHierarchyHandler.class);

  private static final String PARENT_DEPARTMENT_ID = "parentDepartmentId";

  private final OrganizationService organizationService;
  private final URNGenerator urnGenerator;

  public OrganizationHierarchyHandler(
      OrganizationService organizationService, URNGenerator urnGenerator) {
    this.organizationService = organizationService;
    this.urnGenerator = urnGenerator;
  }

  /**
   * The {@code organization_id} path parameter, if it is the caller's own organisation; otherwise
   * fails the request (400 if not a UUID, 403 if another organisation) and returns null. Guards
   * the org_admin department reads so one organisation cannot read another's tree.
   */
  static UUID ownOrganizationId(RoutingContext ctx) {
    UUID organizationId;
    try {
      organizationId = UUID.fromString(ctx.pathParam("organization_id"));
    } catch (IllegalArgumentException | NullPointerException e) {
      ctx.fail(new DxBadRequestException("Invalid organization ID"));
      return null;
    }

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    if (!organizationId.toString().equals(dxUser.organisationId())) {
      ctx.fail(
          new DxForbiddenException("The org id of the user and the path parameter are not same"));
      return null;
    }
    return organizationId;
  }

  /** The {@code department_id} path parameter, or null after failing the request with 400. */
  private static UUID departmentId(RoutingContext ctx) {
    try {
      return UUID.fromString(ctx.pathParam("department_id"));
    } catch (IllegalArgumentException | NullPointerException e) {
      ctx.fail(new DxBadRequestException("Invalid organization ID or department ID"));
      return null;
    }
  }

  /**
   * Org Admin: the organisation's departments as a tree -- each top-level department with its
   * sub-departments nested under {@code subDepartments}, and admin / user counts on each.
   */
  public void getHierarchyNodes(RoutingContext ctx) {

    UUID organizationId = ownOrganizationId(ctx);
    if (organizationId == null) {
      return;
    }

    organizationService
        .getDepartmentTrees(List.of(organizationId))
        .onSuccess(
            trees -> {
              List<JsonObject> result =
                  trees.getOrDefault(organizationId, DepartmentTree.empty()).forest();

              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx, new JsonObject(), OrganisationAuditOperation.GET);

              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              ResponseBuilder.sendSuccess(ctx, result, urnGenerator);
            })
        .onFailure(ctx::fail);
  }

  /**
   * Org Admin: adds departments (each with optional nested sub-departments) to their own
   * organisation, effective immediately. They go under {@code parentDepartmentId}, or at the top
   * level when it is absent, which is also how a flat organisation gets its first departments.
   * Responds with the created departments, parents before children.
   */
  public void addDepartments(RoutingContext ctx) {

    UUID organizationId = ownOrganizationId(ctx);
    if (organizationId == null) {
      return;
    }

    UUID parentId;
    List<ProposedDepartmentNode> departments;
    try {
      JsonObject body = ctx.body() == null ? null : ctx.body().asJsonObject();
      if (body == null) {
        ctx.fail(new DxBadRequestException("Request Body is required and must be valid JSON."));
        return;
      }
      JsonArray departmentsJson = body.getJsonArray("departments");
      if (departmentsJson == null || departmentsJson.isEmpty()) {
        ctx.fail(new DxBadRequestException("departments is required and cannot be empty"));
        return;
      }
      departments = ProposedDepartmentNode.listFromJson(departmentsJson);

      String parent = body.getString(PARENT_DEPARTMENT_ID);
      parentId = parent == null || parent.isBlank() ? null : UUID.fromString(parent.trim());
    } catch (RuntimeException e) {
      ctx.fail(new DxBadRequestException("Invalid request body: " + e.getMessage()));
      return;
    }

    organizationService
        .addDepartments(organizationId, parentId, departments)
        .onSuccess(
            nodes -> {
              // Just created, so nobody belongs to them yet: every count is 0.
              List<JsonObject> result = new DepartmentTree(nodes, Map.of()).forest();

              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx,
                      new JsonObject().put("id", organizationId.toString()),
                      OrganisationAuditOperation.ADD_DEPARTMENTS);

              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              ResponseBuilder.sendCreated(
                  ctx, "Departments added successfully", result, urnGenerator);
            })
        .onFailure(ctx::fail);
  }

  /**
   * Dept Admin: the departments the caller administers, each with all of its sub-departments
   * nested under {@code subDepartments}, and admin / user counts on each. One administered inside
   * another appears only nested there. Only reachable by a dept_admin.
   */
  public void getDepartmentHierarchy(RoutingContext ctx) {

    UUID organizationId;
    try {
      organizationId = UUID.fromString(ctx.pathParam("organization_id"));
    } catch (IllegalArgumentException e) {
      ctx.fail(new DxBadRequestException("Invalid organization ID"));
      return;
    }

    DeptAdminScope deptAdminScope = DeptAdminAccessHandler.scopeOf(ctx);
    if (deptAdminScope == null || !deptAdminScope.organizationId().equals(organizationId)) {
      ctx.fail(
          new DxForbiddenException("The org id of the user and the path parameter are not same"));
      return;
    }

    organizationService
        .getDepartmentTrees(List.of(organizationId))
        .map(
            trees ->
                trees
                    .getOrDefault(organizationId, DepartmentTree.empty())
                    .forest(deptAdminScope.adminOfNodeIds()))
        .onSuccess(
            result -> {

              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx, new JsonObject(), OrganisationAuditOperation.GET_HIERARCHY_NODES);

              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              ResponseBuilder.sendSuccess(ctx, result, urnGenerator);
            })
        .onFailure(ctx::fail);
  }

  /**
   * Org Admin: deletes a department of their own organisation together with all of its
   * sub-departments. Refused with 409 while any user belongs to one of them or any catalogue item
   * is owned by one of them; pending join and provider-role requests for them are rejected.
   */
  public void deleteDepartment(RoutingContext ctx) {

    UUID organizationId = ownOrganizationId(ctx);
    if (organizationId == null) {
      return;
    }
    UUID departmentId = departmentId(ctx);
    if (departmentId == null) {
      return;
    }

    organizationService
        .deleteDepartment(organizationId, departmentId)
        .onSuccess(
            deletion -> {
              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx,
                      new JsonObject()
                          .put("id", organizationId.toString())
                          .put("departmentId", departmentId.toString()),
                      OrganisationAuditOperation.DELETE_DEPARTMENT,
                      DashboardAuditContext.event(Event.DEPARTMENT_DELETED)
                          .organizationId(organizationId)
                          .nodeId(departmentId)
                          .toJson());
              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);
              auditClosedRequests(ctx, organizationId, deletion);

              ResponseBuilder.sendSuccess(
                  ctx, "Department deleted successfully", deletionJson(deletion), urnGenerator);
            })
        .onFailure(ctx::fail);
  }

  /** One record per request the deletion closed, as if each were rejected or deleted itself. */
  private static void auditClosedRequests(
      RoutingContext ctx, UUID organizationId, DepartmentDeletion deletion) {
    deletion
        .rejectedJoinRequests()
        .forEach(
            r ->
                CpRoutingContextHelper.setAuditingLogV2(
                    ctx,
                    closedRequestAudit(
                        ctx,
                        organizationId,
                        r,
                        OrganisationAuditOperation.UPDATE_ORG_JOIN_REQUEST,
                        Event.of(Event.ORG_JOIN_REQUEST, Event.REJECTED),
                        Event.REJECTED)));
    deletion
        .rejectedProviderRequests()
        .forEach(
            r ->
                CpRoutingContextHelper.setAuditingLogV2(
                    ctx,
                    closedRequestAudit(
                        ctx,
                        organizationId,
                        r,
                        OrganisationAuditOperation.UPDATE_PROVIDER_REQUEST,
                        Event.of(Event.PROVIDER_REQUEST, Event.REJECTED),
                        Event.REJECTED)));
    deletion
        .deletedMembershipRequests()
        .forEach(
            r ->
                CpRoutingContextHelper.setAuditingLogV2(
                    ctx,
                    closedRequestAudit(
                        ctx,
                        organizationId,
                        r,
                        OrganisationAuditOperation.DELETE_DEPARTMENT,
                        Event.of(
                            Role.DEPT_ADMIN.getRoleName().equals(r.role())
                                ? Event.DEPT_ADMIN_REQUEST
                                : Event.DEPT_MEMBER_REQUEST,
                            Event.DELETED),
                        null)));
  }

  private static UserActivityAuditLogBuilder closedRequestAudit(
      RoutingContext ctx,
      UUID organizationId,
      AffectedRequest request,
      OrganisationAuditOperation operation,
      String event,
      String status) {
    return OrganizationAuditHelper.buildOrganisationAudit(
        ctx,
        new JsonObject().put("id", request.id().toString()),
        operation,
        DashboardAuditContext.event(event)
            .requestId(request.id())
            .status(status)
            .requesterId(request.userId())
            .organizationId(organizationId)
            .nodeId(request.nodeId())
            .toJson());
  }

  static JsonObject deletionJson(DepartmentDeletion deletion) {
    return new JsonObject()
        .put(
            "deletedDepartmentIds",
            new JsonArray(deletion.deletedDepartmentIds().stream().map(UUID::toString).toList()))
        .put("rejectedJoinRequests", deletion.rejectedJoinRequests().size())
        .put("rejectedProviderRequests", deletion.rejectedProviderRequests().size());
  }

  public void getHierarchyNode(RoutingContext ctx) {

    UUID organizationId = ownOrganizationId(ctx);
    if (organizationId == null) {
      return;
    }
    UUID nodeId = departmentId(ctx);
    if (nodeId == null) {
      return;
    }

    organizationService
        .getHierarchyNode(organizationId, nodeId)
        .onSuccess(
            node -> {
              if (node == null) {
                ctx.fail(new DxNotFoundException("Department not found"));
                return;
              }

              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx, node.toJson(), OrganisationAuditOperation.GET);

              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              ResponseBuilder.sendSuccess(ctx, node, urnGenerator);
            })
        .onFailure(ctx::fail);
  }

  public void getHierarchyNodeChildren(RoutingContext ctx) {

    UUID organizationId = ownOrganizationId(ctx);
    if (organizationId == null) {
      return;
    }
    UUID nodeId = departmentId(ctx);
    if (nodeId == null) {
      return;
    }

    organizationService
        .getHierarchyNodeChildren(organizationId, nodeId)
        .onSuccess(
            nodes -> {
              List<JsonObject> result =
                  nodes.stream()
                      .map(OrganizationHierarchyNode::toJson)
                      .collect(Collectors.toList());

              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx, new JsonObject(), OrganisationAuditOperation.GET);

              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              ResponseBuilder.sendSuccess(ctx, result, urnGenerator);
            })
        .onFailure(ctx::fail);
  }

  public void getHierarchyNodeDescendants(RoutingContext ctx) {

    UUID organizationId = ownOrganizationId(ctx);
    if (organizationId == null) {
      return;
    }
    UUID nodeId = departmentId(ctx);
    if (nodeId == null) {
      return;
    }

    organizationService
        .getHierarchyNodeDescendants(organizationId, nodeId)
        .onSuccess(
            nodes -> {
              List<JsonObject> result =
                  nodes.stream()
                      .map(OrganizationHierarchyNode::toJson)
                      .collect(Collectors.toList());

              UserActivityAuditLogBuilder auditLogBuilder =
                  OrganizationAuditHelper.buildOrganisationAudit(
                      ctx, new JsonObject(), OrganisationAuditOperation.GET);

              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

              ResponseBuilder.sendSuccess(ctx, result, urnGenerator);
            })
        .onFailure(ctx::fail);
  }
}

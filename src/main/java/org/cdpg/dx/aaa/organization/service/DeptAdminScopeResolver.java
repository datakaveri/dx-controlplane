package org.cdpg.dx.aaa.organization.service;

import io.vertx.core.Future;
import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDepartmentDAO;
import org.cdpg.dx.aaa.organization.dao.impl.OrganizationDAOImpl;
import org.cdpg.dx.aaa.organization.dao.impl.OrganizationHierarchyNodeDAOImpl;
import org.cdpg.dx.aaa.organization.dao.impl.OrganizationUserDAOImpl;
import org.cdpg.dx.aaa.organization.dao.impl.OrganizationUserDepartmentDAOImpl;
import org.cdpg.dx.aaa.organization.models.DeptAdminScope;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.service.impl.OrganizationHierarchyServiceImpl;
import org.cdpg.dx.database.postgres.service.PostgresService;

/**
 * Resolves the departments a member administers into a {@link DeptAdminScope} -- the union of
 * the subtrees of every department they are dept_admin of. The single place this is computed,
 * so the route guard, items and access requests agree on what a dept_admin may reach.
 */
public class DeptAdminScopeResolver {

  private final OrganizationUserDAO organizationUserDAO;
  private final OrganizationUserDepartmentDAO userDepartmentDAO;
  private final OrganizationHierarchyService hierarchyService;

  public DeptAdminScopeResolver(
      OrganizationUserDAO organizationUserDAO,
      OrganizationUserDepartmentDAO userDepartmentDAO,
      OrganizationHierarchyService hierarchyService) {
    this.organizationUserDAO = organizationUserDAO;
    this.userDepartmentDAO = userDepartmentDAO;
    this.hierarchyService = hierarchyService;
  }

  public static DeptAdminScopeResolver create(PostgresService pgService) {
    return new DeptAdminScopeResolver(
        new OrganizationUserDAOImpl(pgService),
        new OrganizationUserDepartmentDAOImpl(pgService),
        new OrganizationHierarchyServiceImpl(
            new OrganizationDAOImpl(pgService), new OrganizationHierarchyNodeDAOImpl(pgService)));
  }

  /**
   * The member's dept_admin scope in the organisation, or null when they administer nothing --
   * and always null for the org_admin (unrestricted) and for non-members.
   */
  public Future<DeptAdminScope> resolve(UUID organizationId, UUID userId) {
    return organizationUserDAO
        .getByOrganizationIdAndUserId(organizationId, userId)
        .compose(
            member -> {
              if (member == null || member.role() != Role.DEPT_ADMIN) {
                return Future.succeededFuture(null);
              }
              return resolveDepartments(organizationId, userId);
            });
  }

  private Future<DeptAdminScope> resolveDepartments(UUID organizationId, UUID userId) {
    return userDepartmentDAO
        .getByUser(organizationId, userId)
        .compose(
            memberships -> {
              List<UUID> adminOf =
                  memberships.stream()
                      .filter(OrganizationUserDepartment::isDeptAdmin)
                      .map(OrganizationUserDepartment::nodeId)
                      .toList();
              if (adminOf.isEmpty()) {
                return Future.succeededFuture(null);
              }
              return hierarchyService
                  .getOrganizationNodes(organizationId)
                  .map(nodes -> DeptAdminScope.of(organizationId, userId, adminOf, nodes));
            });
  }

  /** {@link #resolve} as department-id strings for list filters; null when not a dept_admin. */
  public Future<List<String>> resolveNodeIdStrings(UUID organizationId, UUID userId) {
    return resolve(organizationId, userId)
        .map(scope -> scope == null ? null : scope.nodeIdStrings());
  }
}

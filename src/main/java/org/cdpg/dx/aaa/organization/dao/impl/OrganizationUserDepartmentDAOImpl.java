package org.cdpg.dx.aaa.organization.dao.impl;

import static org.cdpg.dx.aaa.organization.config.Constants.NODE_ID;
import static org.cdpg.dx.aaa.organization.config.Constants.ORGANIZATION_ID;
import static org.cdpg.dx.aaa.organization.config.Constants.ROLE;
import static org.cdpg.dx.aaa.organization.config.Constants.USER_ID;

import io.vertx.core.Future;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.config.Constants;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDepartmentDAO;
import org.cdpg.dx.aaa.organization.models.DepartmentCounts;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.database.postgres.base.dao.AbstractBaseDAO;
import org.cdpg.dx.database.postgres.service.PostgresService;

public class OrganizationUserDepartmentDAOImpl extends AbstractBaseDAO<OrganizationUserDepartment>
    implements OrganizationUserDepartmentDAO {

  public OrganizationUserDepartmentDAOImpl(PostgresService postgresService) {
    super(
        postgresService,
        Constants.ORG_USER_DEPARTMENT_TABLE,
        Constants.ORG_USER_DEPARTMENT_ID,
        OrganizationUserDepartment::fromJson);
  }

  @Override
  public Future<List<OrganizationUserDepartment>> getByUser(UUID organizationId, UUID userId) {
    return getAllWithFilters(
        Map.of(ORGANIZATION_ID, organizationId.toString(), USER_ID, userId.toString()));
  }

  @Override
  public Future<List<OrganizationUserDepartment>> getByUsers(
      UUID organizationId, Collection<UUID> userIds) {
    if (userIds == null || userIds.isEmpty()) {
      return Future.succeededFuture(List.of());
    }
    // An empty list filter is dropped by the query builder -- guarded above.
    return getAllWithFilters(
        Map.of(
            ORGANIZATION_ID,
            organizationId.toString(),
            USER_ID,
            userIds.stream().map(UUID::toString).distinct().toList()));
  }

  @Override
  public Future<Map<UUID, DepartmentCounts>> countsByDepartment(Collection<UUID> organizationIds) {
    if (organizationIds == null || organizationIds.isEmpty()) {
      return Future.succeededFuture(Map.of());
    }
    // One row per (user, department); a dept_admin is a single row with role dept_admin.
    String sql =
        """
            SELECT node_id,
                   count(*) FILTER (WHERE role = 'dept_admin') AS admin_count,
                   count(*) AS user_count
            FROM organization_user_departments
            WHERE organization_id = ANY(string_to_array($1, ',')::uuid[])
            GROUP BY node_id
            """;
    JsonArray params =
        new JsonArray()
            .add(String.join(",", organizationIds.stream().map(UUID::toString).distinct().toList()));

    return postgresService
        .executeQuery(sql, params)
        .map(
            result -> {
              Map<UUID, DepartmentCounts> counts = new HashMap<>();
              for (Object row : result.getRows()) {
                JsonObject json = (JsonObject) row;
                counts.put(
                    UUID.fromString(json.getString("node_id")),
                    new DepartmentCounts(
                        json.getNumber("admin_count").intValue(),
                        json.getNumber("user_count").intValue()));
              }
              return counts;
            });
  }

  @Override
  public Future<List<UUID>> getUserIdsInNodes(UUID organizationId, Collection<String> nodeIds) {
    if (nodeIds == null || nodeIds.isEmpty()) {
      return Future.succeededFuture(List.of());
    }
    return getAllWithFilters(
            Map.of(ORGANIZATION_ID, organizationId.toString(), NODE_ID, List.copyOf(nodeIds)))
        .map(
            memberships ->
                memberships.stream().map(OrganizationUserDepartment::userId).distinct().toList());
  }

  @Override
  public Future<List<OrganizationUserDepartment>> getDeptAdmins(UUID organizationId) {
    return getAllWithFilters(
        Map.of(ORGANIZATION_ID, organizationId.toString(), ROLE, Role.DEPT_ADMIN.getRoleName()));
  }

  @Override
  public Future<Void> addMember(UUID organizationId, UUID userId, UUID nodeId) {
    String sql =
        """
            INSERT INTO organization_user_departments (organization_id, user_id, node_id, role)
            VALUES ($1::uuid, $2::uuid, $3::uuid, 'member')
            ON CONFLICT (user_id, node_id) DO NOTHING
            """;
    return postgresService.executeQuery(sql, params(organizationId, userId, nodeId)).mapEmpty();
  }

  @Override
  public Future<Void> makeDeptAdmin(UUID organizationId, UUID userId, UUID nodeId) {
    String sql =
        """
            INSERT INTO organization_user_departments (organization_id, user_id, node_id, role)
            VALUES ($1::uuid, $2::uuid, $3::uuid, 'dept_admin')
            ON CONFLICT (user_id, node_id)
            DO UPDATE SET role = 'dept_admin', updated_at = CURRENT_TIMESTAMP
            """;
    return postgresService.executeQuery(sql, params(organizationId, userId, nodeId)).mapEmpty();
  }

  @Override
  public Future<Void> revokeDeptAdmin(
      UUID organizationId, UUID userId, Collection<UUID> nodeIds) {
    if (nodeIds == null || nodeIds.isEmpty()) {
      return Future.succeededFuture();
    }
    String sql =
        """
            UPDATE organization_user_departments
            SET role = 'member', updated_at = CURRENT_TIMESTAMP
            WHERE organization_id = $1::uuid
              AND user_id = $2::uuid
              AND role = 'dept_admin'
              AND node_id::text = ANY (string_to_array($3, ','))
            """;
    JsonArray params =
        new JsonArray()
            .add(organizationId.toString())
            .add(userId.toString())
            .add(String.join(",", nodeIds.stream().map(UUID::toString).toList()));
    return postgresService.executeQuery(sql, params).mapEmpty();
  }

  @Override
  public Future<Boolean> removeMembership(UUID organizationId, UUID userId, UUID nodeId) {
    String sql =
        """
            DELETE FROM organization_user_departments
            WHERE organization_id = $1::uuid AND user_id = $2::uuid AND node_id = $3::uuid
            RETURNING id
            """;
    return postgresService
        .executeQuery(sql, params(organizationId, userId, nodeId))
        .map(result -> result.getRows() != null && !result.getRows().isEmpty());
  }

  private static JsonArray params(UUID organizationId, UUID userId, UUID nodeId) {
    return new JsonArray()
        .add(organizationId.toString())
        .add(userId.toString())
        .add(nodeId.toString());
  }
}

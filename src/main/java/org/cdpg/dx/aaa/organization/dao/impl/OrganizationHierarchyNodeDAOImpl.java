package org.cdpg.dx.aaa.organization.dao.impl;

import io.vertx.core.Future;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.config.Constants;
import org.cdpg.dx.aaa.organization.dao.OrganizationHierarchyNodeDAO;
import org.cdpg.dx.aaa.organization.models.DepartmentDeletion;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.database.postgres.base.dao.AbstractBaseDAO;
import org.cdpg.dx.database.postgres.service.PostgresService;

public class OrganizationHierarchyNodeDAOImpl extends AbstractBaseDAO<OrganizationHierarchyNode>
    implements OrganizationHierarchyNodeDAO {

  public OrganizationHierarchyNodeDAOImpl(PostgresService postgresService) {
    super(
        postgresService,
        Constants.ORGANIZATION_HIERARCHY_NODE_TABLE,
        "id",
        OrganizationHierarchyNode::fromJson);
  }

  @Override
  public Future<List<OrganizationHierarchyNode>> getByOrganizationId(UUID organizationId) {
    String sql =
        """
            SELECT *
            FROM organization_hierarchy_nodes
            WHERE organization_id = $1
            ORDER BY path
            """;

    JsonArray params = new JsonArray().add(str(organizationId));

    return postgresService
        .executeQuery(sql, params)
        .map(
            result ->
                result.getRows().stream()
                    .map(row -> OrganizationHierarchyNode.fromJson((JsonObject) row))
                    .toList());
  }

  @Override
  public Future<List<OrganizationHierarchyNode>> getByOrganizationIds(List<UUID> organizationIds) {
    if (organizationIds == null || organizationIds.isEmpty()) {
      return Future.succeededFuture(List.of());
    }

    String sql =
        """
            SELECT *
            FROM organization_hierarchy_nodes
            WHERE organization_id = ANY(string_to_array($1, ',')::uuid[])
            ORDER BY organization_id, path
            """;

    JsonArray params =
        new JsonArray()
            .add(String.join(",", organizationIds.stream().map(UUID::toString).toList()));

    return postgresService
        .executeQuery(sql, params)
        .map(
            result ->
                result.getRows().stream()
                    .map(row -> OrganizationHierarchyNode.fromJson((JsonObject) row))
                    .toList());
  }

  @Override
  public Future<OrganizationHierarchyNode> getByIdAndOrganizationId(
      UUID nodeId, UUID organizationId) {
    String sql =
        """
            SELECT *
            FROM organization_hierarchy_nodes
            WHERE id = $1
              AND organization_id = $2
            """;

    JsonArray params = new JsonArray().add(str(nodeId)).add(str(organizationId));

    return postgresService
        .executeQuery(sql, params)
        .map(
            result -> {
              if (result == null || result.getRows().isEmpty()) {
                return null;
              }

              return OrganizationHierarchyNode.fromJson(result.getRows().getJsonObject(0));
            });
  }

  @Override
  public Future<List<OrganizationHierarchyNode>> getChildren(UUID organizationId, UUID parentId) {
    String sql =
        """
            SELECT *
            FROM organization_hierarchy_nodes
            WHERE organization_id = $1
              AND parent_id IS NOT DISTINCT FROM $2::uuid
            ORDER BY path
            """;

    JsonArray params = new JsonArray().add(str(organizationId)).add(str(parentId));

    return postgresService
        .executeQuery(sql, params)
        .map(
            result ->
                result.getRows().stream()
                    .map(row -> OrganizationHierarchyNode.fromJson((JsonObject) row))
                    .toList());
  }

  @Override
  public Future<List<OrganizationHierarchyNode>> getDescendants(UUID organizationId, String path) {
    String sql =
        """
            SELECT *
            FROM organization_hierarchy_nodes
            WHERE organization_id = $1
              AND path <@ $2::ltree
              AND path <> $2::ltree
            ORDER BY path
            """;

    JsonArray params = new JsonArray().add(str(organizationId)).add(path);

    return postgresService
        .executeQuery(sql, params)
        .map(
            result ->
                result.getRows().stream()
                    .map(row -> OrganizationHierarchyNode.fromJson((JsonObject) row))
                    .toList());
  }

  @Override
  public Future<List<OrganizationHierarchyNode>> insertTree(List<OrganizationHierarchyNode> nodes) {
    if (nodes == null || nodes.isEmpty()) {
      return Future.succeededFuture(List.of());
    }

    StringBuilder valuesClause = new StringBuilder();
    JsonArray params = new JsonArray();
    int paramIndex = 1;

    for (int i = 0; i < nodes.size(); i++) {
      OrganizationHierarchyNode node = nodes.get(i);

      if (i > 0) {
        valuesClause.append(", ");
      }

      valuesClause
          .append("($")
          .append(paramIndex++)
          .append(", $")
          .append(paramIndex++)
          .append(", $")
          .append(paramIndex++)
          .append(", $")
          .append(paramIndex++)
          .append(", $")
          .append(paramIndex++)
          .append(", $")
          .append(paramIndex++)
          .append("::ltree)");

      params
          .add(str(node.id()))
          .add(str(node.organizationId()))
          .add(str(node.parentId()))
          .add(node.name())
          .add(node.level())
          .add(node.path());
    }

    String sql =
        "INSERT INTO organization_hierarchy_nodes (id, organization_id, parent_id, name, level, path) "
            + "VALUES "
            + valuesClause
            + " RETURNING *";

    return postgresService
        .executeQuery(sql, params)
        .map(
            result ->
                result.getRows().stream()
                    .map(row -> OrganizationHierarchyNode.fromJson((JsonObject) row))
                    .toList());
  }

  /**
   * Data-modifying CTEs see the same snapshot, so every step is gated on the same {@code
   * members} count. The subtree rows are locked FOR UPDATE, which blocks a concurrent membership
   * insert into any of them (its foreign-key check takes KEY SHARE on the department) until this
   * statement ends.
   *
   * <p>Join requests are rejected before their {@code requested_node_id} is set to NULL by the
   * foreign key: a dept_admin request must name its department while pending (see V102).
   */
  static final String DELETE_SUBTREE_IF_UNUSED_SQL =
      """
          WITH target AS (
              SELECT id, path
              FROM organization_hierarchy_nodes
              WHERE id = $2::uuid AND organization_id = $1::uuid
          ),
          subtree AS (
              SELECT n.id
              FROM organization_hierarchy_nodes n
              JOIN target t ON n.path <@ t.path
              WHERE n.organization_id = $1::uuid
              FOR UPDATE OF n
          ),
          members AS (
              SELECT count(DISTINCT user_id) AS member_count
              FROM organization_user_departments
              WHERE organization_id = $1::uuid
                AND node_id IN (SELECT id FROM subtree)
          ),
          rejected_join_requests AS (
              UPDATE organization_join_requests
              SET status = 'rejected', processed_at = now()
              WHERE organization_id = $1::uuid
                AND status = 'pending'
                AND requested_node_id IN (SELECT id FROM subtree)
                AND (SELECT member_count FROM members) = 0
              RETURNING id, user_id, requested_node_id
          ),
          rejected_provider_requests AS (
              UPDATE provider_requests
              SET status = 'rejected', updated_at = now()
              WHERE organization_id = $1::uuid
                AND status = 'pending'
                AND requested_node_id IN (SELECT id FROM subtree)
                AND (SELECT member_count FROM members) = 0
              RETURNING id, user_id, requested_node_id
          ),
          -- Read before the foreign key deletes them with their department.
          deleted_membership_requests AS (
              SELECT id, user_id, requested_node_id, requested_role
              FROM department_membership_requests
              WHERE organization_id = $1::uuid
                AND status = 'pending'
                AND requested_node_id IN (SELECT id FROM subtree)
                AND (SELECT member_count FROM members) = 0
          ),
          deleted AS (
              DELETE FROM organization_hierarchy_nodes
              WHERE organization_id = $1::uuid
                AND id IN (SELECT id FROM subtree)
                AND (SELECT member_count FROM members) = 0
              RETURNING id
          )
          SELECT (SELECT count(*) FROM target) AS found,
                 (SELECT member_count FROM members) AS member_count,
                 (SELECT coalesce(string_agg(id::text, ','), '') FROM deleted) AS deleted_ids,
                 (SELECT coalesce(json_agg(r), '[]')::text FROM rejected_join_requests r)
                     AS rejected_join_requests,
                 (SELECT coalesce(json_agg(r), '[]')::text FROM rejected_provider_requests r)
                     AS rejected_provider_requests,
                 (SELECT coalesce(json_agg(r), '[]')::text FROM deleted_membership_requests r)
                     AS deleted_membership_requests
          """;

  @Override
  public Future<DepartmentDeletion> deleteSubtreeIfUnused(UUID organizationId, UUID nodeId) {
    JsonArray params = new JsonArray().add(str(organizationId)).add(str(nodeId));

    return postgresService
        .executeQuery(DELETE_SUBTREE_IF_UNUSED_SQL, params)
        .map(
            result -> {
              JsonObject row = result.getRows().getJsonObject(0);
              String deletedIds = row.getString("deleted_ids", "");
              return new DepartmentDeletion(
                  row.getNumber("found").intValue() > 0,
                  row.getNumber("member_count").intValue(),
                  deletedIds.isEmpty()
                      ? List.of()
                      : Arrays.stream(deletedIds.split(",")).map(UUID::fromString).toList(),
                  affected(row.getString("rejected_join_requests")),
                  affected(row.getString("rejected_provider_requests")),
                  affected(row.getString("deleted_membership_requests")));
            });
  }

  /** The requests a JSON array of rows (id, user_id, requested_node_id[, requested_role]) names. */
  static List<DepartmentDeletion.AffectedRequest> affected(String rows) {
    if (rows == null || rows.isBlank()) {
      return List.of();
    }
    return new JsonArray(rows).stream()
        .map(JsonObject.class::cast)
        .map(
            r ->
                new DepartmentDeletion.AffectedRequest(
                    UUID.fromString(r.getString("id")),
                    UUID.fromString(r.getString("user_id")),
                    r.getString("requested_node_id") == null
                        ? null
                        : UUID.fromString(r.getString("requested_node_id")),
                    r.getString("requested_role")))
        .toList();
  }

  @Override
  public Future<Boolean> existsByOrganizationId(UUID organizationId) {
    String sql =
        """
            SELECT EXISTS (
                SELECT 1
                FROM organization_hierarchy_nodes
                WHERE organization_id = $1
            ) AS exists
            """;

    JsonArray params = new JsonArray().add(str(organizationId));

    return postgresService
        .executeQuery(sql, params)
        .map(result -> result.getRows().getJsonObject(0).getBoolean("exists"));
  }

  private static String str(UUID id) {
    return id != null ? id.toString() : null;
  }
}

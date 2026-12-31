package org.cdpg.dx.aaa.organization.util;

import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.models.DepartmentCounts;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;

/**
 * The one way departments are nested in responses: each department as
 *
 * <pre>
 * {"id": "...", "name": "Engineering", "path": "google.engineering", "level": 2,
 *  "createdAt": "...", "adminCount": 1, "userCount": 8, "subDepartments": [ ... ]}
 * </pre>
 *
 * built from the nodes' {@code parentId} links, to any depth. Used by the organisation's
 * department listing ({@link #forest()}), the dept_admin's own departments ({@link
 * #forest(Collection)}) and the {@code department} of join / membership requests ({@link
 * #addTo}). {@link #outline()} is the same tree without the counts and dates, for the
 * organisation endpoints open to every signed-in user. Built once from all the nodes of the organisations involved and their {@link
 * DepartmentCounts}, so a response needs no per-department query.
 */
public final class DepartmentTree {

  public static final String DEPARTMENT = "department";
  public static final String SUB_DEPARTMENTS = "subDepartments";

  /** Nodes in the order given (path order from the DAO), so siblings keep that order. */
  private final Map<UUID, OrganizationHierarchyNode> nodesById = new LinkedHashMap<>();

  private final Map<UUID, List<OrganizationHierarchyNode>> childrenById = new HashMap<>();
  private final Map<UUID, DepartmentCounts> counts;

  public DepartmentTree(
      Collection<OrganizationHierarchyNode> nodes, Map<UUID, DepartmentCounts> counts) {
    nodes.forEach(node -> nodesById.put(node.id(), node));
    for (OrganizationHierarchyNode node : nodesById.values()) {
      if (node.parentId() != null && nodesById.containsKey(node.parentId())) {
        childrenById.computeIfAbsent(node.parentId(), id -> new ArrayList<>()).add(node);
      }
    }
    this.counts = counts == null ? Map.of() : counts;
  }

  public static DepartmentTree empty() {
    return new DepartmentTree(List.of(), Map.of());
  }

  /** Every top-level department, each with all of its sub-departments nested. */
  public List<JsonObject> forest() {
    List<JsonObject> roots = new ArrayList<>();
    for (OrganizationHierarchyNode node : nodesById.values()) {
      if (node.parentId() == null || !nodesById.containsKey(node.parentId())) {
        roots.add(subtree(node, new HashSet<>()));
      }
    }
    return roots;
  }

  /**
   * The given departments, each with all of its sub-departments nested -- e.g. the departments a
   * dept_admin administers. One that lies inside another given department appears only nested
   * there, not again at the top. Unknown ids are skipped.
   */
  public List<JsonObject> forest(Collection<UUID> rootIds) {
    Set<UUID> wanted = new HashSet<>(rootIds);
    List<JsonObject> roots = new ArrayList<>();
    for (OrganizationHierarchyNode node : nodesById.values()) {
      if (wanted.contains(node.id()) && !hasAncestorIn(node, wanted)) {
        roots.add(subtree(node, new HashSet<>()));
      }
    }
    return roots;
  }

  /**
   * The chain from the top-level department down to {@code nodeId}, nested: the top-level
   * department, whose {@code subDepartments} hold only the next department on the way, and so on
   * down to the department itself, whose own sub-departments are all listed. Null if {@code
   * nodeId} is null or not a known department.
   */
  public JsonObject chain(UUID nodeId) {
    OrganizationHierarchyNode node = nodeId == null ? null : nodesById.get(nodeId);
    if (node == null) {
      return null;
    }
    JsonObject nested = subtree(node, new HashSet<>());
    Set<UUID> seen = new HashSet<>(Set.of(node.id()));
    for (OrganizationHierarchyNode parent = parentOf(node);
        parent != null && seen.add(parent.id());
        parent = parentOf(parent)) {
      nested = summary(parent).put(SUB_DEPARTMENTS, new JsonArray().add(nested));
    }
    return nested;
  }

  /**
   * Adds {@code "department"} -- the department's id, name and path, plus its {@link #chain} as
   * {@code "hierarchy"} -- to {@code json} when {@code nodeId} is a known department; returns
   * {@code json}.
   */
  public JsonObject addTo(JsonObject json, UUID nodeId) {
    OrganizationHierarchyNode node = nodeId == null ? null : nodesById.get(nodeId);
    if (node != null) {
      json.put(
          DEPARTMENT,
          new JsonObject()
              .put("id", node.id().toString())
              .put("name", node.name())
              .put("path", node.path())
              .put("hierarchy", chain(nodeId)));
    }
    return json;
  }

  /** {@link #forest()} with only each department's id, name, path and level. */
  public List<JsonObject> outline() {
    return forest().stream().map(DepartmentTree::outlineOf).toList();
  }

  private static JsonObject outlineOf(JsonObject department) {
    JsonArray children = new JsonArray();
    department
        .getJsonArray(SUB_DEPARTMENTS)
        .forEach(child -> children.add(outlineOf((JsonObject) child)));
    return new JsonObject()
        .put("id", department.getString("id"))
        .put("name", department.getString("name"))
        .put("path", department.getString("path"))
        .put("level", department.getInteger("level"))
        .put(SUB_DEPARTMENTS, children);
  }

  private JsonObject subtree(OrganizationHierarchyNode node, Set<UUID> seen) {
    JsonArray children = new JsonArray();
    if (seen.add(node.id())) {
      for (OrganizationHierarchyNode child : childrenById.getOrDefault(node.id(), List.of())) {
        if (!seen.contains(child.id())) {
          children.add(subtree(child, seen));
        }
      }
    }
    return summary(node).put(SUB_DEPARTMENTS, children);
  }

  private JsonObject summary(OrganizationHierarchyNode node) {
    DepartmentCounts c = counts.getOrDefault(node.id(), DepartmentCounts.NONE);
    return new JsonObject()
        .put("id", node.id().toString())
        .put("name", node.name())
        .put("path", node.path())
        .put("level", node.level())
        .put("createdAt", node.createdAt() == null ? null : node.createdAt().toString())
        .put("adminCount", c.adminCount())
        .put("userCount", c.userCount());
  }

  private OrganizationHierarchyNode parentOf(OrganizationHierarchyNode node) {
    return node.parentId() == null ? null : nodesById.get(node.parentId());
  }

  private boolean hasAncestorIn(OrganizationHierarchyNode node, Set<UUID> ids) {
    Set<UUID> seen = new HashSet<>(Set.of(node.id()));
    for (OrganizationHierarchyNode parent = parentOf(node);
        parent != null && seen.add(parent.id());
        parent = parentOf(parent)) {
      if (ids.contains(parent.id())) {
        return true;
      }
    }
    return false;
  }
}

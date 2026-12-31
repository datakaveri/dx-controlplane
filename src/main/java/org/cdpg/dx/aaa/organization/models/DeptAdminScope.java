package org.cdpg.dx.aaa.organization.models;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The department subtrees a dept_admin caller is restricted to -- published on the routing
 * context by {@code DeptAdminAccessHandler} only when the caller is a dept_admin. Every other
 * caller (org_admin, cos_admin, providers, ...) has no scope and keeps the existing unrestricted
 * org-level behaviour.
 *
 * <p>A member may administer several departments:
 *
 * <ul>
 *   <li>{@code adminOfNodeIds} -- the departments they administer, never empty;
 *   <li>{@code nodeIds} -- those departments plus everything below them (inclusive);
 *   <li>{@code strictNodeIds} -- only the departments strictly below one they administer. An
 *       administered department is in here too when it lies below another one they administer.
 * </ul>
 */
public record DeptAdminScope(
    UUID organizationId,
    UUID userId,
    List<UUID> adminOfNodeIds,
    List<UUID> nodeIds,
    List<UUID> strictNodeIds) {

  public DeptAdminScope {
    adminOfNodeIds = List.copyOf(adminOfNodeIds);
    nodeIds = List.copyOf(nodeIds);
    strictNodeIds = List.copyOf(strictNodeIds);
  }

  /**
   * The scope of a dept_admin of {@code adminOfNodeIds}, computed from the organisation's
   * departments; null when none of them exists (nothing to administer).
   */
  public static DeptAdminScope of(
      UUID organizationId,
      UUID userId,
      Collection<UUID> adminOfNodeIds,
      Collection<OrganizationHierarchyNode> organizationNodes) {

    Map<UUID, List<UUID>> children = new HashMap<>();
    Set<UUID> existing = new LinkedHashSet<>();
    for (OrganizationHierarchyNode node : organizationNodes) {
      existing.add(node.id());
      if (node.parentId() != null) {
        children.computeIfAbsent(node.parentId(), k -> new ArrayList<>()).add(node.id());
      }
    }

    List<UUID> admins = adminOfNodeIds.stream().filter(existing::contains).distinct().toList();
    if (admins.isEmpty()) {
      return null;
    }

    Set<UUID> strict = new LinkedHashSet<>();
    for (UUID admin : admins) {
      collectDescendants(admin, children, strict);
    }
    Set<UUID> inclusive = new LinkedHashSet<>(admins);
    inclusive.addAll(strict);

    return new DeptAdminScope(
        organizationId, userId, admins, List.copyOf(inclusive), List.copyOf(strict));
  }

  private static void collectDescendants(
      UUID nodeId, Map<UUID, List<UUID>> children, Set<UUID> into) {
    for (UUID child : children.getOrDefault(nodeId, List.of())) {
      if (into.add(child)) {
        collectDescendants(child, children, into);
      }
    }
  }

  /** Whether {@code nodeId} lies in an administered subtree (ancestor-or-self). */
  public boolean covers(UUID nodeId) {
    return nodeId != null && nodeIds.contains(nodeId);
  }

  /**
   * Whether {@code nodeId} lies strictly below a department the caller administers -- for actions
   * that need someone above the department (e.g. approving a request to become its admin).
   */
  public boolean coversStrictly(UUID nodeId) {
    return nodeId != null && strictNodeIds.contains(nodeId);
  }

  public List<String> nodeIdStrings() {
    return strings(nodeIds);
  }

  /** {@link #nodeIdStrings()} limited to departments strictly below an administered one. */
  public List<String> strictNodeIdStrings() {
    return strings(strictNodeIds);
  }

  /**
   * The subtrees narrowed by {@code filter}, for list filters -- never empty: when nothing matches
   * (e.g. {@link DepartmentFilter#SUB} on a leaf department) it is {@link #NO_DEPARTMENT}, because
   * an empty list filter is dropped by the query builders and would otherwise widen the listing to
   * the whole organization.
   */
  public List<String> nodeIdStrings(DepartmentFilter filter) {
    List<String> ids =
        switch (filter) {
          case ALL -> nodeIdStrings();
          case OWN -> strings(adminOfNodeIds);
          case SUB -> strictNodeIdStrings();
        };
    return ids.isEmpty() ? List.of(NO_DEPARTMENT) : ids;
  }

  /**
   * {@code "<role>:<departmentId>"} approval scopes of the requests this dept_admin may act on:
   * member requests anywhere in their subtrees, dept_admin requests only strictly below a
   * department they administer. Matches the generated {@code approval_scope} column of join and
   * department requests.
   */
  public List<String> approvableScopes() {
    return approvableScopes(nodeIdStrings());
  }

  /**
   * {@link #approvableScopes()} limited to {@code within} -- department ids already narrowed by
   * the request's department filters (and so already inside this scope).
   */
  public List<String> approvableScopes(Collection<String> within) {
    List<String> strict = strictNodeIdStrings();
    List<String> scopes = new ArrayList<>();
    for (String nodeId : within) {
      scopes.add(Role.USER.getRoleName() + ":" + nodeId);
      if (strict.contains(nodeId)) {
        scopes.add(Role.DEPT_ADMIN.getRoleName() + ":" + nodeId);
      }
    }
    return scopes.isEmpty() ? List.of(Role.USER.getRoleName() + ":" + NO_DEPARTMENT) : scopes;
  }

  private static List<String> strings(List<UUID> ids) {
    return ids.stream().map(UUID::toString).distinct().toList();
  }

  /** Nil UUID -- never a hierarchy node id, so filtering on it matches nothing. */
  public static final String NO_DEPARTMENT = "00000000-0000-0000-0000-000000000000";

  /** Which part of the subtrees a dept_admin list endpoint returns ({@code ?departmentScope=}). */
  public enum DepartmentFilter {
    /** The administered departments and all of their sub-departments (default). */
    ALL,
    /** Only the administered departments themselves. */
    OWN,
    /** Only the departments strictly below an administered one. */
    SUB;

    public static DepartmentFilter fromParam(String value) {
      if (value == null || value.isBlank()) {
        return ALL;
      }
      for (DepartmentFilter filter : values()) {
        if (filter.name().equalsIgnoreCase(value.trim())) {
          return filter;
        }
      }
      throw new IllegalArgumentException(
          "Invalid departmentScope: " + value + " (expected one of all, own, sub)");
    }
  }
}

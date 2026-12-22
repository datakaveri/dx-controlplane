package org.cdpg.dx.aaa.organization.service.impl;

import io.vertx.core.Future;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cdpg.dx.aaa.item.service.ItemService;
import org.cdpg.dx.aaa.organization.dao.OrganizationHierarchyNodeDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDepartmentDAO;
import org.cdpg.dx.aaa.organization.models.DepartmentCounts;
import org.cdpg.dx.aaa.organization.models.DepartmentDeletion;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.service.DepartmentService;
import org.cdpg.dx.aaa.organization.service.OrganizationHierarchyService;
import org.cdpg.dx.aaa.organization.util.DepartmentTree;
import org.cdpg.dx.common.exception.DxConflictException;
import org.cdpg.dx.common.exception.DxNotFoundException;

public class DepartmentServiceImpl implements DepartmentService {

  private static final Logger LOGGER = LogManager.getLogger(DepartmentServiceImpl.class);

  private final OrganizationHierarchyService hierarchyService;
  private final OrganizationHierarchyNodeDAO hierarchyNodeDAO;
  private final OrganizationUserDepartmentDAO userDepartmentDAO;
  private final ItemService itemService;

  public DepartmentServiceImpl(
      OrganizationHierarchyService hierarchyService,
      OrganizationHierarchyNodeDAO hierarchyNodeDAO,
      OrganizationUserDepartmentDAO userDepartmentDAO,
      ItemService itemService) {
    this.hierarchyService = hierarchyService;
    this.hierarchyNodeDAO = hierarchyNodeDAO;
    this.userDepartmentDAO = userDepartmentDAO;
    this.itemService = itemService;
  }

  @Override
  public Future<Map<UUID, DepartmentTree>> getDepartmentTrees(Collection<UUID> organizationIds) {
    List<UUID> orgIds = organizationIds == null ? List.of() : List.copyOf(Set.copyOf(organizationIds));
    if (orgIds.isEmpty()) {
      return Future.succeededFuture(Map.of());
    }

    Future<Map<UUID, List<OrganizationHierarchyNode>>> nodes =
        hierarchyService.getNodesByOrganizationIds(orgIds);
    Future<Map<UUID, DepartmentCounts>> counts = userDepartmentDAO.countsByDepartment(orgIds);

    return Future.all(nodes, counts)
        .map(
            all -> {
              Map<UUID, DepartmentTree> trees = new HashMap<>();
              for (UUID orgId : orgIds) {
                trees.put(
                    orgId,
                    new DepartmentTree(
                        nodes.result().getOrDefault(orgId, List.of()), counts.result()));
              }
              return trees;
            });
  }

  @Override
  public Future<DepartmentDeletion> deleteDepartment(UUID organizationId, UUID departmentId) {
    return hierarchyService
        .getNode(organizationId, departmentId)
        .compose(
            department -> {
              if (department == null) {
                return Future.failedFuture(new DxNotFoundException("Department not found"));
              }
              return hierarchyService
                  .getDescendantNodeIds(organizationId, departmentId)
                  .compose(subtree -> checkNotInUse(organizationId, department, subtree))
                  .compose(v -> hierarchyNodeDAO.deleteSubtreeIfUnused(organizationId, departmentId))
                  .compose(deletion -> outcome(department, deletion));
            });
  }

  /** 409 when users belong to, or catalogue items are owned by, any department of the subtree. */
  private Future<Void> checkNotInUse(
      UUID organizationId, OrganizationHierarchyNode department, List<UUID> subtree) {
    List<String> ids = subtree.stream().map(UUID::toString).toList();

    return userDepartmentDAO
        .getUserIdsInNodes(organizationId, ids)
        .compose(
            userIds -> {
              if (!userIds.isEmpty()) {
                return Future.failedFuture(usersConflict(department, userIds.size()));
              }
              return itemService.countItemsInDepartments(organizationId.toString(), ids);
            })
        .compose(
            itemCount -> {
              if (itemCount != null && itemCount > 0) {
                return Future.failedFuture(
                    new DxConflictException(
                        String.format(
                            "Department '%s' cannot be deleted: %d catalogue item%s owned by it"
                                + " or its sub-departments. Move or delete %s first.",
                            department.name(),
                            itemCount,
                            itemCount == 1 ? " is" : "s are",
                            itemCount == 1 ? "it" : "them")));
              }
              return Future.succeededFuture();
            });
  }

  /**
   * The delete re-checks members under a lock, so a member added after {@link #checkNotInUse}
   * still stops it; anything else that changed meanwhile surfaces here too.
   */
  private static Future<DepartmentDeletion> outcome(
      OrganizationHierarchyNode department, DepartmentDeletion deletion) {
    if (!deletion.found()) {
      return Future.failedFuture(new DxNotFoundException("Department not found"));
    }
    if (deletion.memberCount() > 0) {
      return Future.failedFuture(usersConflict(department, deletion.memberCount()));
    }
    LOGGER.info(
        "Deleted department {} ({}) with {} department(s); rejected {} join and {} provider"
            + " request(s)",
        department.id(),
        department.name(),
        deletion.deletedDepartmentIds().size(),
        deletion.rejectedJoinRequests().size(),
        deletion.rejectedProviderRequests().size());
    return Future.succeededFuture(deletion);
  }

  private static DxConflictException usersConflict(
      OrganizationHierarchyNode department, int userCount) {
    return new DxConflictException(
        String.format(
            "Department '%s' cannot be deleted: %d user%s to it or its sub-departments."
                + " Remove them from the department first.",
            department.name(),
            userCount,
            userCount == 1 ? " belongs" : "s belong"));
  }
}

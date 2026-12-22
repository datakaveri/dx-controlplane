package org.cdpg.dx.aaa.organization.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.cdpg.dx.aaa.item.service.ItemService;
import org.cdpg.dx.aaa.organization.dao.OrganizationHierarchyNodeDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDepartmentDAO;
import org.cdpg.dx.aaa.organization.models.DepartmentCounts;
import org.cdpg.dx.aaa.organization.models.DepartmentDeletion;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.service.OrganizationHierarchyService;
import org.cdpg.dx.aaa.organization.util.DepartmentTree;
import org.cdpg.dx.common.exception.DxConflictException;
import org.cdpg.dx.common.exception.DxNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class DepartmentServiceImplTest {

  private final UUID org = UUID.randomUUID();
  private final UUID engineering = UUID.randomUUID();
  private final UUID platform = UUID.randomUUID();
  private final List<String> subtree = List.of(engineering.toString(), platform.toString());

  private OrganizationHierarchyService hierarchyService;
  private OrganizationHierarchyNodeDAO nodeDAO;
  private OrganizationUserDepartmentDAO userDepartmentDAO;
  private ItemService itemService;
  private DepartmentServiceImpl service;

  @BeforeEach
  void setUp() {
    hierarchyService = mock(OrganizationHierarchyService.class);
    nodeDAO = mock(OrganizationHierarchyNodeDAO.class);
    userDepartmentDAO = mock(OrganizationUserDepartmentDAO.class);
    itemService = mock(ItemService.class);
    service = new DepartmentServiceImpl(hierarchyService, nodeDAO, userDepartmentDAO, itemService);

    when(hierarchyService.getNode(org, engineering))
        .thenReturn(
            Future.succeededFuture(
                new OrganizationHierarchyNode(
                    engineering, org, null, "Engineering", 1, "engineering",
                    LocalDateTime.parse("2026-11-20T09:30"), null)));
    when(hierarchyService.getDescendantNodeIds(org, engineering))
        .thenReturn(Future.succeededFuture(List.of(engineering, platform)));
    when(userDepartmentDAO.getUserIdsInNodes(org, subtree))
        .thenReturn(Future.succeededFuture(List.of()));
    when(itemService.countItemsInDepartments(org.toString(), subtree))
        .thenReturn(Future.succeededFuture(0));
  }

  private Throwable failureOf(Future<?> future) {
    assertThat(future.failed()).isTrue();
    return future.cause();
  }

  @Test
  void deletesAnUnusedDepartmentWithItsSubDepartments() {
    DepartmentDeletion deletion = new DepartmentDeletion(
            true,
            0,
            List.of(engineering, platform),
            List.of(
                new DepartmentDeletion.AffectedRequest(
                    UUID.randomUUID(), UUID.randomUUID(), platform, null)),
            List.of(),
            List.of());
    when(nodeDAO.deleteSubtreeIfUnused(org, engineering)).thenReturn(Future.succeededFuture(deletion));

    Future<DepartmentDeletion> result = service.deleteDepartment(org, engineering);

    assertThat(result.result()).isEqualTo(deletion);
  }

  @Test
  void refusesWhileUsersBelongToTheDepartmentOrBelow() {
    when(userDepartmentDAO.getUserIdsInNodes(org, subtree))
        .thenReturn(Future.succeededFuture(List.of(UUID.randomUUID(), UUID.randomUUID())));

    Throwable failure = failureOf(service.deleteDepartment(org, engineering));

    assertThat(failure)
        .isInstanceOf(DxConflictException.class)
        .hasMessageContaining("'Engineering' cannot be deleted: 2 users belong to it");
    verify(itemService, never()).countItemsInDepartments(any(), anyList());
    verify(nodeDAO, never()).deleteSubtreeIfUnused(any(), any());
  }

  @Test
  void refusesWhileCatalogueItemsAreOwnedByTheDepartmentOrBelow() {
    when(itemService.countItemsInDepartments(org.toString(), subtree))
        .thenReturn(Future.succeededFuture(1));

    Throwable failure = failureOf(service.deleteDepartment(org, engineering));

    assertThat(failure)
        .isInstanceOf(DxConflictException.class)
        .hasMessageContaining("1 catalogue item is owned by it");
    verify(nodeDAO, never()).deleteSubtreeIfUnused(any(), any());
  }

  @Test
  void aMemberAddedAfterTheCheckStillStopsTheDelete() {
    when(nodeDAO.deleteSubtreeIfUnused(org, engineering))
        .thenReturn(Future.succeededFuture(new DepartmentDeletion(true, 1, List.of(), List.of(), List.of(), List.of())));

    Throwable failure = failureOf(service.deleteDepartment(org, engineering));

    assertThat(failure).isInstanceOf(DxConflictException.class).hasMessageContaining("1 user belongs");
  }

  @Test
  void unknownDepartmentIsNotFound() {
    UUID unknown = UUID.randomUUID();
    when(hierarchyService.getNode(org, unknown)).thenReturn(Future.succeededFuture(null));

    assertThat(failureOf(service.deleteDepartment(org, unknown)))
        .isInstanceOf(DxNotFoundException.class);
    verify(nodeDAO, never()).deleteSubtreeIfUnused(any(), any());
  }

  @Test
  void itemLookupFailureStopsTheDelete() {
    when(itemService.countItemsInDepartments(org.toString(), subtree))
        .thenReturn(Future.failedFuture("es down"));

    assertThat(service.deleteDepartment(org, engineering).failed()).isTrue();
    verify(nodeDAO, never()).deleteSubtreeIfUnused(any(), any());
  }

  @Test
  void treesAreBuiltFromOneNodeAndOneCountQuery() {
    UUID other = UUID.randomUUID();
    UUID empty = UUID.randomUUID();
    when(hierarchyService.getNodesByOrganizationIds(anyList()))
        .thenReturn(
            Future.succeededFuture(
                Map.of(
                    org,
                    List.of(
                        new OrganizationHierarchyNode(
                            engineering, org, null, "Engineering", 1, "engineering", null, null)),
                    other,
                    List.of(
                        new OrganizationHierarchyNode(
                            platform, other, null, "Platform", 1, "platform", null, null)))));
    when(userDepartmentDAO.countsByDepartment(anyList()))
        .thenReturn(Future.succeededFuture(Map.of(engineering, new DepartmentCounts(1, 5))));

    Map<UUID, DepartmentTree> trees =
        service.getDepartmentTrees(List.of(org, other, empty, org)).result();

    assertThat(trees.get(org).forest().getFirst().getInteger("userCount")).isEqualTo(5);
    assertThat(trees.get(other).forest().getFirst().getString("name")).isEqualTo("Platform");
    assertThat(trees.get(empty).forest()).isEmpty();
    verify(hierarchyService).getNodesByOrganizationIds(anyList());
    verify(userDepartmentDAO).countsByDepartment(anyList());
  }

  @Test
  void noOrganisationsNeedNoQueries() {
    assertThat(service.getDepartmentTrees(List.of()).result()).isEmpty();
    verify(hierarchyService, never()).getNodesByOrganizationIds(anyList());
  }
}

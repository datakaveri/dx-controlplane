package org.cdpg.dx.aaa.organization.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.dao.OrganizationDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationHierarchyNodeDAO;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.common.exception.DxNotFoundException;
import org.junit.jupiter.api.Test;

/** Listing a department's children tells "has none" apart from "does not exist". */
class DepartmentChildrenTest {

  private final UUID org = UUID.randomUUID();
  private final UUID engineering = UUID.randomUUID();
  private final OrganizationHierarchyNodeDAO nodeDAO = mock(OrganizationHierarchyNodeDAO.class);
  private final OrganizationHierarchyServiceImpl service =
      new OrganizationHierarchyServiceImpl(mock(OrganizationDAO.class), nodeDAO);

  @Test
  void unknownDepartmentIsNotFound() {
    when(nodeDAO.getByIdAndOrganizationId(engineering, org))
        .thenReturn(Future.succeededFuture(null));

    Future<List<OrganizationHierarchyNode>> children = service.getChildren(org, engineering);

    assertThat(children.failed()).isTrue();
    assertThat(children.cause()).isInstanceOf(DxNotFoundException.class);
    verify(nodeDAO, never()).getChildren(any(), any());
  }

  @Test
  void departmentWithoutChildrenListsNone() {
    when(nodeDAO.getByIdAndOrganizationId(engineering, org))
        .thenReturn(
            Future.succeededFuture(
                new OrganizationHierarchyNode(
                    engineering, org, null, "Engineering", 1, "engineering",
                    LocalDateTime.parse("2026-11-20T09:30"), null)));
    when(nodeDAO.getChildren(org, engineering)).thenReturn(Future.succeededFuture(List.of()));

    Future<List<OrganizationHierarchyNode>> children = service.getChildren(org, engineering);

    assertThat(children.succeeded()).isTrue();
    assertThat(children.result()).isEmpty();
  }
}

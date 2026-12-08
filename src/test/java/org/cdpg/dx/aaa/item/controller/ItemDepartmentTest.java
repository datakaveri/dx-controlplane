package org.cdpg.dx.aaa.item.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.models.DeptAdminScope;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.common.exception.DxBadRequestException;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.junit.jupiter.api.Test;

/** Which department a new item belongs to when its provider may be in several, or none. */
class ItemDepartmentTest {

  private final UUID orgId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final UUID transport = UUID.randomUUID();
  private final UUID metro = UUID.randomUUID();
  private final UUID finance = UUID.randomUUID();

  private OrganizationUserDepartment membership(UUID node, Role role) {
    return new OrganizationUserDepartment(UUID.randomUUID(), orgId, userId, node, role, null, null);
  }

  private DeptAdminScope adminOfTransport() {
    return DeptAdminScope.of(
        orgId,
        userId,
        List.of(transport),
        List.of(
            new OrganizationHierarchyNode(transport, orgId, null, "T", 1, "t", null, null),
            new OrganizationHierarchyNode(metro, orgId, transport, "M", 2, "t.m", null, null),
            new OrganizationHierarchyNode(finance, orgId, null, "F", 1, "f", null, null)));
  }

  @Test
  void onlyDepartmentIsUsedWhenNoneGiven() {
    assertThat(ItemController.itemDepartment(null, List.of(membership(metro, Role.USER)), null))
        .isEqualTo(metro);
  }

  @Test
  void noDepartmentMeansAnOrgLevelItem() {
    assertThat(ItemController.itemDepartment(null, List.of(), null)).isNull();
  }

  @Test
  void severalDepartmentsNeedAnExplicitChoice() {
    List<OrganizationUserDepartment> memberships =
        List.of(membership(metro, Role.USER), membership(finance, Role.USER));

    assertThatThrownBy(() -> ItemController.itemDepartment(null, memberships, null))
        .isInstanceOf(DxBadRequestException.class)
        .hasMessageContaining("hierarchyNodeId");
    assertThat(ItemController.itemDepartment(finance, memberships, null)).isEqualTo(finance);
  }

  @Test
  void chosenDepartmentMustBeTheProvidersOwn() {
    assertThatThrownBy(
            () ->
                ItemController.itemDepartment(
                    finance, List.of(membership(metro, Role.USER)), null))
        .isInstanceOf(DxForbiddenException.class);
  }

  @Test
  void deptAdminMayChooseAnyDepartmentInTheirSubtree() {
    List<OrganizationUserDepartment> memberships = List.of(membership(transport, Role.DEPT_ADMIN));

    assertThat(ItemController.itemDepartment(metro, memberships, adminOfTransport()))
        .isEqualTo(metro);
    assertThatThrownBy(
            () -> ItemController.itemDepartment(finance, memberships, adminOfTransport()))
        .isInstanceOf(DxForbiddenException.class);
  }
}

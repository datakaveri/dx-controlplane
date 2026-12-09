package org.cdpg.dx.aaa.organization.models;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.models.DeptAdminScope.DepartmentFilter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tree used throughout:
 *
 * <pre>
 *   admin ── child ── grandchild
 *   other ── otherChild
 *   unrelated
 * </pre>
 */
class DeptAdminScopeTest {

  private final UUID orgId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final UUID adminNode = UUID.randomUUID();
  private final UUID childNode = UUID.randomUUID();
  private final UUID grandchildNode = UUID.randomUUID();
  private final UUID otherNode = UUID.randomUUID();
  private final UUID otherChildNode = UUID.randomUUID();
  private final UUID unrelatedNode = UUID.randomUUID();

  private final List<OrganizationHierarchyNode> tree =
      List.of(
          node(adminNode, null, 1),
          node(childNode, adminNode, 2),
          node(grandchildNode, childNode, 3),
          node(otherNode, null, 1),
          node(otherChildNode, otherNode, 2),
          node(unrelatedNode, null, 1));

  private OrganizationHierarchyNode node(UUID id, UUID parent, int level) {
    return new OrganizationHierarchyNode(id, orgId, parent, "n", level, "p", null, null);
  }

  private DeptAdminScope administering(UUID... nodes) {
    return DeptAdminScope.of(orgId, userId, List.of(nodes), tree);
  }

  @Test
  @DisplayName("ALL covers the administered department and every sub-department")
  void allCoversWholeSubtree() {
    assertThat(administering(adminNode).nodeIdStrings(DepartmentFilter.ALL))
        .containsExactlyInAnyOrder(
            adminNode.toString(), childNode.toString(), grandchildNode.toString());
  }

  @Test
  @DisplayName("OWN covers only the administered department")
  void ownCoversOnlyAdministeredDepartment() {
    assertThat(administering(adminNode).nodeIdStrings(DepartmentFilter.OWN))
        .containsExactly(adminNode.toString());
  }

  @Test
  @DisplayName("SUB covers only the sub-departments")
  void subExcludesAdministeredDepartment() {
    assertThat(administering(adminNode).nodeIdStrings(DepartmentFilter.SUB))
        .containsExactlyInAnyOrder(childNode.toString(), grandchildNode.toString());
  }

  @Test
  @DisplayName("SUB on a leaf department matches nothing instead of an empty (dropped) filter")
  void subOnLeafDepartmentMatchesNothing() {
    assertThat(administering(unrelatedNode).nodeIdStrings(DepartmentFilter.SUB))
        .containsExactly(DeptAdminScope.NO_DEPARTMENT);
  }

  @Test
  @DisplayName("strict coverage excludes the administered department itself")
  void strictCoverageExcludesOwnDepartment() {
    DeptAdminScope scope = administering(adminNode);

    assertThat(scope.covers(adminNode)).isTrue();
    assertThat(scope.covers(childNode)).isTrue();
    assertThat(scope.covers(otherNode)).isFalse();
    assertThat(scope.covers(null)).isFalse();
    assertThat(scope.coversStrictly(adminNode)).isFalse();
    assertThat(scope.coversStrictly(childNode)).isTrue();
  }

  @Test
  @DisplayName("several administered departments cover the union of their subtrees")
  void severalDepartmentsCoverUnion() {
    DeptAdminScope scope = administering(adminNode, otherNode);

    assertThat(scope.adminOfNodeIds()).containsExactlyInAnyOrder(adminNode, otherNode);
    assertThat(scope.nodeIds())
        .containsExactlyInAnyOrder(
            adminNode, childNode, grandchildNode, otherNode, otherChildNode);
    assertThat(scope.covers(unrelatedNode)).isFalse();
    assertThat(scope.nodeIdStrings(DepartmentFilter.OWN))
        .containsExactlyInAnyOrder(adminNode.toString(), otherNode.toString());
  }

  @Test
  @DisplayName("an administered department below another one counts as strictly covered")
  void nestedAdministeredDepartmentIsStrictlyCovered() {
    DeptAdminScope scope = administering(adminNode, childNode);

    assertThat(scope.coversStrictly(childNode)).isTrue();
    assertThat(scope.coversStrictly(adminNode)).isFalse();
  }

  @Test
  @DisplayName("administered departments that no longer exist are ignored")
  void missingDepartmentsIgnored() {
    assertThat(DeptAdminScope.of(orgId, userId, List.of(UUID.randomUUID()), tree)).isNull();
    assertThat(administering(adminNode, UUID.randomUUID()).adminOfNodeIds())
        .containsExactly(adminNode);
  }

  @Test
  @DisplayName("member requests anywhere in the subtrees, dept_admin requests only strictly below")
  void approvableScopes() {
    DeptAdminScope scope = administering(adminNode);

    assertThat(scope.approvableScopes())
        .containsExactlyInAnyOrder(
            "member:" + adminNode,
            "member:" + childNode,
            "member:" + grandchildNode,
            "dept_admin:" + childNode,
            "dept_admin:" + grandchildNode)
        .doesNotContain("dept_admin:" + adminNode);
  }

  @Test
  @DisplayName("approvable scopes narrowed to a department filter stay within it")
  void approvableScopesNarrowed() {
    DeptAdminScope scope = administering(adminNode);

    assertThat(scope.approvableScopes(List.of(adminNode.toString())))
        .containsExactly("member:" + adminNode);
    assertThat(scope.approvableScopes(List.of(DeptAdminScope.NO_DEPARTMENT)))
        .containsExactly("member:" + DeptAdminScope.NO_DEPARTMENT);
  }

  @Test
  @DisplayName("departmentScope param defaults to ALL and is case-insensitive")
  void fromParamParsesValues() {
    assertThat(DepartmentFilter.fromParam(null)).isEqualTo(DepartmentFilter.ALL);
    assertThat(DepartmentFilter.fromParam(" ")).isEqualTo(DepartmentFilter.ALL);
    assertThat(DepartmentFilter.fromParam("own")).isEqualTo(DepartmentFilter.OWN);
    assertThat(DepartmentFilter.fromParam("SUB")).isEqualTo(DepartmentFilter.SUB);
  }

  @Test
  @DisplayName("an unknown departmentScope value is rejected")
  void fromParamRejectsUnknownValue() {
    assertThatThrownBy(() -> DepartmentFilter.fromParam("children"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("departmentScope");
  }
}

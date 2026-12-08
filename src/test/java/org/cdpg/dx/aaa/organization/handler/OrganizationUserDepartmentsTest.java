package org.cdpg.dx.aaa.organization.handler;

import static org.assertj.core.api.Assertions.assertThat;

import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.models.OrganizationUser;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.util.DepartmentPaths;
import org.junit.jupiter.api.Test;

class OrganizationUserDepartmentsTest {

  private final UUID orgId = UUID.randomUUID();
  private final UUID userId = UUID.randomUUID();
  private final UUID transport = UUID.randomUUID();
  private final UUID metro = UUID.randomUUID();
  private final UUID finance = UUID.randomUUID();

  private final DepartmentPaths departments =
      new DepartmentPaths(
          List.of(
              new OrganizationHierarchyNode(
                  transport, orgId, null, "Transport", 1, "transport", null, null),
              new OrganizationHierarchyNode(
                  metro, orgId, transport, "Metro", 2, "transport.metro", null, null),
              new OrganizationHierarchyNode(
                  finance, orgId, null, "Finance", 1, "finance", null, null)));

  private OrganizationUser user(Role role) {
    return new OrganizationUser(
        UUID.randomUUID(), orgId, userId, "name", role, "title", "emp", null, "a@b.c", null, null);
  }

  private OrganizationUserDepartment membership(UUID node, Role role) {
    return new OrganizationUserDepartment(UUID.randomUUID(), orgId, userId, node, role, null, null);
  }

  @Test
  void memberOfSeveralDepartmentsListsEachWithTheirRole() {
    JsonObject json =
        OrganizationUserHandler.toJsonWithDepartments(
            user(Role.DEPT_ADMIN),
            List.of(membership(metro, Role.USER), membership(finance, Role.DEPT_ADMIN)),
            departments);

    JsonArray list = json.getJsonArray("departments");
    assertThat(list).hasSize(2);
    assertThat(list.getJsonObject(0).getString("path")).isEqualTo("transport.metro");
    assertThat(list.getJsonObject(0).getString("role")).isEqualTo("member");
    assertThat(list.getJsonObject(0).getJsonArray("hierarchy")).hasSize(2);
    assertThat(list.getJsonObject(1).getString("path")).isEqualTo("finance");
    assertThat(list.getJsonObject(1).getString("role")).isEqualTo("dept_admin");
    assertThat(json.getString("role")).isEqualTo("dept_admin");
  }

  @Test
  void orgLevelMemberHasNoDepartments() {
    JsonObject json =
        OrganizationUserHandler.toJsonWithDepartments(user(Role.USER), List.of(), departments);

    assertThat(json.getJsonArray("departments")).isEmpty();
  }

  @Test
  void membershipOfAnUnknownDepartmentIsSkipped() {
    JsonObject json =
        OrganizationUserHandler.toJsonWithDepartments(
            user(Role.USER), List.of(membership(UUID.randomUUID(), Role.USER)), departments);

    assertThat(json.getJsonArray("departments")).isEmpty();
  }
}

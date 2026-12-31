package org.cdpg.dx.aaa.organization.util;

import static org.assertj.core.api.Assertions.assertThat;

import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.models.DepartmentCounts;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.junit.jupiter.api.Test;

/** The one nested shape every department listing and request uses. */
class DepartmentTreeTest {

  private static final UUID ORG = UUID.randomUUID();
  private static final UUID GOOGLE = UUID.randomUUID();
  private static final UUID ENGINEERING = UUID.randomUUID();
  private static final UUID PLATFORM = UUID.randomUUID();
  private static final UUID DATA = UUID.randomUUID();
  private static final UUID HR = UUID.randomUUID();
  private static final UUID FINANCE = UUID.randomUUID();

  private static OrganizationHierarchyNode node(
      UUID id, UUID parentId, String name, int level, String path) {
    return new OrganizationHierarchyNode(
        id, ORG, parentId, name, level, path, LocalDateTime.parse("2026-11-20T09:30"), null);
  }

  /** Google > Engineering > Platform > Data Services, Google > HR; Finance -- in path order. */
  private static final List<OrganizationHierarchyNode> NODES =
      List.of(
          node(FINANCE, null, "Finance", 1, "finance"),
          node(GOOGLE, null, "Google", 1, "google"),
          node(ENGINEERING, GOOGLE, "Engineering", 2, "google.engineering"),
          node(PLATFORM, ENGINEERING, "Platform", 3, "google.engineering.platform"),
          node(DATA, PLATFORM, "Data Services", 4, "google.engineering.platform.data_services"),
          node(HR, GOOGLE, "HR", 2, "google.hr"));

  private static final Map<UUID, DepartmentCounts> COUNTS =
      Map.of(
          GOOGLE, new DepartmentCounts(1, 2),
          ENGINEERING, new DepartmentCounts(1, 8),
          DATA, new DepartmentCounts(0, 3));

  private final DepartmentTree tree = new DepartmentTree(NODES, COUNTS);

  private static List<String> names(JsonArray departments) {
    return departments.stream().map(d -> ((JsonObject) d).getString("name")).toList();
  }

  private static JsonObject only(JsonArray departments) {
    assertThat(departments).hasSize(1);
    return departments.getJsonObject(0);
  }

  @Test
  void forestNestsEveryLevelUnderSubDepartments() {
    List<JsonObject> roots = tree.forest();

    assertThat(roots).extracting(r -> r.getString("name")).containsExactly("Finance", "Google");
    JsonObject google = roots.get(1);
    assertThat(names(google.getJsonArray("subDepartments"))).containsExactly("Engineering", "HR");
    JsonObject engineering = google.getJsonArray("subDepartments").getJsonObject(0);
    JsonObject platform = only(engineering.getJsonArray("subDepartments"));
    JsonObject data = only(platform.getJsonArray("subDepartments"));
    assertThat(data.getString("name")).isEqualTo("Data Services");
    assertThat(data.getJsonArray("subDepartments")).isEmpty();
  }

  @Test
  void everyDepartmentCarriesTheSameFieldsAndItsOwnCounts() {
    JsonObject google = tree.forest().get(1);
    assertThat(google.fieldNames())
        .containsExactlyInAnyOrder(
            "id", "name", "path", "level", "createdAt", "adminCount", "userCount",
            "subDepartments");
    assertThat(google.getString("id")).isEqualTo(GOOGLE.toString());
    assertThat(google.getString("createdAt")).isEqualTo("2026-11-20T09:30");
    // Own members only: Engineering's 8 are not added to Google's 2.
    assertThat(google.getInteger("adminCount")).isEqualTo(1);
    assertThat(google.getInteger("userCount")).isEqualTo(2);
    JsonObject hr = google.getJsonArray("subDepartments").getJsonObject(1);
    assertThat(hr.getInteger("adminCount")).isZero();
    assertThat(hr.getInteger("userCount")).isZero();
    assertThat(hr.getJsonArray("subDepartments")).isEmpty();
  }

  @Test
  void anEmptyOrganisationHasNoDepartments() {
    assertThat(DepartmentTree.empty().forest()).isEmpty();
    assertThat(DepartmentTree.empty().chain(GOOGLE)).isNull();
  }

  @Test
  void forestFromGivenRootsSkipsRootsInsideOtherRoots() {
    // Administers Engineering and Data Services (below it) and Finance.
    List<JsonObject> roots = tree.forest(List.of(DATA, ENGINEERING, FINANCE, UUID.randomUUID()));

    assertThat(roots).extracting(r -> r.getString("name")).containsExactly("Finance", "Engineering");
    assertThat(names(roots.get(1).getJsonArray("subDepartments"))).containsExactly("Platform");
  }

  @Test
  void chainNestsFromTheTopLevelDownToTheDepartment() {
    JsonObject google = tree.chain(DATA);

    assertThat(google.getString("name")).isEqualTo("Google");
    // Only the next department on the way down, not Google's other sub-departments.
    JsonObject engineering = only(google.getJsonArray("subDepartments"));
    assertThat(engineering.getString("name")).isEqualTo("Engineering");
    assertThat(engineering.getInteger("userCount")).isEqualTo(8);
    JsonObject platform = only(engineering.getJsonArray("subDepartments"));
    JsonObject data = only(platform.getJsonArray("subDepartments"));
    assertThat(data.getString("id")).isEqualTo(DATA.toString());
    assertThat(data.getInteger("userCount")).isEqualTo(3);
    assertThat(data.getJsonArray("subDepartments")).isEmpty();
  }

  @Test
  void chainListsTheDepartmentsOwnSubDepartments() {
    JsonObject google = tree.chain(ENGINEERING);

    JsonObject engineering = only(google.getJsonArray("subDepartments"));
    assertThat(names(engineering.getJsonArray("subDepartments"))).containsExactly("Platform");
  }

  @Test
  void chainOfATopLevelDepartmentIsItsSubtree() {
    assertThat(tree.chain(FINANCE).getString("name")).isEqualTo("Finance");
    assertThat(tree.chain(FINANCE).getJsonArray("subDepartments")).isEmpty();
  }

  @Test
  void addToPutsTheDepartmentWithItsNestedHierarchy() {
    JsonObject json = tree.addTo(new JsonObject().put("status", "pending"), PLATFORM);

    JsonObject department = json.getJsonObject("department");
    assertThat(department.getString("id")).isEqualTo(PLATFORM.toString());
    assertThat(department.getString("name")).isEqualTo("Platform");
    assertThat(department.getString("path")).isEqualTo("google.engineering.platform");
    assertThat(department.getJsonObject("hierarchy")).isEqualTo(tree.chain(PLATFORM));
    assertThat(json.getString("status")).isEqualTo("pending");
  }

  @Test
  void addToLeavesOutAnUnknownOrMissingDepartment() {
    assertThat(tree.addTo(new JsonObject(), null).containsKey("department")).isFalse();
    assertThat(tree.addTo(new JsonObject(), UUID.randomUUID()).containsKey("department"))
        .isFalse();
  }

  @Test
  void aDepartmentWhoseParentIsMissingIsTreatedAsTopLevel() {
    UUID orphan = UUID.randomUUID();
    DepartmentTree partial =
        new DepartmentTree(
            List.of(node(orphan, UUID.randomUUID(), "Orphan", 2, "gone.orphan")), Map.of());

    assertThat(partial.forest()).extracting(r -> r.getString("name")).containsExactly("Orphan");
    assertThat(partial.chain(orphan).getString("name")).isEqualTo("Orphan");
  }
}

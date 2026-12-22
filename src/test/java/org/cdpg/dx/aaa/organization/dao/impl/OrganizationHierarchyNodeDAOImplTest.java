package org.cdpg.dx.aaa.organization.dao.impl;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.cdpg.dx.aaa.organization.models.DepartmentDeletion.AffectedRequest;
import org.junit.jupiter.api.Test;

class OrganizationHierarchyNodeDAOImplTest {

  @Test
  void readsTheRequestsADeletionClosed() {
    UUID id = UUID.randomUUID();
    UUID user = UUID.randomUUID();
    UUID node = UUID.randomUUID();
    String rows =
        "[{\"id\":\"%s\",\"user_id\":\"%s\",\"requested_node_id\":\"%s\",\"requested_role\":\"dept_admin\"},"
                .formatted(id, user, node)
            + "{\"id\":\"%s\",\"user_id\":\"%s\",\"requested_node_id\":null}]"
                .formatted(UUID.randomUUID(), user);

    assertThat(OrganizationHierarchyNodeDAOImpl.affected(rows))
        .hasSize(2)
        .first()
        .isEqualTo(new AffectedRequest(id, user, node, "dept_admin"));
    assertThat(OrganizationHierarchyNodeDAOImpl.affected(rows).get(1).nodeId()).isNull();
    assertThat(OrganizationHierarchyNodeDAOImpl.affected("[]")).isEmpty();
    assertThat(OrganizationHierarchyNodeDAOImpl.affected(null)).isEmpty();
  }
}

package org.cdpg.dx.aaa.organization.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import io.vertx.junit5.VertxExtension;
import io.vertx.junit5.VertxTestContext;
import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.dao.OrganizationDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationHierarchyNodeDAO;
import org.cdpg.dx.aaa.organization.models.OrganizationHierarchyNode;
import org.cdpg.dx.aaa.organization.models.ProposedDepartmentNode;
import org.cdpg.dx.common.exception.DxConflictException;
import org.cdpg.dx.common.exception.DxNotFoundException;
import org.cdpg.dx.common.exception.DxValidationException;
import org.cdpg.dx.testutil.VertxFutureAssert;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

/** Adding departments after an organisation's tree was first defined. */
@ExtendWith({VertxExtension.class, MockitoExtension.class})
class AddDepartmentsLaterTest {

  private final UUID orgId = UUID.randomUUID();
  private final UUID finance = UUID.randomUUID();

  private static ProposedDepartmentNode dept(String name, ProposedDepartmentNode... subs) {
    return new ProposedDepartmentNode(name, List.of(subs));
  }

  private OrganizationHierarchyNode node(UUID id, UUID parent, String name, int level, String path) {
    return new OrganizationHierarchyNode(id, orgId, parent, name, level, path, null, null);
  }

  @Nested
  class Hierarchy {

    @Mock private OrganizationDAO organizationDAO;
    @Mock private OrganizationHierarchyNodeDAO nodeDAO;

    private OrganizationHierarchyServiceImpl service;

    @BeforeEach
    void setUp() {
      service = new OrganizationHierarchyServiceImpl(organizationDAO, nodeDAO);
    }

    @Test
    @SuppressWarnings("unchecked")
    void addsUnderAnExistingDepartmentWithCorrectLevelsAndPaths(VertxTestContext ctx) {
      when(nodeDAO.getByIdAndOrganizationId(finance, orgId))
          .thenReturn(Future.succeededFuture(node(finance, null, "Finance", 1, "finance")));
      when(nodeDAO.getChildren(orgId, finance))
          .thenReturn(Future.succeededFuture(
              List.of(node(UUID.randomUUID(), finance, "Audit", 2, "finance.audit"))));
      ArgumentCaptor<List<OrganizationHierarchyNode>> inserted = ArgumentCaptor.forClass(List.class);
      when(nodeDAO.insertTree(inserted.capture()))
          .thenAnswer(inv -> Future.succeededFuture(inv.getArgument(0)));

      VertxFutureAssert.assertFutureSuccess(
          service.addDepartments(orgId, finance, List.of(dept("Payments", dept("Refunds")))), ctx,
          nodes -> {
            List<OrganizationHierarchyNode> created = inserted.getValue();
            assertThat(created).extracting(OrganizationHierarchyNode::name)
                .containsExactly("Payments", "Refunds");
            assertThat(created.get(0).parentId()).isEqualTo(finance);
            assertThat(created.get(0).level()).isEqualTo(2);
            assertThat(created.get(0).path()).isEqualTo("finance.payments");
            assertThat(created.get(1).parentId()).isEqualTo(created.get(0).id());
            assertThat(created.get(1).level()).isEqualTo(3);
            assertThat(created.get(1).path()).isEqualTo("finance.payments.refunds");
          });
    }

    @Test
    @SuppressWarnings("unchecked")
    void addingBesideAnExistingLevelNeverTouchesExistingDepartments(VertxTestContext ctx) {
      UUID audit = UUID.randomUUID();
      when(nodeDAO.getByIdAndOrganizationId(finance, orgId))
          .thenReturn(Future.succeededFuture(node(finance, null, "Finance", 1, "finance")));
      when(nodeDAO.getChildren(orgId, finance))
          .thenReturn(
              Future.succeededFuture(List.of(node(audit, finance, "Audit", 2, "finance.audit"))));
      ArgumentCaptor<List<OrganizationHierarchyNode>> inserted = ArgumentCaptor.forClass(List.class);
      when(nodeDAO.insertTree(inserted.capture()))
          .thenAnswer(inv -> Future.succeededFuture(inv.getArgument(0)));

      // "Between" Finance and Audit: creates a new branch, Audit stays directly under Finance.
      VertxFutureAssert.assertFutureSuccess(
          service.addDepartments(orgId, finance, List.of(dept("Controls", dept("Audit")))), ctx,
          nodes -> {
            assertThat(inserted.getValue()).extracting(OrganizationHierarchyNode::path)
                .containsExactly("finance.controls", "finance.controls.audit");
            assertThat(inserted.getValue()).extracting(OrganizationHierarchyNode::id)
                .doesNotContain(finance, audit);
            verify(nodeDAO, never()).update(any(), any());
          });
    }

    @Test
    void addsTopLevelDepartmentsToAnExistingTree(VertxTestContext ctx) {
      when(nodeDAO.getChildren(orgId, null))
          .thenReturn(Future.succeededFuture(List.of(node(finance, null, "Finance", 1, "finance"))));
      when(nodeDAO.insertTree(any()))
          .thenAnswer(inv -> Future.succeededFuture(inv.getArgument(0)));

      VertxFutureAssert.assertFutureSuccess(
          service.addDepartments(orgId, null, List.of(dept("Legal"))), ctx,
          nodes -> {
            assertThat(nodes).hasSize(1);
            assertThat(nodes.getFirst().level()).isEqualTo(1);
            assertThat(nodes.getFirst().parentId()).isNull();
          });
    }

    @Test
    void nameClashWithAnExistingSiblingIsAConflict(VertxTestContext ctx) {
      when(nodeDAO.getChildren(orgId, null))
          .thenReturn(Future.succeededFuture(List.of(node(finance, null, "Finance", 1, "finance"))));

      VertxFutureAssert.assertFutureFailure(
          service.addDepartments(orgId, null, List.of(dept("  finance "))), ctx,
          err -> {
            assertThat(err).isInstanceOf(DxConflictException.class);
            verify(nodeDAO, never()).insertTree(any());
          });
    }

    @Test
    void unknownParentIsNotFound(VertxTestContext ctx) {
      when(nodeDAO.getByIdAndOrganizationId(finance, orgId)).thenReturn(Future.succeededFuture(null));

      VertxFutureAssert.assertFutureFailureType(
          service.addDepartments(orgId, finance, List.of(dept("Payments"))), ctx,
          DxNotFoundException.class);
    }

    @Test
    void blankNameIsABadRequestNotAConflict(VertxTestContext ctx) {
      VertxFutureAssert.assertFutureFailure(
          service.addDepartments(orgId, null, List.of(dept(" "))), ctx,
          err -> {
            assertThat(err).isInstanceOf(DxValidationException.class);
            verify(nodeDAO, never()).getChildren(any(), any());
          });
    }
  }
}

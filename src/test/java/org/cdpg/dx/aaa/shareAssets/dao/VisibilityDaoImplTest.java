package org.cdpg.dx.aaa.shareAssets.dao;

import static org.assertj.core.api.Assertions.assertThat;
import static org.cdpg.dx.testutil.VertxFutureAssert.assertFutureSuccess;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;
import io.vertx.junit5.VertxExtension;
import io.vertx.junit5.VertxTestContext;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.shareAssets.dao.VisibilityDao.ItemScope;
import org.cdpg.dx.aaa.shareAssets.dao.impl.VisibilityDaoImpl;
import org.cdpg.dx.aaa.shareAssets.dao.model.VisibilityEntity;
import org.cdpg.dx.database.postgres.models.InsertQuery;
import org.cdpg.dx.database.postgres.models.QueryResult;
import org.cdpg.dx.database.postgres.models.UpdateQuery;
import org.cdpg.dx.database.postgres.service.PostgresService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith({VertxExtension.class, MockitoExtension.class})
@DisplayName("Share rows snapshot the item's organization / department")
class VisibilityDaoImplTest {

  @Mock private PostgresService postgresService;

  private VisibilityDaoImpl dao;

  @BeforeEach
  void setUp() {
    dao = new VisibilityDaoImpl(postgresService);
  }

  @Test
  @DisplayName("writes item_organization_id and item_hierarchy_node_id when known")
  void insertsItemScopeColumns(VertxTestContext ctx) {
    UUID itemId = UUID.randomUUID();
    UUID sharedBy = UUID.randomUUID();
    UUID userId = UUID.randomUUID();
    UUID orgId = UUID.randomUUID();
    UUID nodeId = UUID.randomUUID();
    when(postgresService.insert(any())).thenReturn(Future.succeededFuture(new QueryResult()));

    assertFutureSuccess(
        dao.shareWithUsers(itemId, sharedBy, List.of(userId), new ItemScope(orgId, nodeId)),
        ctx,
        v -> {
          ArgumentCaptor<InsertQuery> captor = ArgumentCaptor.forClass(InsertQuery.class);
          verify(postgresService).insert(captor.capture());
          InsertQuery query = captor.getValue();

          assertThat(query.getColumns())
              .containsExactly(
                  "item_id",
                  "share_type",
                  "user_id",
                  "shared_by",
                  "status",
                  "item_organization_id",
                  "item_hierarchy_node_id");
          assertThat(query.getValues())
              .containsExactly(
                  itemId.toString(),
                  "USER",
                  userId.toString(),
                  sharedBy.toString(),
                  "ACTIVE",
                  orgId.toString(),
                  nodeId.toString());
        });
  }

  @Test
  @DisplayName("omits the scope columns for an item with no organization (independent provider)")
  void omitsUnknownScopeColumns(VertxTestContext ctx) {
    UUID orgTarget = UUID.randomUUID();
    when(postgresService.insert(any())).thenReturn(Future.succeededFuture(new QueryResult()));

    assertFutureSuccess(
        dao.shareWithOrganizations(
            UUID.randomUUID(), UUID.randomUUID(), List.of(orgTarget), ItemScope.NONE),
        ctx,
        v -> {
          ArgumentCaptor<InsertQuery> captor = ArgumentCaptor.forClass(InsertQuery.class);
          verify(postgresService).insert(captor.capture());
          assertThat(captor.getValue().getColumns())
              .containsExactly("item_id", "share_type", "org_id", "shared_by", "status");
        });
  }

  @Test
  @DisplayName("revoking a user or organization share also stamps updated_at")
  void revokeStampsUpdatedAt(VertxTestContext ctx) {
    when(postgresService.update(any())).thenReturn(Future.succeededFuture(new QueryResult()));
    LocalDateTime before = LocalDateTime.now();

    assertFutureSuccess(
        dao.revokeUserShare(UUID.randomUUID(), List.of(UUID.randomUUID()))
            .compose(
                v -> dao.revokeOrganizationShare(UUID.randomUUID(), List.of(UUID.randomUUID()))),
        ctx,
        v -> {
          ArgumentCaptor<UpdateQuery> captor = ArgumentCaptor.forClass(UpdateQuery.class);
          verify(postgresService, times(2)).update(captor.capture());
          for (UpdateQuery query : captor.getAllValues()) {
            assertThat(query.getColumns()).containsExactly("status", "updated_at");
            assertThat(query.getValues().get(0)).isEqualTo("DELETED");
            assertThat(LocalDateTime.parse((String) query.getValues().get(1)))
                .isAfterOrEqualTo(before);
          }
        });
  }

  @Test
  @DisplayName("entity reads the scope columns and only emits item details once enriched")
  void entityScopeColumnsAndItemDetails() {
    UUID orgId = UUID.randomUUID();
    UUID nodeId = UUID.randomUUID();
    UUID itemId = UUID.randomUUID();
    VisibilityEntity entity =
        new VisibilityEntity(
            new JsonObject()
                .put("id", UUID.randomUUID().toString())
                .put("item_id", itemId.toString())
                .put("share_type", "USER")
                .put("user_id", UUID.randomUUID().toString())
                .put("shared_by", UUID.randomUUID().toString())
                .put("status", "ACTIVE")
                .put("item_organization_id", orgId.toString())
                .put("item_hierarchy_node_id", nodeId.toString()));

    assertThat(entity.getItemOrganizationId()).isEqualTo(orgId);
    assertThat(entity.getItemHierarchyNodeId()).isEqualTo(nodeId);
    assertThat(entity.toJson().containsKey("item")).isFalse();

    entity.setItemDetails(new JsonObject().put("name", "Rainfall"));
    assertThat(entity.toJson().getJsonObject("item"))
        .isEqualTo(new JsonObject().put("name", "Rainfall").put("id", itemId.toString()));
  }
}

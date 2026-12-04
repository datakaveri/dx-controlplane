package org.cdpg.dx.aaa.shareAssets.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.cdpg.dx.testutil.VertxFutureAssert.assertFutureSuccess;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.junit5.VertxExtension;
import io.vertx.junit5.VertxTestContext;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.service.OrganizationService;
import org.cdpg.dx.aaa.shareAssets.dao.VisibilityDao;
import org.cdpg.dx.aaa.shareAssets.dao.VisibilityDao.ItemScope;
import org.cdpg.dx.aaa.shareAssets.dao.model.VisibilityEntity;
import org.cdpg.dx.aaa.shareAssets.service.impl.VisibilityServiceImpl;
import org.cdpg.dx.common.request.PaginatedRequest;
import org.cdpg.dx.common.util.PaginationInfo;
import org.cdpg.dx.database.elastic.model.ElasticsearchResponse;
import org.cdpg.dx.database.elastic.service.ElasticsearchService;
import org.cdpg.dx.database.postgres.models.PaginatedResult;
import org.cdpg.dx.keycloak.service.KeycloakUserService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith({VertxExtension.class, MockitoExtension.class})
@DisplayName("VisibilityService share listings")
class VisibilityServiceImplTest {

  private static final String DOC_INDEX = "cat-index";

  @Mock private VisibilityDao visibilityDao;
  @Mock private KeycloakUserService keycloakUserService;
  @Mock private OrganizationService organizationService;
  @Mock private ElasticsearchService elasticsearchService;

  private VisibilityServiceImpl service;

  @BeforeEach
  void setUp() {
    service =
        new VisibilityServiceImpl(
            visibilityDao, keycloakUserService, organizationService, elasticsearchService, DOC_INDEX);
    // User / org lookups are best effort; failing them keeps the records with ids only.
    lenient()
        .when(keycloakUserService.getUserById(any()))
        .thenReturn(Future.failedFuture("not stubbed"));
    lenient()
        .when(organizationService.getOrganizationById(any()))
        .thenReturn(Future.failedFuture("not stubbed"));
  }

  private static VisibilityEntity share(UUID itemId) {
    return new VisibilityEntity()
        .setId(UUID.randomUUID())
        .setItemId(itemId)
        .setVisibilityType("USER")
        .setUserId(UUID.randomUUID())
        .setSharedBy(UUID.randomUUID())
        .setStatus("ACTIVE");
  }

  private static PaginatedRequest anyRequest() {
    return new PaginatedRequest(1, 10, Map.of(), List.of(), List.of(), Map.of());
  }

  @Test
  @DisplayName("listShares attaches catalogue item details and keeps the pagination info")
  void listSharesEnrichesItemDetails(VertxTestContext ctx) {
    UUID found = UUID.randomUUID();
    UUID missing = UUID.randomUUID();
    UUID failing = UUID.randomUUID();
    List<VisibilityEntity> rows = List.of(share(found), share(found), share(missing), share(failing));
    PaginationInfo pageInfo = PaginationInfo.from(1, 10, 4);

    when(visibilityDao.listShares(any()))
        .thenReturn(Future.succeededFuture(new PaginatedResult<>(pageInfo, rows)));

    JsonObject source =
        new JsonObject()
            .put("name", "Rainfall")
            .put("type", new JsonArray().add("adex:Resource").add("adex:Dataset"))
            .put("organization", "Acme")
            .put("organizationId", UUID.randomUUID().toString())
            .put("ownerUserId", UUID.randomUUID().toString());

    when(elasticsearchService.getSingleDocument(eq(DOC_INDEX), any()))
        .thenReturn(
            Future.succeededFuture(new ElasticsearchResponse(found.toString(), source)),
            Future.succeededFuture(new ElasticsearchResponse()),
            Future.failedFuture("es down"));

    assertFutureSuccess(
        service.listShares(anyRequest()),
        ctx,
        page -> {
          assertThat(page.paginationInfo()).isSameAs(pageInfo);
          List<JsonObject> json = page.data().stream().map(VisibilityEntity::toJson).toList();

          JsonObject item = json.get(0).getJsonObject("item");
          assertThat(item.getString("id")).isEqualTo(found.toString());
          assertThat(item.getString("name")).isEqualTo("Rainfall");
          assertThat(item.getString("type")).isEqualTo("adex:Dataset");
          assertThat(item.getString("organization")).isEqualTo("Acme");
          assertThat(json.get(1).getJsonObject("item")).isEqualTo(item);

          // A missing item and a failed lookup both leave the record without item details.
          assertThat(json.get(2).containsKey("item")).isFalse();
          assertThat(json.get(3).containsKey("item")).isFalse();
          assertThat(json.get(3).getString("itemId")).isEqualTo(failing.toString());
        });
  }

  @Test
  @DisplayName("shareAssets passes the item scope through to the DAO")
  void shareAssetsSnapshotsItemScope(VertxTestContext ctx) {
    UUID itemId = UUID.randomUUID();
    UUID sharedBy = UUID.randomUUID();
    UUID orgId = UUID.randomUUID();
    ItemScope scope = new ItemScope(UUID.randomUUID(), UUID.randomUUID());

    when(organizationService.getOrganizationById(orgId)).thenReturn(Future.succeededFuture(null));
    when(visibilityDao.hasActiveOrganizationShare(itemId, orgId))
        .thenReturn(Future.succeededFuture(false));
    when(visibilityDao.shareWithOrganizations(eq(itemId), eq(sharedBy), anyList(), eq(scope)))
        .thenReturn(Future.succeededFuture());

    assertFutureSuccess(
        service.shareAssets(itemId, "ORGANIZATION", sharedBy, List.of(orgId), scope),
        ctx,
        v -> verify(visibilityDao).shareWithOrganizations(itemId, sharedBy, List.of(orgId), scope));
  }
}

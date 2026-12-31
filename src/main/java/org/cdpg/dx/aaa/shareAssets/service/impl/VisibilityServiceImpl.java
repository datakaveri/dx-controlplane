package org.cdpg.dx.aaa.shareAssets.service.impl;

import static org.cdpg.dx.aaa.shareAssets.util.Constants.DB_ITEM_ID;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.USER;
import static org.cdpg.dx.database.elastic.util.Constants.SOURCE_ONLY;

import io.vertx.core.CompositeFuture;
import io.vertx.core.Future;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cdpg.dx.aaa.organization.service.OrganizationService;
import org.cdpg.dx.aaa.shareAssets.dao.VisibilityDao;
import org.cdpg.dx.aaa.shareAssets.dao.VisibilityDao.ItemScope;
import org.cdpg.dx.aaa.shareAssets.dao.model.VisibilityEntity;
import org.cdpg.dx.aaa.shareAssets.service.VisibilityService;
import org.cdpg.dx.common.exception.DxConflictException;
import org.cdpg.dx.common.request.PaginatedRequest;
import org.cdpg.dx.common.util.PaginationInfo;
import org.cdpg.dx.database.elastic.model.ElasticsearchResponse;
import org.cdpg.dx.database.elastic.model.QueryDecoder;
import org.cdpg.dx.database.elastic.service.ElasticsearchService;
import org.cdpg.dx.database.postgres.models.PaginatedResult;
import org.cdpg.dx.keycloak.service.KeycloakUserService;

public class VisibilityServiceImpl implements VisibilityService {

  private static final Logger LOGGER = LogManager.getLogger(VisibilityServiceImpl.class);

  /** Item ids per Elasticsearch lookup, well inside the terms-query and result-window limits. */
  private static final int ITEM_LOOKUP_BATCH_SIZE = 1000;

  private final VisibilityDao visibilityDao;
  private final KeycloakUserService keycloakUserService;
  private final OrganizationService organizationService;
  private final ElasticsearchService elasticsearchService;
  private final String docIndex;

  public VisibilityServiceImpl(
      VisibilityDao visibilityDao,
      KeycloakUserService keycloakUserService,
      OrganizationService organizationService,
      ElasticsearchService elasticsearchService,
      String docIndex) {
    this.visibilityDao = visibilityDao;
    this.keycloakUserService = keycloakUserService;
    this.organizationService = organizationService;
    this.elasticsearchService = elasticsearchService;
    this.docIndex = docIndex;
  }

  @Override
  public Future<Void> shareAssets(
      UUID itemId, String shareType, UUID sharedBy, List<UUID> ids, ItemScope itemScope) {

    if (USER.equalsIgnoreCase(shareType)) {

      return validateUsers(ids)
          .compose(v -> validateDuplicateUserShares(itemId, ids))
          .compose(v -> visibilityDao.shareWithUsers(itemId, sharedBy, ids, itemScope));
    }

    return validateOrganizations(ids)
        .compose(v -> validateDuplicateOrganizationShares(itemId, ids))
        .compose(v -> visibilityDao.shareWithOrganizations(itemId, sharedBy, ids, itemScope));
  }

  private Future<Void> validateUsers(List<UUID> userIds) {

    List<Future> futures =
        userIds.stream()
            .map(keycloakUserService::getUserById)
            .map(future -> future.mapEmpty())
            .collect(Collectors.toList());

    return CompositeFuture.all(futures).mapEmpty();
  }

  private Future<Void> validateOrganizations(List<UUID> orgIds) {

    List<Future> futures =
        orgIds.stream()
            .map(organizationService::getOrganizationById)
            .map(future -> future.mapEmpty())
            .collect(Collectors.toList());

    return CompositeFuture.all(futures).mapEmpty();
  }

  private Future<Void> validateDuplicateUserShares(UUID itemId, List<UUID> userIds) {

    List<Future> futures =
        userIds.stream()
            .map(
                userId ->
                    visibilityDao
                        .hasActiveUserShare(itemId, userId)
                        .compose(
                            exists -> {
                              if (exists) {
                                return Future.failedFuture(
                                    new DxConflictException(
                                        "Asset already shared with user : " + userId));
                              }

                              return Future.succeededFuture((Void) null);
                            }))
            .collect(Collectors.toList());

    return CompositeFuture.all(futures).mapEmpty();
  }

  private Future<Void> validateDuplicateOrganizationShares(UUID itemId, List<UUID> orgIds) {

    List<Future> futures =
        orgIds.stream()
            .map(
                orgId ->
                    visibilityDao
                        .hasActiveOrganizationShare(itemId, orgId)
                        .compose(
                            exists -> {
                              if (exists) {
                                return Future.failedFuture(
                                    new DxConflictException(
                                        "Asset already shared with organization : " + orgId));
                              }

                              return Future.succeededFuture((Void) null);
                            }))
            .collect(Collectors.toList());

    return CompositeFuture.all(futures).mapEmpty();
  }

  @Override
  public Future<Void> revokeAssets(UUID itemId, String shareType, List<UUID> ids) {

    if (USER.equalsIgnoreCase(shareType)) {
      return visibilityDao.revokeUserShare(itemId, ids);
    }

    return visibilityDao.revokeOrganizationShare(itemId, ids);
  }

  @Override
  public Future<List<VisibilityEntity>> getAssetsSharedWithMe(UUID userId, String orgId) {

    return visibilityDao.getAssetsSharedWithMe(userId, orgId).compose(this::enrichWithDetails);
  }

  @Override
  public Future<List<VisibilityEntity>> getVisibilityDetails(UUID itemId) {

    return visibilityDao.getVisibilityDetails(itemId).compose(this::enrichWithDetails);
  }

  @Override
  public Future<PaginatedResult<VisibilityEntity>> listShares(
      PaginatedRequest request, Boolean itemActive) {

    Future<PaginatedResult<VisibilityEntity>> page =
        itemActive == null
            ? visibilityDao.listShares(request)
            : listSharesByItemActivity(request, itemActive);

    return page.compose(
        p -> enrichWithDetails(p.data()).compose(this::enrichWithItemDetails).map(p));
  }

  /**
   * Narrows the listing to the shares whose item is active in the catalogue ({@code itemActive})
   * or is still in the catalogue but not active ({@code !itemActive}); shares of items no longer
   * in the catalogue are in neither. Item status lives in Elasticsearch, not on the share row, so
   * the distinct items the listing would cover are looked up there first and the page is then
   * read with {@code item_id IN (...)}.
   */
  private Future<PaginatedResult<VisibilityEntity>> listSharesByItemActivity(
      PaginatedRequest request, boolean itemActive) {

    return visibilityDao
        .listSharedItemIds(request)
        .compose(
            sharedIds -> {
              if (itemActive) {
                return itemIdsInCatalogue(sharedIds, true)
                    .map(activeIds -> keepInOrder(sharedIds, activeIds));
              }
              Future<Set<String>> existing = itemIdsInCatalogue(sharedIds, false);
              Future<Set<String>> active = itemIdsInCatalogue(sharedIds, true);
              return Future.all(existing, active)
                  .map(
                      v -> {
                        Set<String> inactive = new HashSet<>(existing.result());
                        inactive.removeAll(active.result());
                        return keepInOrder(sharedIds, inactive);
                      });
            })
        .compose(
            itemIds -> {
              // An empty list filter is dropped by the query builder and would widen the result.
              if (itemIds.isEmpty()) {
                return Future.succeededFuture(
                    new PaginatedResult<VisibilityEntity>(
                        PaginationInfo.from(request.page(), request.size(), 0), List.of()));
              }
              Map<String, Object> filters = new HashMap<>(request.filters());
              filters.put(DB_ITEM_ID, itemIds);
              return visibilityDao.listShares(
                  new PaginatedRequest(
                      request.page(),
                      request.size(),
                      filters,
                      request.temporalRequests(),
                      request.orderByList(),
                      request.fuzzyFilters()));
            });
  }

  private static List<String> keepInOrder(Set<String> ids, Set<String> keep) {
    return ids.stream().filter(keep::contains).toList();
  }

  /**
   * The ids among {@code itemIds} that are in the catalogue, or with {@code activeOnly} that are
   * active there, looked up in batches.
   */
  private Future<Set<String>> itemIdsInCatalogue(Set<String> itemIds, boolean activeOnly) {

    if (itemIds.isEmpty()) {
      return Future.succeededFuture(Set.of());
    }

    List<String> ids = new ArrayList<>(itemIds);
    Set<String> active = ConcurrentHashMap.newKeySet();
    List<Future<?>> futures = new ArrayList<>();

    for (int from = 0; from < ids.size(); from += ITEM_LOOKUP_BATCH_SIZE) {
      List<String> batch = ids.subList(from, Math.min(from + ITEM_LOOKUP_BATCH_SIZE, ids.size()));
      futures.add(
          elasticsearchService
              .search(
                  docIndex,
                  new QueryDecoder().getItemsAmongIdsQuery(batch, activeOnly),
                  SOURCE_ONLY)
              .onSuccess(
                  result -> {
                    for (ElasticsearchResponse hit : result.getResults()) {
                      JsonObject source = hit.getSource();
                      String id = source != null ? source.getString("id") : null;
                      if (id != null) {
                        active.add(id);
                      }
                    }
                  }));
    }

    return Future.all(futures).map(v -> active);
  }

  /**
   * Attaches the shared item's name, type and organization from the catalogue. Each distinct item
   * is looked up once; an item that is missing or fails to load is logged and left without
   * details (the record still carries its itemId).
   */
  private Future<List<VisibilityEntity>> enrichWithItemDetails(List<VisibilityEntity> entities) {

    if (entities == null || entities.isEmpty()) {
      return Future.succeededFuture(entities);
    }

    Set<UUID> itemIds = new LinkedHashSet<>();
    for (VisibilityEntity e : entities) {
      if (e.getItemId() != null) itemIds.add(e.getItemId());
    }

    Map<UUID, JsonObject> items = new HashMap<>();
    List<Future<?>> futures = new ArrayList<>();

    for (UUID id : itemIds) {
      futures.add(
          elasticsearchService
              .getSingleDocument(
                  docIndex, new QueryDecoder().getItemIdQueryModel(id.toString()).getQueries())
              .onSuccess(
                  response -> {
                    JsonObject source = response.getSource();
                    if (response.getDocId() != null && source != null) {
                      items.put(id, toItemDetails(source));
                    }
                  })
              .<Void>mapEmpty()
              .recover(
                  err -> {
                    LOGGER.warn("Failed to fetch item {}: {}", id, err.getMessage());
                    return Future.succeededFuture();
                  }));
    }

    return Future.all(futures)
        .map(
            v -> {
              for (VisibilityEntity e : entities) {
                e.setItemDetails(e.getItemId() != null ? items.get(e.getItemId()) : null);
              }
              return entities;
            });
  }

  private static JsonObject toItemDetails(JsonObject source) {
    JsonArray types = source.getJsonArray("type", new JsonArray());
    return new JsonObject()
        .put("name", source.getString("name"))
        .put("itemStatus", source.getString("itemStatus"))
        .put("publishStatus", source.getString("publishStatus"))
        .put("dataUploadStatus", source.getValue("dataUploadStatus"))
        .put("type", types.isEmpty() ? null : types.getString(types.size() - 1))
        .put("organizationId", source.getString("organizationId"))
        .put("organization", source.getString("organization"))
        .put("hierarchyNodeId", source.getString("hierarchyNodeId"))
        .put("ownerId", source.getString("ownerUserId"));
  }

  /**
   * Attaches user / organization / sharedBy details (names, email) to each share record, the same
   * way access-request and policy listings are enriched. Each distinct id is looked up once; a
   * failed lookup is logged and the record falls back to carrying only the id.
   */
  private Future<List<VisibilityEntity>> enrichWithDetails(List<VisibilityEntity> entities) {

    if (entities == null || entities.isEmpty()) {
      return Future.succeededFuture(entities);
    }

    Set<UUID> userIds = new LinkedHashSet<>();
    Set<UUID> orgIds = new LinkedHashSet<>();
    for (VisibilityEntity e : entities) {
      if (e.getUserId() != null) userIds.add(e.getUserId());
      if (e.getSharedBy() != null) userIds.add(e.getSharedBy());
      if (e.getOrgId() != null) orgIds.add(e.getOrgId());
    }

    Map<UUID, JsonObject> users = new HashMap<>();
    Map<UUID, JsonObject> orgs = new HashMap<>();
    List<Future<?>> futures = new ArrayList<>();

    for (UUID id : userIds) {
      futures.add(
          keycloakUserService
              .getUserById(id)
              .onSuccess(
                  u ->
                      users.put(
                          id,
                          new JsonObject()
                              .put("firstName", u.givenName())
                              .put("lastName", u.familyName())
                              .put("email", u.email())
                              .put("organization", u.organisationName())))
              .<Void>mapEmpty()
              .recover(
                  err -> {
                    LOGGER.warn("Failed to fetch user {}: {}", id, err.getMessage());
                    return Future.succeededFuture();
                  }));
    }

    for (UUID id : orgIds) {
      futures.add(
          organizationService
              .getOrganizationById(id)
              .onSuccess(o -> orgs.put(id, new JsonObject().put("name", o.orgName())))
              .<Void>mapEmpty()
              .recover(
                  err -> {
                    LOGGER.warn("Failed to fetch organization {}: {}", id, err.getMessage());
                    return Future.succeededFuture();
                  }));
    }

    return Future.all(futures)
        .map(
            v -> {
              for (VisibilityEntity e : entities) {
                e.setUserDetails(e.getUserId() != null ? users.get(e.getUserId()) : null)
                    .setOrganizationDetails(e.getOrgId() != null ? orgs.get(e.getOrgId()) : null)
                    .setSharedByDetails(
                        e.getSharedBy() != null ? users.get(e.getSharedBy()) : null);
              }
              return entities;
            });
  }
}

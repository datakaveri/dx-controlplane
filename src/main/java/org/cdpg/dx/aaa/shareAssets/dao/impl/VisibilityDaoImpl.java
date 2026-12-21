package org.cdpg.dx.aaa.shareAssets.dao.impl;

import static org.cdpg.dx.aaa.shareAssets.util.Constants.*;

import io.vertx.core.Future;
import io.vertx.core.json.JsonObject;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cdpg.dx.aaa.shareAssets.dao.VisibilityDao;
import org.cdpg.dx.aaa.shareAssets.dao.model.VisibilityEntity;
import org.cdpg.dx.common.request.PaginatedRequest;
import org.cdpg.dx.database.postgres.base.dao.AbstractBaseDAO;
import org.cdpg.dx.database.postgres.models.Condition;
import org.cdpg.dx.database.postgres.models.InsertQuery;
import org.cdpg.dx.database.postgres.models.PaginatedResult;
import org.cdpg.dx.database.postgres.models.QueryResult;
import org.cdpg.dx.database.postgres.models.SelectQuery;
import org.cdpg.dx.database.postgres.models.UpdateQuery;
import org.cdpg.dx.database.postgres.service.PostgresService;
import org.cdpg.dx.database.postgres.util.ConditionBuilder;

public class VisibilityDaoImpl extends AbstractBaseDAO<VisibilityEntity> implements VisibilityDao {

  private static final Logger LOGGER = LogManager.getLogger(VisibilityDaoImpl.class);

  public VisibilityDaoImpl(PostgresService postgresService) {
    super(postgresService, SHARE_TABLE, DB_ID, VisibilityEntity::new);
  }

  @Override
  public Future<Void> shareWithUsers(
      UUID itemId, UUID sharedBy, List<UUID> userIds, ItemScope itemScope) {
    LOGGER.debug("Inside share with users...");
    return insertShares(itemId, USER, DB_USER_ID, userIds, sharedBy, itemScope);
  }

  @Override
  public Future<Void> shareWithOrganizations(
      UUID itemId, UUID sharedBy, List<UUID> orgIds, ItemScope itemScope) {
    return insertShares(itemId, ORGANIZATION, DB_ORG_ID, orgIds, sharedBy, itemScope);
  }

  /** One row per target; the item scope columns are written only when known. */
  private Future<Void> insertShares(
      UUID itemId,
      String shareType,
      String targetColumn,
      List<UUID> targetIds,
      UUID sharedBy,
      ItemScope itemScope) {

    ItemScope scope = itemScope != null ? itemScope : ItemScope.NONE;
    List<Future<QueryResult>> futures = new ArrayList<>();

    for (UUID targetId : targetIds) {

      List<String> columns =
          new ArrayList<>(
              List.of(DB_ITEM_ID, DB_SHARE_TYPE, targetColumn, DB_SHARED_BY, DB_STATUS));
      List<Object> values =
          new ArrayList<>(
              List.of(
                  itemId.toString(),
                  shareType,
                  targetId.toString(),
                  sharedBy.toString(),
                  ACTIVE));

      if (scope.organizationId() != null) {
        columns.add(DB_ITEM_ORGANIZATION_ID);
        values.add(scope.organizationId().toString());
      }
      if (scope.hierarchyNodeId() != null) {
        columns.add(DB_ITEM_HIERARCHY_NODE_ID);
        values.add(scope.hierarchyNodeId().toString());
      }

      InsertQuery query =
          new InsertQuery().setTable(SHARE_TABLE).setColumns(columns).setValues(values);

      futures.add(postgresService.insert(query));
    }

    return Future.all(new ArrayList<>(futures)).mapEmpty();
  }

  @Override
  public Future<PaginatedResult<VisibilityEntity>> listShares(PaginatedRequest request) {
    return getAllWithFilters(request);
  }

  @Override
  public Future<Set<String>> listSharedItemIds(PaginatedRequest request) {

    SelectQuery query =
        new SelectQuery()
            .setTable(SHARE_TABLE)
            .setColumns(List.of(DB_ITEM_ID))
            .setCondition(
                ConditionBuilder.fromFilters(
                    request.filters(), request.temporalRequests(), request.fuzzyFilters()));

    return postgresService
        .select(query, false)
        .map(
            result -> {
              Set<String> itemIds = new LinkedHashSet<>();
              for (Object row : result.getRows()) {
                String itemId = ((JsonObject) row).getString(DB_ITEM_ID);
                if (itemId != null) {
                  itemIds.add(itemId);
                }
              }
              return itemIds;
            });
  }

  @Override
  public Future<List<VisibilityEntity>> getAssetsSharedWithMe(UUID userId, String orgId) {

    Condition userCondition =
        new Condition(DB_USER_ID, Condition.Operator.EQUALS, List.of(userId.toString()));

    Condition statusCondition =
        new Condition(DB_STATUS, Condition.Operator.EQUALS, List.of(ACTIVE));

    Condition accessCondition;

    if (orgId != null && !orgId.isBlank()) {

      Condition orgCondition = new Condition(DB_ORG_ID, Condition.Operator.EQUALS, List.of(orgId));

      accessCondition =
          new Condition(List.of(userCondition, orgCondition), Condition.LogicalOperator.OR);

    } else {

      accessCondition = userCondition;
    }

    Condition finalCondition =
        new Condition(List.of(accessCondition, statusCondition), Condition.LogicalOperator.AND);

    SelectQuery query =
        new SelectQuery()
            .setTable(SHARE_TABLE)
            .setCondition(finalCondition)
            .setColumns(List.of("*"));

    return postgresService
        .select(query, false)
        .map(
            result ->
                result.getRows().stream()
                    .map(obj -> new VisibilityEntity((JsonObject) obj))
                    .toList());
  }

  @Override
  public Future<Void> revokeUserShare(UUID itemId, List<UUID> userIds) {

    Condition condition =
        new Condition(
            List.of(
                new Condition(DB_ITEM_ID, Condition.Operator.EQUALS, List.of(itemId.toString())),
                new Condition(
                    DB_USER_ID,
                    Condition.Operator.IN,
                    userIds.stream().map(UUID::toString).collect(Collectors.toList())),
                new Condition(DB_STATUS, Condition.Operator.EQUALS, List.of(ACTIVE))),
            Condition.LogicalOperator.AND);

    return postgresService.update(revokeQuery(condition)).mapEmpty();
  }

  @Override
  public Future<Void> revokeOrganizationShare(UUID itemId, List<UUID> orgIds) {

    Condition condition =
        new Condition(
            List.of(
                new Condition(DB_ITEM_ID, Condition.Operator.EQUALS, List.of(itemId.toString())),
                new Condition(
                    DB_ORG_ID,
                    Condition.Operator.IN,
                    orgIds.stream().map(UUID::toString).collect(Collectors.toList())),
                new Condition(DB_STATUS, Condition.Operator.EQUALS, List.of(ACTIVE))),
            Condition.LogicalOperator.AND);

    return postgresService.update(revokeQuery(condition)).mapEmpty();
  }

  /**
   * Marks the matching shares DELETED and stamps updated_at with the revoke time, so listings
   * sorted by updatedAt order revoked shares by when they were revoked. Zone-less server time,
   * matching the created_at / updated_at defaults.
   */
  private static UpdateQuery revokeQuery(Condition condition) {
    return new UpdateQuery()
        .setTable(SHARE_TABLE)
        .setColumns(List.of(DB_STATUS, DB_UPDATED_AT))
        .setValues(List.of(DELETED, LocalDateTime.now().toString()))
        .setCondition(condition);
  }

  @Override
  public Future<List<VisibilityEntity>> getVisibilityDetails(UUID itemId) {

    Condition condition =
        new Condition(
            List.of(
                new Condition(DB_ITEM_ID, Condition.Operator.EQUALS, List.of(itemId.toString())),
                new Condition(DB_STATUS, Condition.Operator.EQUALS, List.of(ACTIVE))),
            Condition.LogicalOperator.AND);

    SelectQuery query =
        new SelectQuery().setTable(SHARE_TABLE).setColumns(List.of("*")).setCondition(condition);

    LOGGER.debug("Fetching visibility details for itemId: {}", itemId);

    return postgresService
        .select(query, false)
        .map(
            result ->
                result.getRows().stream()
                    .map(obj -> new VisibilityEntity((JsonObject) obj))
                    .collect(Collectors.toList()));
  }

  @Override
  public Future<Boolean> hasActiveUserShare(UUID itemId, UUID userId) {

    Condition condition =
        new Condition(
            List.of(
                new Condition(DB_ITEM_ID, Condition.Operator.EQUALS, List.of(itemId.toString())),
                new Condition(DB_USER_ID, Condition.Operator.EQUALS, List.of(userId.toString())),
                new Condition(DB_STATUS, Condition.Operator.EQUALS, List.of(ACTIVE))),
            Condition.LogicalOperator.AND);

    SelectQuery query =
        new SelectQuery().setTable(SHARE_TABLE).setColumns(List.of(DB_ID)).setCondition(condition);

    return postgresService.select(query, false).map(result -> !result.getRows().isEmpty());
  }

  @Override
  public Future<Boolean> hasActiveOrganizationShare(UUID itemId, UUID orgId) {

    Condition condition =
        new Condition(
            List.of(
                new Condition(DB_ITEM_ID, Condition.Operator.EQUALS, List.of(itemId.toString())),
                new Condition(DB_ORG_ID, Condition.Operator.EQUALS, List.of(orgId.toString())),
                new Condition(DB_STATUS, Condition.Operator.EQUALS, List.of(ACTIVE))),
            Condition.LogicalOperator.AND);

    SelectQuery query =
        new SelectQuery().setTable(SHARE_TABLE).setColumns(List.of(DB_ID)).setCondition(condition);

    return postgresService.select(query, false).map(result -> !result.getRows().isEmpty());
  }
}

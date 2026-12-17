package org.cdpg.dx.aaa.delegation.dao.impl;

import static org.cdpg.dx.aaa.delegation.util.Constants.*;
import static org.cdpg.dx.common.util.DateTimeHelper.FORMATTER;

import io.vertx.core.Future;
import io.vertx.core.json.JsonArray;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cdpg.dx.aaa.common.ItemType;
import org.cdpg.dx.aaa.delegation.dao.ScopeConstraintDAO;
import org.cdpg.dx.aaa.delegation.models.DelegationScopeConstraint;
import org.cdpg.dx.common.exception.BaseDxException;
import org.cdpg.dx.common.exception.DxConflictException;
import org.cdpg.dx.database.postgres.base.dao.AbstractBaseDAO;
import org.cdpg.dx.database.postgres.service.PostgresService;

public class ScopeConstraintDAOImpl extends AbstractBaseDAO<DelegationScopeConstraint> implements ScopeConstraintDAO {

  private static final Logger LOGGER = LogManager.getLogger(ScopeConstraintDAOImpl.class);

  public ScopeConstraintDAOImpl(PostgresService postgresService) {
    super(postgresService, DELEGATION_SCOPE_CONSTRAINT_TABLE, SCOPE_CONSTRAINT_ID, DelegationScopeConstraint::fromJson);
  }

  @Override
  public Future<DelegationScopeConstraint> createOrRenewExpired(
      DelegationScopeConstraint constraint) {

    // Expired rows are kept, so they still hold the unique key. The WHERE clause limits the update
    // to those; a live row is left untouched and no row is returned.
    String sql =
        """
        INSERT INTO delegation_scope_constraints AS dsc
          (delegation_id, role, scope, entity_id, entity_type, expiry_at)
        VALUES ($1, $2, $3, $4, $5, $6)
        ON CONFLICT (delegation_id, role, scope, entity_id)
        DO UPDATE SET
          entity_type = EXCLUDED.entity_type,
          expiry_at = EXCLUDED.expiry_at,
          created_at = EXCLUDED.created_at
        WHERE dsc.expiry_at <= $7
        RETURNING *
        """;

    JsonArray params =
        new JsonArray()
            .add(constraint.delegationId().toString())
            .add(constraint.role().getRole())
            .add(constraint.scope())
            .add(constraint.entityId())
            .add(constraint.entityType())
            .add(constraint.expiryAt().format(FORMATTER))
            .add(LocalDateTime.now().format(FORMATTER));

    return postgresService
        .executeQuery(sql, params)
        .compose(
            result -> {
              if (result.getRows().isEmpty()) {
                return Future.failedFuture(
                    new DxConflictException(
                        "Scope "
                            + constraint.scope()
                            + " is already active for role "
                            + constraint.role().getRole()
                            + " on entity "
                            + constraint.entityId()));
              }
              return Future.succeededFuture(
                  DelegationScopeConstraint.fromJson(result.getRows().getJsonObject(0)));
            })
        .recover(
            err -> {
              LOGGER.error(
                  "Failed to add scope {} to delegation {}: {}",
                  constraint.scope(),
                  constraint.delegationId(),
                  err.getMessage());
              return Future.failedFuture(BaseDxException.from(err));
            });
  }

  @Override
  public Future<Integer> deleteByConstraint(
      UUID delegationId, String role, String scope, String entityId, String entityType) {

    // every accepted prefix of an item type is the same entity type
    List<Object> entityTypes = ItemType.withAliases(List.of(entityType));
    String entityTypePlaceholders =
        IntStream.range(0, entityTypes.size())
            .mapToObj(i -> "$" + (i + 5))
            .collect(Collectors.joining(", "));

    String sql =
        """
        DELETE FROM delegation_scope_constraints
        WHERE delegation_id = $1
          AND role = $2
          AND scope = $3
          AND entity_id = $4
          AND entity_type IN (%s)
        """
            .formatted(entityTypePlaceholders);

    JsonArray params =
        new JsonArray()
            .add(delegationId.toString())
            .add(role)
            .add(scope)
            .add(entityId);
    entityTypes.forEach(params::add);

    return postgresService
        .executeQuery(sql, params)
        .map(result -> result.getRows().size())
        .recover(
            err -> {
              LOGGER.error(
                  "Failed to delete delegation constraint for delegationId={}, role={}, "
                      + "scope={}, entityId={}, entityType={}",
                  delegationId,
                  role,
                  scope,
                  entityId,
                  entityType,
                  err);
              return Future.failedFuture(BaseDxException.from(err));
            });
  }
}

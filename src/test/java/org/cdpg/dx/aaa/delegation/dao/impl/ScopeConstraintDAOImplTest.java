package org.cdpg.dx.aaa.delegation.dao.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.util.UUID;
import org.cdpg.dx.aaa.delegation.models.DelegationScopeConstraint;
import org.cdpg.dx.common.exception.DxConflictException;
import org.cdpg.dx.database.postgres.models.QueryResult;
import org.cdpg.dx.database.postgres.service.PostgresService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ScopeConstraintDAOImplTest {

  private final PostgresService postgresService = mock(PostgresService.class);
  private final JsonObject row =
      new JsonObject()
          .put("delegation_id", UUID.randomUUID().toString())
          .put("role", "consumer")
          .put("scope", "data-access")
          .put("entity_id", "*")
          .put("entity_type", "*")
          .put("expiry_at", "2099-12-17T18:29:59");

  private Future<DelegationScopeConstraint> append(JsonArray returnedRows) {
    QueryResult result = new QueryResult();
    result.setRows(returnedRows);
    when(postgresService.executeQuery(anyString(), any(JsonArray.class)))
        .thenReturn(Future.succeededFuture(result));
    return new ScopeConstraintDAOImpl(postgresService)
        .createOrRenewExpired(DelegationScopeConstraint.fromJson(row));
  }

  @Test
  @DisplayName("inserts, or renews the existing row only if it has expired")
  void insertsOrRenewsExpired() {
    Future<DelegationScopeConstraint> future = append(new JsonArray().add(row));

    assertThat(future.succeeded()).isTrue();
    assertThat(future.result().scope()).isEqualTo("data-access");

    ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
    ArgumentCaptor<JsonArray> params = ArgumentCaptor.forClass(JsonArray.class);
    verify(postgresService).executeQuery(sql.capture(), params.capture());
    assertThat(sql.getValue())
        .contains("ON CONFLICT (delegation_id, role, scope, entity_id)")
        .contains("WHERE dsc.expiry_at <= $7");
    assertThat(params.getValue().getString(5)).isEqualTo("2099-12-17T18:29:59");
    assertThat(params.getValue()).hasSize(7);
  }

  @Test
  @DisplayName("fails with a conflict when the existing scope is still live")
  void conflictsWhenLive() {
    Future<DelegationScopeConstraint> future = append(new JsonArray());

    assertThat(future.failed()).isTrue();
    assertThat(future.cause()).isInstanceOf(DxConflictException.class);
  }
}

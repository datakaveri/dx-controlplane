package org.cdpg.dx.aaa.delegation.models;

import static org.assertj.core.api.Assertions.assertThat;

import io.vertx.core.json.JsonObject;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DelegationScopeConstraintTest {

  private static JsonObject dbRow() {
    return new JsonObject()
        .put("id", UUID.randomUUID().toString())
        .put("delegation_id", UUID.randomUUID().toString())
        .put("role", "org_admin")
        .put("scope", "org-asset-management")
        .put("entity_id", "*")
        .put("entity_type", "*")
        .put("expiry_at", "2026-12-31T23:59:59");
  }

  @Test
  @DisplayName("created_at from the DB row is exposed as createdAt per scope")
  void exposesCreatedAt() {
    JsonObject json =
        DelegationScopeConstraint.fromJson(dbRow().put("created_at", "2026-12-01T10:15:30"))
            .toJson();

    assertThat(json.getString("createdAt")).isEqualTo("2026-12-01T10:15:30");
    assertThat(json.getString("expiryAt")).isEqualTo("2026-12-31T23:59:59");
  }

  @Test
  @DisplayName("new constraints leave created_at out of the insert so the DB default applies")
  void omitsCreatedAtOnInsert() {
    DelegationScopeConstraint constraint = DelegationScopeConstraint.fromJson(dbRow());

    assertThat(constraint.createdAt()).isNull();
    assertThat(constraint.toNonEmptyFieldsMap()).doesNotContainKey("created_at");
    assertThat(constraint.toJson().containsKey("createdAt")).isFalse();
  }
}

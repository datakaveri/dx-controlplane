package org.cdpg.dx.aaa.asset.models;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.vertx.core.json.JsonObject;
import java.util.Map;
import java.util.UUID;
import org.cdpg.dx.common.exception.DxValidationException;
import org.junit.jupiter.api.Test;

class AssetRequestTest {

  private static final String USER = UUID.randomUUID().toString();

  @Test
  void apiOnboardingRequestWithoutAssetIdIsAccepted() {
    String orgId = UUID.randomUUID().toString();
    String requesterId = UUID.randomUUID().toString();
    JsonObject body =
        new JsonObject()
            .put("user_id", USER)
            .put("type", "API")
            .put("org_id", orgId)
            .put("requester_id", requesterId)
            .put("additional_info", new JsonObject().put("endpoint", "https://example.org/api"));

    AssetRequest request = AssetRequest.fromJson(body);

    assertNull(request.assetId());
    assertEquals(orgId, request.orgId().toString());
    assertEquals(requesterId, request.requesterId().toString());
    assertEquals("pending", request.status());

    Map<String, Object> row = request.toNonEmptyFieldsMap();
    assertFalse(row.containsKey("asset_id"));
    assertEquals(orgId, row.get("org_id"));
    assertEquals(requesterId, row.get("requester_id"));
  }

  @Test
  void orgAndRequesterAreOptional() {
    String assetId = UUID.randomUUID().toString();
    AssetRequest request =
        AssetRequest.fromJson(
            new JsonObject().put("user_id", USER).put("type", "SFTP").put("asset_id", assetId));

    assertEquals(assetId, request.assetId().toString());
    assertNull(request.orgId());
    assertNull(request.requesterId());
    assertFalse(request.toJson().containsKey("org_id"));
  }

  @Test
  void invalidOrgIdIsRejected() {
    JsonObject body =
        new JsonObject().put("user_id", USER).put("type", "API").put("org_id", "not-a-uuid");
    assertThrows(DxValidationException.class, () -> AssetRequest.fromJson(body));
  }
}

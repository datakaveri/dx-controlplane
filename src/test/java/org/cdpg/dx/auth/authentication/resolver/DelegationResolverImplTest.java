package org.cdpg.dx.auth.authentication.resolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import java.time.LocalDateTime;
import java.util.UUID;
import org.cdpg.dx.aaa.delegation.service.DelegationService;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.cdpg.dx.common.util.DateTimeHelper;
import org.junit.jupiter.api.Test;

class DelegationResolverImplTest {

  private static final String DELEGATOR = UUID.randomUUID().toString();
  private static final String DELEGATEE = UUID.randomUUID().toString();

  private Future<?> resolveWithExpiry(LocalDateTime expiry) {
    JsonObject delegation =
        new JsonObject()
            .put("status", "active")
            .put("expiry_at", DateTimeHelper.format(expiry))
            .put(
                "delegator",
                new JsonObject()
                    .put("sub", DELEGATOR)
                    .put("account_enabled", true)
                    .put("roles", new JsonArray().add("provider")));
    DelegationService service = mock(DelegationService.class);
    when(service.findActiveDelegation(DELEGATOR, DELEGATEE))
        .thenReturn(Future.succeededFuture(delegation));
    return new DelegationResolverImpl(service).resolve(DELEGATOR, DELEGATEE);
  }

  /**
   * MAH-1337: expiry_at is stored in server (UTC) time. A grant expiring in a few hours must stay
   * valid even when its wall-clock value, read as IST, would already be in the past.
   */
  @Test
  void delegationExpiringLaterTodayIsStillValid() {
    Future<?> result = resolveWithExpiry(LocalDateTime.now().plusHours(1));
    assertTrue(result.succeeded(), () -> "expected success, got " + result.cause());
  }

  @Test
  void delegationPastExpiryIsRejected() {
    Future<?> result = resolveWithExpiry(LocalDateTime.now().minusMinutes(1));
    assertTrue(result.failed());
    assertInstanceOf(DxForbiddenException.class, result.cause());
    assertEquals("Delegation has expired", result.cause().getMessage());
  }
}

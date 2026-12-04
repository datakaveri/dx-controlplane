package org.cdpg.dx.auth.authentication.resolver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import java.time.LocalDateTime;
import java.util.UUID;
import org.apache.commons.codec.digest.DigestUtils;
import org.cdpg.dx.aaa.appCredentials.model.AppCredentials;
import org.cdpg.dx.aaa.appCredentials.service.AppCredentialsService;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.cdpg.dx.common.util.DateTimeHelper;
import org.cdpg.dx.keycloak.service.KeycloakUserService;
import org.junit.jupiter.api.Test;

class AppCredentialsResolverImplTest {

  private static final String SECRET = "s3cret";
  /** Returned by the step after validation, so reaching it proves validation passed. */
  private static final String PAST_VALIDATION = "past-validation";

  private Future<?> resolveWithExpiry(LocalDateTime expiry) {
    UUID appId = UUID.randomUUID();
    AppCredentials app =
        new AppCredentials(
            appId,
            UUID.randomUUID(),
            DigestUtils.sha512Hex(SECRET),
            DateTimeHelper.format(expiry),
            "active",
            "consumer",
            null,
            null,
            null);
    AppCredentialsService service = mock(AppCredentialsService.class);
    when(service.getAppById(appId)).thenReturn(Future.succeededFuture(app));
    when(service.getAppConstraintsById(appId))
        .thenReturn(Future.failedFuture(new DxForbiddenException(PAST_VALIDATION)));
    return new AppCredentialsResolverImpl(service, mock(KeycloakUserService.class))
        .resolve(appId.toString(), SECRET);
  }

  /** expiry_at is stored in server (UTC) time and must not be reinterpreted as IST. */
  @Test
  void appExpiringLaterTodayPassesValidation() {
    Future<?> result = resolveWithExpiry(LocalDateTime.now().plusHours(1));
    assertEquals(PAST_VALIDATION, result.cause().getMessage());
  }

  @Test
  void expiredAppIsRejected() {
    Future<?> result = resolveWithExpiry(LocalDateTime.now().minusMinutes(1));
    assertTrue(result.failed());
    assertEquals("Invalid app credentials", result.cause().getMessage());
  }
}

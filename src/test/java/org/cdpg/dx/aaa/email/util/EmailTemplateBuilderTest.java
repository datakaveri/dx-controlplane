package org.cdpg.dx.aaa.email.util;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.vertx.core.Future;
import io.vertx.ext.mail.MailMessage;
import java.util.Collections;
import java.util.Map;
import org.cdpg.dx.email.service.EmailService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EmailTemplateBuilderTest {

  @Test
  @DisplayName("substituteVariables replaces a single variable")
  void replacesSingleVariable() {
    String template = "Hello, ${NAME}!";
    Map<String, String> vars = Map.of("NAME", "Alice");

    String result = EmailTemplateBuilder.substituteVariables(template, vars);

    assertThat(result).isEqualTo("Hello, Alice!");
  }

  @Test
  @DisplayName("substituteVariables replaces multiple different variables")
  void replacesMultipleVariables() {
    String template = "Dear ${FIRST_NAME} ${LAST_NAME}, your order #${ORDER_ID} is confirmed.";
    Map<String, String> vars =
        Map.of(
            "FIRST_NAME", "Bob",
            "LAST_NAME", "Smith",
            "ORDER_ID", "12345");

    String result = EmailTemplateBuilder.substituteVariables(template, vars);

    assertThat(result)
        .isEqualTo("Dear Bob Smith, your order #12345 is confirmed.");
  }

  @Test
  @DisplayName("substituteVariables returns template unchanged when no placeholders present")
  void handlesNoVariablesInTemplate() {
    String template = "This template has no variables.";
    Map<String, String> vars = Map.of("KEY", "value");

    String result = EmailTemplateBuilder.substituteVariables(template, vars);

    assertThat(result).isEqualTo("This template has no variables.");
  }

  @Test
  @DisplayName("substituteVariables returns template unchanged with empty map")
  void handlesEmptyMap() {
    String template = "Hello, ${NAME}! Welcome to ${PLATFORM}.";
    Map<String, String> vars = Collections.emptyMap();

    String result = EmailTemplateBuilder.substituteVariables(template, vars);

    assertThat(result).isEqualTo("Hello, ${NAME}! Welcome to ${PLATFORM}.");
  }

  @Test
  @DisplayName("substituteVariables replaces multiple occurrences of the same variable")
  void replacesMultipleOccurrencesOfSameVariable() {
    String template = "${GREETING}, ${GREETING}!";
    Map<String, String> vars = Map.of("GREETING", "Hi");

    String result = EmailTemplateBuilder.substituteVariables(template, vars);

    assertThat(result).isEqualTo("Hi, Hi!");
  }

  // ── send() retry behaviour ──

  private static final String TRANSIENT_ERROR =
      "got error response: 451 4.4.2 Timeout waiting for data from client.";
  private static final String PERMANENT_ERROR =
      "got error response: 550 5.1.1 Recipient address rejected";

  private static Future<Void> sendWith(EmailService emailService) {
    return new EmailTemplateBuilder(emailService, "sender@example.org")
        .template("templates/AssetRequestEmailTemplate.html")
        .to("recipient@example.org")
        .subject("Test subject")
        .send();
  }

  private static Future<Void> failure(String message) {
    return Future.failedFuture(new RuntimeException(message));
  }

  @Test
  @DisplayName("send succeeds on the first attempt without retrying")
  void sendSucceedsOnFirstAttempt() {
    EmailService emailService = mock(EmailService.class);
    when(emailService.sendEmail(any(MailMessage.class))).thenReturn(Future.succeededFuture());

    Future<Void> result = sendWith(emailService);

    assertThat(result.succeeded()).isTrue();
    verify(emailService, times(1)).sendEmail(any(MailMessage.class));
  }

  @Test
  @DisplayName("send retries a transient 451 failure and then succeeds")
  void sendRetriesTransientFailureThenSucceeds() {
    EmailService emailService = mock(EmailService.class);
    when(emailService.sendEmail(any(MailMessage.class)))
        .thenReturn(failure(TRANSIENT_ERROR), Future.succeededFuture());

    Future<Void> result = sendWith(emailService);

    assertThat(result.succeeded()).isTrue();
    verify(emailService, times(2)).sendEmail(any(MailMessage.class));
  }

  @Test
  @DisplayName("send gives up after 3 attempts when every attempt fails with 451")
  void sendStopsAfterMaxAttempts() {
    EmailService emailService = mock(EmailService.class);
    when(emailService.sendEmail(any(MailMessage.class)))
        .thenReturn(failure(TRANSIENT_ERROR));

    Future<Void> result = sendWith(emailService);

    assertThat(result.failed()).isTrue();
    assertThat(result.cause()).hasMessage(TRANSIENT_ERROR);
    verify(emailService, times(3)).sendEmail(any(MailMessage.class));
  }

  @Test
  @DisplayName("send does not retry a permanent 5xx failure")
  void sendDoesNotRetryPermanentFailure() {
    EmailService emailService = mock(EmailService.class);
    when(emailService.sendEmail(any(MailMessage.class)))
        .thenReturn(failure(PERMANENT_ERROR));

    Future<Void> result = sendWith(emailService);

    assertThat(result.failed()).isTrue();
    assertThat(result.cause()).hasMessage(PERMANENT_ERROR);
    verify(emailService, times(1)).sendEmail(any(MailMessage.class));
  }

  @Test
  @DisplayName("send retries an error with a null message without throwing")
  void sendRetriesErrorWithNullMessage() {
    EmailService emailService = mock(EmailService.class);
    when(emailService.sendEmail(any(MailMessage.class)))
        .thenReturn(failure(null), Future.succeededFuture());

    Future<Void> result = sendWith(emailService);

    assertThat(result.succeeded()).isTrue();
    verify(emailService, times(2)).sendEmail(any(MailMessage.class));
  }
}

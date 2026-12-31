package org.cdpg.dx.aaa.organization.handler;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.models.OrganizationJoinRequest;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.models.Status;
import org.cdpg.dx.common.exception.DxConflictException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class JoinRequestConflictTest {

  private static final UUID ORG = UUID.randomUUID();
  private static final UUID USER = UUID.randomUUID();
  private static final String EMAIL = "user@example.org";

  private static OrganizationJoinRequest request(
      UUID orgId, UUID userId, String email, Status status) {
    return new OrganizationJoinRequest(
        UUID.randomUUID(), orgId, userId, "name", status.getStatus(), "job", "emp", email,
        null, null, null, Role.USER, null);
  }

  @Test
  void noEarlierRequestsMeansNoConflict() {
    assertThat(OrganizationJoinRequestHandler.findConflict(List.of(), ORG, USER, EMAIL)).isEmpty();
  }

  @ParameterizedTest
  @EnumSource(value = Status.class, names = {"REJECTED", "WITHDRAWN"})
  void rejectedOrWithdrawnRequestDoesNotBlockRequestingAgain(Status status) {
    var existing = List.of(request(ORG, USER, EMAIL, status));

    assertThat(OrganizationJoinRequestHandler.findConflict(existing, ORG, USER, EMAIL)).isEmpty();
  }

  @ParameterizedTest
  @EnumSource(value = Status.class, names = {"PENDING", "GRANTED"})
  void activeRequestForSameOrgBlocks(Status status) {
    var existing = List.of(request(ORG, USER, "other@example.org", status));

    assertThat(OrganizationJoinRequestHandler.findConflict(existing, ORG, USER, EMAIL))
        .get()
        .isInstanceOf(DxConflictException.class)
        .extracting(Throwable::getMessage)
        .asString()
        .contains("pending/granted join request");
  }

  @Test
  void activeRequestForAnotherOrgDoesNotBlock() {
    var existing = List.of(request(UUID.randomUUID(), USER, "other@example.org", Status.PENDING));

    assertThat(OrganizationJoinRequestHandler.findConflict(existing, ORG, USER, EMAIL)).isEmpty();
  }

  @Test
  void emailOfAnotherUsersActiveRequestBlocks() {
    var existing = List.of(request(UUID.randomUUID(), UUID.randomUUID(), EMAIL, Status.GRANTED));

    assertThat(OrganizationJoinRequestHandler.findConflict(existing, ORG, USER, EMAIL))
        .get()
        .extracting(Throwable::getMessage)
        .isEqualTo("This email has been used already!");
  }

  @Test
  void emailOfAnotherUsersRejectedRequestDoesNotBlock() {
    var existing = List.of(request(UUID.randomUUID(), UUID.randomUUID(), EMAIL, Status.REJECTED));

    assertThat(OrganizationJoinRequestHandler.findConflict(existing, ORG, USER, EMAIL)).isEmpty();
  }

  @Test
  void rejectedThenPendingForSameOrgStillBlocks() {
    var existing =
        List.of(
            request(ORG, USER, EMAIL, Status.REJECTED), request(ORG, USER, EMAIL, Status.PENDING));

    assertThat(OrganizationJoinRequestHandler.findConflict(existing, ORG, USER, EMAIL)).isPresent();
  }
}

package org.cdpg.dx.aaa.organization.models;

import java.util.List;
import java.util.UUID;

/**
 * Outcome of deleting a department with its sub-departments.
 *
 * @param found whether the department exists in the organisation
 * @param memberCount distinct users who belong to it or any sub-department; when non-zero nothing
 *     was deleted
 * @param deletedDepartmentIds the department and its sub-departments, as deleted; empty when
 *     nothing was deleted
 * @param rejectedJoinRequests pending organisation join requests for any of them, rejected
 * @param rejectedProviderRequests pending provider-role requests for any of them, rejected
 * @param deletedMembershipRequests pending department membership requests for any of them,
 *     deleted with the department
 */
public record DepartmentDeletion(
    boolean found,
    int memberCount,
    List<UUID> deletedDepartmentIds,
    List<AffectedRequest> rejectedJoinRequests,
    List<AffectedRequest> rejectedProviderRequests,
    List<AffectedRequest> deletedMembershipRequests) {

  /** A pending request the deletion closed; role is set for membership requests only. */
  public record AffectedRequest(UUID id, UUID userId, UUID nodeId, String role) {}

  public boolean deleted() {
    return !deletedDepartmentIds.isEmpty();
  }
}

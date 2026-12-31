package org.cdpg.dx.aaa.organization.models;

import static org.cdpg.dx.common.util.DateTimeHelper.FORMATTER;
import static org.cdpg.dx.common.util.DateTimeHelper.parseDateTime;
import static org.cdpg.dx.common.util.ValidationUtils.requireNonNull;

import com.fasterxml.jackson.annotation.JsonIgnore;
import io.vertx.core.json.JsonObject;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.cdpg.dx.aaa.organization.config.Constants;
import org.cdpg.dx.common.exception.DxValidationException;
import org.cdpg.dx.database.postgres.base.entity.BaseEntity;

/**
 * An existing member's request to join a department -- as a plain member, or as its dept_admin.
 * A member request is approved by the org_admin or a dept_admin of that department or any above
 * it; a dept_admin request only by the org_admin or a dept_admin strictly above it. The requester
 * may approve their own request when they already administer a department above the one asked for.
 */
public record DepartmentMembershipRequest(
    UUID id,
    UUID organizationId,
    UUID userId,
    UUID requestedNodeId,
    Role requestedRole,
    JsonObject additionalInfo,
    String status,
    LocalDateTime createdAt,
    LocalDateTime updatedAt)
    implements BaseEntity<DepartmentMembershipRequest> {

  public DepartmentMembershipRequest {
    requestedRole = requestedRole == null ? Role.USER : requestedRole;
    if (requestedRole == Role.ADMIN) {
      throw new DxValidationException("departmentRole must be either member or dept_admin");
    }
    additionalInfo = OrganizationJoinRequest.normalizeAdditionalInfo(additionalInfo);
  }

  public boolean requestsDeptAdmin() {
    return requestedRole == Role.DEPT_ADMIN;
  }

  /** Approval-engine type: dept_admin requests need a strict ancestor, member requests do not. */
  public OrganizationApprovalType approvalType() {
    return requestsDeptAdmin()
        ? OrganizationApprovalType.DEPT_ADMIN_SELF_REQUEST
        : OrganizationApprovalType.DEPARTMENT_MEMBER_REQUEST;
  }

  public static DepartmentMembershipRequest fromJson(JsonObject json) {
    try {
      String role = json.getString(Constants.REQUESTED_ROLE);
      return new DepartmentMembershipRequest(
          json.getString("id") != null ? UUID.fromString(json.getString("id")) : null,
          UUID.fromString(
              requireNonNull(json.getString(Constants.ORGANIZATION_ID), Constants.ORGANIZATION_ID)),
          UUID.fromString(requireNonNull(json.getString(Constants.USER_ID), Constants.USER_ID)),
          UUID.fromString(
              requireNonNull(
                  json.getString(Constants.REQUESTED_NODE_ID), Constants.REQUESTED_NODE_ID)),
          role == null || role.isBlank() ? Role.USER : Role.fromString(role),
          OrganizationJoinRequest.parseAdditionalInfo(json.getValue(Constants.ADDITIONAL_INFO)),
          json.getString(Constants.STATUS) != null
              ? json.getString(Constants.STATUS)
              : Status.PENDING.getStatus(),
          parseDateTime(json.getString(Constants.CREATED_AT)),
          parseDateTime(json.getString(Constants.UPDATED_AT)));
    } catch (DxValidationException e) {
      throw e;
    } catch (IllegalArgumentException e) {
      throw new DxValidationException("Missing or invalid required field: " + e.getMessage());
    }
  }

  @Override
  public JsonObject toJson() {
    JsonObject json = new JsonObject();

    if (id != null) json.put("id", id.toString());
    json.put(Constants.ORGANIZATION_ID, organizationId.toString());
    json.put(Constants.USER_ID, userId.toString());
    json.put(Constants.REQUESTED_NODE_ID, requestedNodeId.toString());
    json.put(Constants.REQUESTED_ROLE, requestedRole.getRoleName());
    if (additionalInfo != null) json.put(Constants.ADDITIONAL_INFO, additionalInfo.copy());
    json.put(Constants.STATUS, status);
    if (createdAt != null) json.put(Constants.CREATED_AT, createdAt.format(FORMATTER));
    if (updatedAt != null) json.put(Constants.UPDATED_AT, updatedAt.format(FORMATTER));

    return json;
  }

  @Override
  public Map<String, Object> toNonEmptyFieldsMap() {
    Map<String, Object> map = new HashMap<>();

    if (id != null) map.put("id", id.toString());
    map.put(Constants.ORGANIZATION_ID, organizationId.toString());
    map.put(Constants.USER_ID, userId.toString());
    map.put(Constants.REQUESTED_NODE_ID, requestedNodeId.toString());
    map.put(Constants.REQUESTED_ROLE, requestedRole.getRoleName());
    if (additionalInfo != null) map.put(Constants.ADDITIONAL_INFO, additionalInfo.copy());
    if (status != null && !status.isEmpty()) map.put(Constants.STATUS, status);
    if (createdAt != null) map.put(Constants.CREATED_AT, createdAt.format(FORMATTER));
    if (updatedAt != null) map.put(Constants.UPDATED_AT, updatedAt.format(FORMATTER));

    return map;
  }

  @Override
  @JsonIgnore
  public String getTableName() {
    return Constants.DEPARTMENT_MEMBERSHIP_REQUEST_TABLE;
  }
}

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
 * A member's membership of one department: {@link Role#USER} (member) or {@link Role#DEPT_ADMIN}
 * (administers that department and everything below it). A member can hold any number of these,
 * or none -- an org-level member who belongs to no department.
 */
public record OrganizationUserDepartment(
    UUID id,
    UUID organizationId,
    UUID userId,
    UUID nodeId,
    Role role,
    LocalDateTime createdAt,
    LocalDateTime updatedAt)
    implements BaseEntity<OrganizationUserDepartment> {

  public OrganizationUserDepartment {
    if (role == null) {
      role = Role.USER;
    }
    if (role == Role.ADMIN) {
      throw new DxValidationException("A department role must be either member or dept_admin");
    }
  }

  public boolean isDeptAdmin() {
    return role == Role.DEPT_ADMIN;
  }

  public static OrganizationUserDepartment fromJson(JsonObject json) {
    try {
      return new OrganizationUserDepartment(
          json.getString(Constants.ORG_USER_DEPARTMENT_ID) != null ? UUID.fromString(json.getString(Constants.ORG_USER_DEPARTMENT_ID)) : null,
          UUID.fromString(
              requireNonNull(json.getString(Constants.ORGANIZATION_ID), Constants.ORGANIZATION_ID)),
          UUID.fromString(requireNonNull(json.getString(Constants.USER_ID), Constants.USER_ID)),
          UUID.fromString(requireNonNull(json.getString(Constants.NODE_ID), Constants.NODE_ID)),
          json.getString(Constants.ROLE) != null
              ? Role.fromString(json.getString(Constants.ROLE))
              : Role.USER,
          parseDateTime(json.getString(Constants.CREATED_AT)),
          parseDateTime(json.getString(Constants.UPDATED_AT)));
    } catch (IllegalArgumentException e) {
      throw new DxValidationException("Missing or invalid required field: " + e.getMessage());
    }
  }

  @Override
  public JsonObject toJson() {
    JsonObject json = new JsonObject();
    if (id != null) json.put(Constants.ORG_USER_DEPARTMENT_ID, id.toString());
    json.put(Constants.ORGANIZATION_ID, organizationId.toString());
    json.put(Constants.USER_ID, userId.toString());
    json.put(Constants.NODE_ID, nodeId.toString());
    json.put(Constants.ROLE, role.getRoleName());
    if (createdAt != null) json.put(Constants.CREATED_AT, createdAt.format(FORMATTER));
    if (updatedAt != null) json.put(Constants.UPDATED_AT, updatedAt.format(FORMATTER));
    return json;
  }

  @Override
  public Map<String, Object> toNonEmptyFieldsMap() {
    Map<String, Object> map = new HashMap<>();
    if (id != null) map.put(Constants.ORG_USER_DEPARTMENT_ID, id.toString());
    map.put(Constants.ORGANIZATION_ID, organizationId.toString());
    map.put(Constants.USER_ID, userId.toString());
    map.put(Constants.NODE_ID, nodeId.toString());
    map.put(Constants.ROLE, role.getRoleName());
    if (createdAt != null) map.put(Constants.CREATED_AT, createdAt.format(FORMATTER));
    if (updatedAt != null) map.put(Constants.UPDATED_AT, updatedAt.format(FORMATTER));
    return map;
  }

  @Override
  @JsonIgnore
  public String getTableName() {
    return Constants.ORG_USER_DEPARTMENT_TABLE;
  }
}

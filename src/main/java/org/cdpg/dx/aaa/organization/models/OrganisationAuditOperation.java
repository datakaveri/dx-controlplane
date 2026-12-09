package org.cdpg.dx.aaa.organization.models;

public enum OrganisationAuditOperation
{
  UPDATE_ORG_CREATE_REQUEST("Update organisation creation request status"),
  UPDATE_ORG_JOIN_REQUEST("Update organisation join request status"),
  UPDATE_PROVIDER_REQUEST("Update provider role requests"),
  REQUEST_ORG_JOIN("Request for joining an organisation"),
  REQUEST_ORG_CREATE("Request for creation of organisation"),
  REQUEST_PROVIDER_ROLE("Request for upgrading to provider role"),
  CREATE_PROVIDER_ROLE("Upgrade to provider role by admin"),
  WITHDRAW_PENDING_ORG_JOIN_REQUEST("Withdraw pending org join request"),
  WITHDRAW_PENDING_ORG_CREATE_REQUEST("Withdraw pending org create request"),
  GET("Get requests"),
  GET_PROVIDER_REQS("Get provider requests"),
  GET_ORG("List organisations"),
  GET_USER_INFO("Get user info"),
  GET_USERS("Get Users"),
  UPDATE_USER_INFO("Update user info"),
  DELETE_USER("Delete user"),
  DELETE_PENDING_ORG_CREATE_REQUEST("Delete pending org creation request"),
  DELETE_PENDING_ORG_JOIN_REQUEST("Delete pending org join request"),
  DELETE_PENDING_PROVIDER_REQUEST("Delete pending org join request"),
  DELETE_ORG("Delete Organisation"),
  UPDATE_ORG("Update org details"),
  REQUEST_PLATFORM_PROVIDER_ROLE("Request for platform provider role"),
  GET_PLATFORM_PROVIDER_REQS("Get platform provider role requests"),
  UPDATE_PLATFORM_PROVIDER_REQUEST("Update platform provider role request"),
  GET_HIERARCHY_NODES("Get organisation hierarchy nodes"),
  REQUEST_HIERARCHY_DEFINITION("Request definition of organisation department hierarchy"),
  UPDATE_HIERARCHY_DEFINITION_REQUEST("Update organisation hierarchy definition request status"),
  ASSIGN_DEPT_ADMIN("Assign department admin"),
  REQUEST_DEPT_MEMBERSHIP("Request to join a department as member or department admin"),
  GET_DEPT_MEMBERSHIP_REQUESTS("Get department membership requests"),
  UPDATE_DEPT_MEMBERSHIP_REQUEST("Approve or reject a department membership request"),
  REMOVE_FROM_DEPARTMENT("Remove a member from a department");

  private final String value;

  OrganisationAuditOperation(String value) {
    this.value = value;
  }

  public String value() {
    return value;
  }
}

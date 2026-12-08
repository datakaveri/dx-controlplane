package org.cdpg.dx.aaa.organization.models;

public enum OrganizationApprovalType {
  ORGANIZATION_USER_JOIN,
  PROVIDER_ROLE,
  // An existing member asking to become the dept_admin of a department.
  DEPT_ADMIN_SELF_REQUEST,
  // Joining an organisation as the admin of the selected department. Like a
  // self-request, only someone strictly above that department may approve.
  DEPT_ADMIN_JOIN,
  // An existing member asking to join another department as a plain member:
  // approved like a join, by the org_admin or an ancestor-or-self dept_admin.
  DEPARTMENT_MEMBER_REQUEST
}

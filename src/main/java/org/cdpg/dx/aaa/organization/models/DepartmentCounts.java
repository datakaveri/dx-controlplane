package org.cdpg.dx.aaa.organization.models;

/**
 * How many people belong directly to one department. {@code userCount} is everyone in it, its
 * dept_admins included; {@code adminCount} is its dept_admins. Members of sub-departments are
 * counted on the sub-department, not here.
 */
public record DepartmentCounts(int adminCount, int userCount) {

  public static final DepartmentCounts NONE = new DepartmentCounts(0, 0);
}

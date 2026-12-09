package org.cdpg.dx.aaa.organization.dao.impl;

import org.cdpg.dx.aaa.organization.config.Constants;
import org.cdpg.dx.aaa.organization.dao.DepartmentMembershipRequestDAO;
import org.cdpg.dx.aaa.organization.models.DepartmentMembershipRequest;
import org.cdpg.dx.database.postgres.base.dao.AbstractBaseDAO;
import org.cdpg.dx.database.postgres.service.PostgresService;

public class DepartmentMembershipRequestDAOImpl extends AbstractBaseDAO<DepartmentMembershipRequest>
    implements DepartmentMembershipRequestDAO {

  public DepartmentMembershipRequestDAOImpl(PostgresService postgresService) {
    super(
        postgresService,
        Constants.DEPARTMENT_MEMBERSHIP_REQUEST_TABLE,
        "id",
        DepartmentMembershipRequest::fromJson);
  }
}

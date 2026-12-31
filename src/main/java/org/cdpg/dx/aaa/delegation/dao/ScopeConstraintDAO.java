package org.cdpg.dx.aaa.delegation.dao;

import io.vertx.core.Future;
import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.delegation.models.DelegationScopeConstraint;
import org.cdpg.dx.database.postgres.base.dao.BaseDAO;

public interface ScopeConstraintDAO extends BaseDAO<DelegationScopeConstraint> {

  /**
   * Inserts the constraint. If the same delegation, role, scope and entity already has a row that is
   * past its expiry, that row is renewed instead; if the existing row is still live, fails with a
   * conflict.
   */
  Future<DelegationScopeConstraint> createOrRenewExpired(DelegationScopeConstraint constraint);

  Future<Integer> deleteByConstraint(
      UUID delegationId, String role, String scope, String entityId, String entityType);
}

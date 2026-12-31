package org.cdpg.dx.aaa.shareAssets.dao;

import io.vertx.core.Future;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.cdpg.dx.aaa.shareAssets.dao.model.VisibilityEntity;
import org.cdpg.dx.common.request.PaginatedRequest;
import org.cdpg.dx.database.postgres.models.PaginatedResult;

public interface VisibilityDao {

  Future<Void> shareWithUsers(
      UUID itemId, UUID sharedBy, List<UUID> userIds, ItemScope itemScope);

  Future<Void> shareWithOrganizations(
      UUID itemId, UUID sharedBy, List<UUID> orgIds, ItemScope itemScope);

  /** Paginated share records matching the request's filters (provider / org / dept listings). */
  Future<PaginatedResult<VisibilityEntity>> listShares(PaginatedRequest request);

  /** Distinct item ids of the share records matching the request's filters, ignoring paging. */
  Future<Set<String>> listSharedItemIds(PaginatedRequest request);

  Future<List<VisibilityEntity>> getAssetsSharedWithMe(UUID userId, String orgId);

  Future<Void> revokeUserShare(UUID itemId, List<UUID> userIds);

  Future<Void> revokeOrganizationShare(UUID itemId, List<UUID> orgIds);

  Future<List<VisibilityEntity>> getVisibilityDetails(UUID itemId);
  Future<Boolean> hasActiveUserShare(UUID itemId, UUID userId);
  Future<Boolean> hasActiveOrganizationShare(UUID itemId, UUID orgId);

  /**
   * The shared item's owning organization and department, snapshotted onto each share row. Either
   * may be null (an independent provider's item, or an organization without departments).
   */
  record ItemScope(UUID organizationId, UUID hierarchyNodeId) {
    public static final ItemScope NONE = new ItemScope(null, null);
  }
}

package org.cdpg.dx.aaa.shareAssets.service;

import io.vertx.core.Future;
import java.util.List;
import java.util.UUID;
import org.cdpg.dx.aaa.shareAssets.dao.VisibilityDao.ItemScope;
import org.cdpg.dx.aaa.shareAssets.dao.model.VisibilityEntity;
import org.cdpg.dx.common.request.PaginatedRequest;
import org.cdpg.dx.database.postgres.models.PaginatedResult;

public interface VisibilityService {

  Future<Void> shareAssets(
      UUID itemId, String shareType, UUID sharedBy, List<UUID> ids, ItemScope itemScope);

  Future<Void> revokeAssets(UUID itemId, String shareType, List<UUID> ids);

  Future<List<VisibilityEntity>> getAssetsSharedWithMe(UUID userId, String orgId);

  Future<List<VisibilityEntity>> getVisibilityDetails(UUID itemId);

  /**
   * Share records matching the request's filters, enriched with user / organization / sharedBy
   * and item details. Backs the provider, org_admin and dept_admin share listings.
   */
  Future<PaginatedResult<VisibilityEntity>> listShares(PaginatedRequest request);
}

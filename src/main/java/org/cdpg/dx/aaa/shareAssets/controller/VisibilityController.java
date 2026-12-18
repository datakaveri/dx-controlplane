package org.cdpg.dx.aaa.shareAssets.controller;

import static org.cdpg.dx.aaa.shareAssets.util.Constants.DB_CREATED_AT;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.DB_ITEM_HIERARCHY_NODE_ID;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.DB_ITEM_ID;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.DB_ITEM_ORGANIZATION_ID;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.DB_SHARED_BY;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.DB_SHARE_TYPE;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.DB_STATUS;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.DB_UPDATED_AT;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.GET_DEPARTMENT_SHARES_API;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.GET_ORGANISATION_SHARES_API;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.GET_PROVIDER_SHARES_API;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.GET_SHARED_ASSETS_API;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.GET_SHARED_ASSETS_WITH_ME_API;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.REVOKE_SHARED_ASSETS_API;
import static org.cdpg.dx.aaa.shareAssets.util.Constants.SHARE_ASSETS_API;

import io.vertx.core.Handler;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.RoutingContext;
import io.vertx.ext.web.openapi.RouterBuilder;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cdpg.dx.aaa.organization.handler.DeptAdminAccessHandler;
import org.cdpg.dx.aaa.organization.models.DeptAdminScope;
import org.cdpg.dx.aaa.shareAssets.dao.VisibilityDao.ItemScope;
import org.cdpg.dx.aaa.shareAssets.dao.model.VisibilityEntity;
import org.cdpg.dx.aaa.shareAssets.handler.ItemOwnershipCheck;
import org.cdpg.dx.aaa.shareAssets.service.VisibilityService;
import org.cdpg.dx.aaa.shareAssets.service.model.ShareRequest;
import org.cdpg.dx.apiserver.ApiController;
import org.cdpg.dx.auth.authorization.handler.AuthorizationHandler;
import org.cdpg.dx.auth.model.Scopes;
import org.cdpg.dx.common.URNGenerator;
import org.cdpg.dx.common.exception.DxBadRequestException;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.cdpg.dx.common.model.DxUser;
import org.cdpg.dx.common.request.PaginatedRequest;
import org.cdpg.dx.common.request.PaginationRequestBuilder;
import org.cdpg.dx.common.response.ResponseBuilder;
import org.cdpg.dx.common.util.RoutingContextHelper;
import org.cdpg.dx.database.elastic.service.ElasticsearchService;
import org.cdpg.dx.keycloak.service.KeycloakUserService;

public class VisibilityController implements ApiController {

  private static final Logger LOGGER = LogManager.getLogger(VisibilityController.class);

  /** Sortable API fields -> share table columns, for the provider / org / dept listings. */
  private static final Map<String, String> API_TO_DB_MAP =
      Map.of("createdAt", DB_CREATED_AT, "updatedAt", DB_UPDATED_AT);

  /**
   * {@code ?itemActive=true|false}: only shares of items that are (or are not) active in the
   * catalogue. It is not a share-table column: it is listed with the filters only so that
   * PaginationRequestBuilder's unknown-param check accepts it, and is taken back out of the built
   * request before the query (see {@link #withoutItemActiveFilter}).
   */
  private static final String ITEM_ACTIVE_PARAM = "itemActive";

  /** Query filters common to every share listing. */
  private static final Map<String, String> SHARE_FILTERS =
      Map.of(
          "status", DB_STATUS,
          "shareType", DB_SHARE_TYPE,
          "itemId", DB_ITEM_ID,
          ITEM_ACTIVE_PARAM, ITEM_ACTIVE_PARAM);

  /** Org / dept listings can also be narrowed to one provider's shares. */
  private static final Map<String, String> ORG_SHARE_FILTERS = withProviderFilter(SHARE_FILTERS);

  private final VisibilityService visibilityService;
  private final URNGenerator urnGenerator;
  private final ItemOwnershipCheck itemOwnershipCheck;
  private final KeycloakUserService keycloakUserService;
  private final DeptAdminAccessHandler deptAdminAccess;

  public VisibilityController(
      VisibilityService visibilityService,
      ElasticsearchService elasticsearchService,
      KeycloakUserService keycloakUserService,
      DeptAdminAccessHandler deptAdminAccess,
      String docIndex,
      URNGenerator urnGenerator) {

    this.visibilityService = visibilityService;
    this.urnGenerator = urnGenerator;
    itemOwnershipCheck = new ItemOwnershipCheck(elasticsearchService, docIndex);
    this.keycloakUserService = keycloakUserService;
    this.deptAdminAccess = deptAdminAccess;
  }

  private static Map<String, String> withProviderFilter(Map<String, String> filters) {
    Map<String, String> out = new HashMap<>(filters);
    out.put("providerId", DB_SHARED_BY);
    return Map.copyOf(out);
  }

  @Override
  public void register(RouterBuilder builder) {
    Handler<RoutingContext> providerAccess =
        AuthorizationHandler.forScopes(Scopes.OWN_ASSET_MANAGEMENT);
    Handler<RoutingContext> selfAccess = AuthorizationHandler.forScopes(Scopes.DATA_ACCESS);

    builder
        .operation(SHARE_ASSETS_API)
        .handler(providerAccess)
        .handler(itemOwnershipCheck)
        .handler(this::shareAssetsHandler);

    builder
        .operation(REVOKE_SHARED_ASSETS_API)
        .handler(providerAccess)
        .handler(itemOwnershipCheck)
        .handler(this::revokeAssetsHandler);

    builder
        .operation(GET_SHARED_ASSETS_API)
        .handler(providerAccess)
        .handler(itemOwnershipCheck)
        .handler(this::getSharedAssetsHandler);

    builder.operation(GET_SHARED_ASSETS_WITH_ME_API)
        .handler(selfAccess)
        .handler(this::getSharedAssetsWithMeHandler);

    builder
        .operation(GET_PROVIDER_SHARES_API)
        .handler(providerAccess)
        .handler(this::getProviderSharesHandler);

    builder
        .operation(GET_ORGANISATION_SHARES_API)
        .handler(AuthorizationHandler.forScopes(Scopes.ORG_ASSET_MANAGEMENT))
        .handler(this::getOrganisationSharesHandler);

    builder
        .operation(GET_DEPARTMENT_SHARES_API)
        .handler(
            deptAdminAccess.withDeptScopes(
                AuthorizationHandler.forScopes(Scopes.DEPT_ASSET_MANAGEMENT)))
        .handler(this::getDepartmentSharesHandler);
  }

  /**
   * Provider: every share the caller has made on their own items. For a delegated call the
   * principal's sub is the delegator, so the delegate sees the delegator's shares.
   */
  private void getProviderSharesHandler(RoutingContext ctx) {
    LOGGER.info("Handling get provider shares request");

    DxUser user = RoutingContextHelper.fromPrincipal(ctx);
    listShares(ctx, SHARE_FILTERS, Map.of(DB_SHARED_BY, user.sub().toString()));
  }

  /** Org Admin: shares made by any provider on items owned by the caller's organization. */
  private void getOrganisationSharesHandler(RoutingContext ctx) {
    LOGGER.info("Handling get organisation shares request");

    DxUser user = RoutingContextHelper.fromPrincipal(ctx);

    keycloakUserService
        .getUserById(user.sub())
        .onFailure(
            err -> {
              LOGGER.error("Failed to fetch user from Keycloak", err);
              ctx.fail(new DxForbiddenException("Invalid user"));
            })
        .onSuccess(
            kcUser -> {
              String orgId = kcUser.organisationId();
              if (orgId == null || orgId.isBlank()) {
                ctx.fail(new DxForbiddenException("User is not part of an organization"));
                return;
              }
              listShares(ctx, ORG_SHARE_FILTERS, Map.of(DB_ITEM_ORGANIZATION_ID, orgId));
            });
  }

  /**
   * Dept Admin: shares made on items owned by the department the caller administers or any of its
   * sub-departments, narrowable by {@code ?departmentScope=}. Items with no owning department are
   * not included.
   */
  private void getDepartmentSharesHandler(RoutingContext ctx) {
    LOGGER.info("Handling get department shares request");

    DeptAdminScope scope = DeptAdminAccessHandler.scopeOf(ctx);
    if (scope == null) {
      ctx.fail(new DxForbiddenException("Only a department admin can access this endpoint"));
      return;
    }

    Map<String, Object> additionalFilters;
    try {
      additionalFilters =
          Map.of(
              DB_ITEM_ORGANIZATION_ID, scope.organizationId().toString(),
              DB_ITEM_HIERARCHY_NODE_ID, DeptAdminAccessHandler.requestedNodeIds(ctx, scope));
    } catch (RuntimeException e) {
      ctx.fail(e);
      return;
    }

    listShares(
        ctx,
        DeptAdminAccessHandler.withDepartmentScopeParam(
            ORG_SHARE_FILTERS, DB_ITEM_HIERARCHY_NODE_ID),
        additionalFilters);
  }

  private void listShares(
      RoutingContext ctx, Map<String, String> allowedFilters, Map<String, Object> scopeFilters) {

    PaginatedRequest request;
    Boolean itemActive;
    try {
      itemActive = itemActiveParam(ctx);
      request =
          PaginationRequestBuilder.from(ctx)
              .allowedFiltersDbMap(allowedFilters)
              .apiToDbMap(API_TO_DB_MAP)
              .additionalFilters(scopeFilters)
              .allowedTimeFields(Set.of(DB_CREATED_AT, DB_UPDATED_AT))
              .defaultTimeField(DB_CREATED_AT)
              .defaultSort(DB_UPDATED_AT, "desc")
              .allowedSortFields(API_TO_DB_MAP.keySet())
              .build();
      request = withoutItemActiveFilter(request);
    } catch (RuntimeException e) {
      ctx.fail(e);
      return;
    }

    LOGGER.debug("PaginatedRequest for share listing: {}", request);

    visibilityService
        .listShares(request, itemActive)
        .onSuccess(
            page ->
                ResponseBuilder.sendSuccess(
                    ctx,
                    page.data().stream().map(VisibilityEntity::toJson).toList(),
                    page.paginationInfo(),
                    urnGenerator))
        .onFailure(
            err -> {
              LOGGER.error("Failed listing shares: {}", err.getMessage(), err);
              ctx.fail(err);
            });
  }

  /** {@code ?itemActive=}: true, false, or null when not given. */
  private static Boolean itemActiveParam(RoutingContext ctx) {
    String raw = ctx.queryParams().get(ITEM_ACTIVE_PARAM);
    if (raw == null || raw.isBlank()) {
      return null;
    }
    return switch (raw.trim().toLowerCase()) {
      case "true" -> Boolean.TRUE;
      case "false" -> Boolean.FALSE;
      default -> throw new DxBadRequestException("itemActive must be true or false");
    };
  }

  /** The request without the {@link #ITEM_ACTIVE_PARAM} pseudo-filter. */
  private static PaginatedRequest withoutItemActiveFilter(PaginatedRequest request) {
    if (!request.filters().containsKey(ITEM_ACTIVE_PARAM)) {
      return request;
    }
    Map<String, Object> filters = new HashMap<>(request.filters());
    filters.remove(ITEM_ACTIVE_PARAM);
    return new PaginatedRequest(
        request.page(),
        request.size(),
        filters,
        request.temporalRequests(),
        request.orderByList(),
        request.fuzzyFilters());
  }

  private void getSharedAssetsWithMeHandler(RoutingContext ctx) {

    DxUser user = RoutingContextHelper.fromPrincipal(ctx);

    UUID userId = UUID.fromString(user.sub().toString());

    keycloakUserService
        .getUserById(userId)
        .compose(kcUser -> visibilityService.getAssetsSharedWithMe(userId, kcUser.organisationId()))
        .onSuccess(
            result ->
                ResponseBuilder.sendSuccess(
                    ctx, result.stream().map(VisibilityEntity::toJson).toList(), urnGenerator))
        .onFailure(ctx::fail);
  }

  private void shareAssetsHandler(RoutingContext ctx) {

    LOGGER.info("Handling share assets request");

    ShareRequest request = ShareRequest.fromJson(ctx.body().asJsonObject());

    DxUser user = RoutingContextHelper.fromPrincipal(ctx);

    visibilityService
        .shareAssets(
            request.getItemId(),
            request.getShareType(),
            UUID.fromString(user.sub().toString()),
            request.getIds(),
            itemScopeOf(ItemOwnershipCheck.itemSourceOf(ctx)))
        .onSuccess(
            res -> {
              LOGGER.info(
                  "Assets shared successfully for item {} by user {}",
                  request.getItemId(),
                  user.sub());

              ResponseBuilder.sendSuccess(ctx, "Assets shared successfully", urnGenerator);
            })
        .onFailure(
            err -> {
              LOGGER.error(
                  "Failed sharing assets for item {} : {}",
                  request.getItemId(),
                  err.getMessage(),
                  err);

              ctx.fail(err);
            });
  }

  /** The item's owning organization / department from its catalogue document, as far as known. */
  private static ItemScope itemScopeOf(JsonObject itemSource) {
    if (itemSource == null) {
      return ItemScope.NONE;
    }
    return new ItemScope(
        uuidOrNull(itemSource.getString("organizationId")),
        uuidOrNull(itemSource.getString("hierarchyNodeId")));
  }

  private static UUID uuidOrNull(String value) {
    if (value == null || value.isBlank()) {
      return null;
    }
    try {
      return UUID.fromString(value.trim());
    } catch (IllegalArgumentException e) {
      LOGGER.warn("Ignoring non-UUID item scope value: {}", value);
      return null;
    }
  }

  private void revokeAssetsHandler(RoutingContext ctx) {

    LOGGER.info("Handling revoke shared assets request");

    ShareRequest request = ShareRequest.fromJson(ctx.body().asJsonObject());

    visibilityService
        .revokeAssets(request.getItemId(), request.getShareType(), request.getIds())
        .onSuccess(
            res -> {
              LOGGER.info("Shared access revoked successfully for item {}", request.getItemId());

              ResponseBuilder.sendSuccess(ctx, "Shared access revoked successfully", urnGenerator);
            })
        .onFailure(
            err -> {
              LOGGER.error(
                  "Failed revoking shared access for item {} : {}",
                  request.getItemId(),
                  err.getMessage(),
                  err);

              ctx.fail(err);
            });
  }

  private void getSharedAssetsHandler(RoutingContext ctx) {

    LOGGER.info("Handling get shared assets request");

    String itemId = ctx.queryParams().get("itemId");

    visibilityService
        .getVisibilityDetails(UUID.fromString(itemId))
        .onSuccess(
            result -> {
              LOGGER.info("Fetched visibility details successfully for item {}", itemId);

              ResponseBuilder.sendSuccess(
                  ctx, result.stream().map(VisibilityEntity::toJson).toList(), urnGenerator);
            })
        .onFailure(
            err -> {
              LOGGER.error(
                  "Failed fetching visibility details for item {} : {}",
                  itemId,
                  err.getMessage(),
                  err);

              ctx.fail(err);
            });
  }
}

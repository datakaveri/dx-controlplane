package org.cdpg.dx.aaa.item.controller;

import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.AUDIT_ENABLED;
import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.CHECK_ITEM_NAME_AVAILABILITY;
import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.CONTEXT;
import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.CREATE_ITEM;
import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.DELETE_ITEM;
import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.DID;
import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.DOWNLOAD_SCRIPT;
import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.GET_ITEM;
import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.GET_ITEM_WITH_ACCESS;
import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.IS_DELEGATOR;
import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.PATCH_ITEM;
import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.PATCH_ITEM_META_DATA;
import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.RESULT;
import static org.cdpg.dx.aaa.apiserver.config.ApiConstants.UPDATE_ITEM;
import static org.cdpg.dx.aaa.common.Constants.*;
import static org.cdpg.dx.aaa.item.util.ItemExistenceValidator.getUtcDatetimeAsString;
import static org.cdpg.dx.database.elastic.util.Constants.DATA_UPLOAD_STATUS;
import static org.cdpg.dx.database.elastic.util.Constants.PUBLISH_STATUS;
import static org.cdpg.dx.database.elastic.util.Constants.VERIFIED_BY;

import io.vertx.core.Future;
import io.vertx.core.Handler;
import io.vertx.core.Promise;
import io.vertx.core.http.HttpServerResponse;
import io.vertx.core.json.JsonArray;
import io.vertx.core.json.JsonObject;
import io.vertx.ext.web.RoutingContext;
import io.vertx.ext.web.openapi.RouterBuilder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cdpg.dx.aaa.apiserver.config.ApiConstants;
import org.cdpg.dx.aaa.common.ItemType;
import org.cdpg.dx.aaa.common.VerifyItemTypeAndRole;
import org.cdpg.dx.aaa.delegation.ItemOwnershipValidator;
import org.cdpg.dx.aaa.delegation.service.DelegationService;
import org.cdpg.dx.aaa.email.util.EmailComposer;
import org.cdpg.dx.aaa.item.enums.ItemAuditOperation;
import org.cdpg.dx.aaa.item.model.Item;
import org.cdpg.dx.aaa.item.service.AssetDeletionCleanupService;
import org.cdpg.dx.aaa.item.service.CentralSyncedItemPatcher;
import org.cdpg.dx.aaa.item.service.ItemFetchService;
import org.cdpg.dx.aaa.item.service.ItemRegistryService;
import org.cdpg.dx.aaa.item.service.ItemService;
import org.cdpg.dx.aaa.item.service.ScriptGenerationService;
import org.cdpg.dx.aaa.item.util.*;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDAO;
import org.cdpg.dx.aaa.organization.dao.OrganizationUserDepartmentDAO;
import org.cdpg.dx.aaa.organization.handler.DeptAdminAccessHandler;
import org.cdpg.dx.aaa.organization.models.DeptAdminScope;
import org.cdpg.dx.aaa.organization.models.OrganizationUser;
import org.cdpg.dx.aaa.organization.models.OrganizationUserDepartment;
import org.cdpg.dx.aaa.organization.models.Role;
import org.cdpg.dx.aaa.organization.service.DeptAdminScopeResolver;
import org.cdpg.dx.aaa.organization.service.OrganizationHierarchyService;
import org.cdpg.dx.acl.accessRequest.dao.AccessRequestDao;
import org.cdpg.dx.acl.policy.dao.PolicyDao;
import org.cdpg.dx.acl.policy.service.PolicyService;
import org.cdpg.dx.acl.policy.service.impl.PolicyServiceImpl;
import org.cdpg.dx.acl.rule.dao.AccessRuleDao;
import org.cdpg.dx.apiserver.ApiController;
import org.cdpg.dx.auditing.handler.AuditingHandler;
import org.cdpg.dx.auditing.v2.util.AuditContextExtractor;
import org.cdpg.dx.auditing.v2.model.UserActivityAuditLogBuilder;
import org.cdpg.dx.auth.authorization.handler.AuthorizationHandler;
import org.cdpg.dx.auth.model.DxRole;
import org.cdpg.dx.auth.model.Scopes;
import org.cdpg.dx.common.URNGenerator;
import org.cdpg.dx.common.exception.DxBadRequestException;
import org.cdpg.dx.common.exception.DxConflictException;
import org.cdpg.dx.common.exception.DxForbiddenException;
import org.cdpg.dx.common.exception.DxInternalServerErrorException;
import org.cdpg.dx.common.exception.DxNotFoundException;
import org.cdpg.dx.common.exception.DxUnauthorizedException;
import org.cdpg.dx.common.model.DxUser;
import org.cdpg.dx.common.response.ResponseBuilder;
import org.cdpg.dx.common.util.AssetAccessScopes;
import org.cdpg.dx.common.util.CpRoutingContextHelper;
import org.cdpg.dx.common.util.RoutingContextHelper;
import org.cdpg.dx.keycloak.service.KeycloakUserService;

public class ItemController implements ApiController {
  private static final Logger LOGGER = LogManager.getLogger(ItemController.class);
  private final AuditingHandler auditingHandler;
  private final ItemService itemService;
  private final ItemService centralItemService;
  private final ItemFetchService itemFetchService;
  private final CentralSyncedItemPatcher itemPatcher;
  private final DelegationService delegationService;
  private final String vocContext;
  private final String uploadedBy;
  private final boolean isCentralCatEnabled;
  private final URNGenerator urnGenerator;

  private final ItemExistenceValidator itemExistenceValidator;
  private final ItemRegistryService itemRegistryService;
  private final ScriptGenerationService scriptGenerationService;
  private final ItemOwnershipValidator itemOwnershipValidator;
  private final VerifyItemTypeAndRole verifyItemTypeAndRole = new VerifyItemTypeAndRole();
  private final KeycloakUserService keycloakUserService;
  private final EmailComposer emailComposer;
  private final PolicyService policyService;
  private final OrganizationUserDAO organizationUserDAO;
  private final OrganizationUserDepartmentDAO userDepartmentDAO;
  private final OrganizationHierarchyService organizationHierarchyService;
  private final DeptAdminScopeResolver deptAdminScopeResolver;
  private final DeptAdminAccessHandler deptAdminAccess;
  private final AssetDeletionCleanupService assetDeletionCleanupService;

  public ItemController(
      AuditingHandler auditingHandler,
      ItemService itemService,
      ItemOwnershipValidator itemOwnershipValidator,
      ItemService centralItemService,
      String vocContext,
      String uploadedBy,
      boolean isCentralCatEnabled,
      URNGenerator urnGenerator,
      ItemRegistryService itemRegistryService,
      DelegationService delegationService,
      KeycloakUserService keycloakUserService,
      EmailComposer emailComposer,
      PolicyDao policyDao,
      AccessRuleDao accessRuleDao,
      AccessRequestDao accessRequestDao,
      String apdURL,
      OrganizationUserDAO organizationUserDAO,
      OrganizationUserDepartmentDAO userDepartmentDAO,
      OrganizationHierarchyService organizationHierarchyService,
      AssetDeletionCleanupService assetDeletionCleanupService) {
    this.auditingHandler = auditingHandler;
    this.itemService = itemService;
    this.centralItemService = centralItemService;
    this.vocContext = vocContext;
    this.itemOwnershipValidator = itemOwnershipValidator;
    this.uploadedBy = uploadedBy;
    this.isCentralCatEnabled = isCentralCatEnabled;
    this.urnGenerator = urnGenerator;
    this.itemExistenceValidator =
        new ItemExistenceValidator(itemService, centralItemService, isCentralCatEnabled);
    this.itemRegistryService = itemRegistryService;
    this.scriptGenerationService = new ScriptGenerationService();
    this.itemFetchService =
        new ItemFetchService(itemService, centralItemService, isCentralCatEnabled);
    this.itemPatcher =
        new CentralSyncedItemPatcher(itemService, centralItemService, isCentralCatEnabled);
    this.delegationService = delegationService;
    this.keycloakUserService = keycloakUserService;
    this.emailComposer = emailComposer;
    this.policyService =
        new PolicyServiceImpl(itemService, keycloakUserService, policyDao, accessRuleDao,
            accessRequestDao, apdURL);
    this.organizationUserDAO = organizationUserDAO;
    this.userDepartmentDAO = userDepartmentDAO;
    this.organizationHierarchyService = organizationHierarchyService;
    this.deptAdminScopeResolver =
        new DeptAdminScopeResolver(
            organizationUserDAO, userDepartmentDAO, organizationHierarchyService);
    this.deptAdminAccess =
        new DeptAdminAccessHandler(deptAdminScopeResolver, organizationHierarchyService);
    this.assetDeletionCleanupService = assetDeletionCleanupService;
  }

  /**
   * A dept_admin holds no org-level scope, only DEPT_ASSET_PUBLISH (granted by
   * DeptAdminAccessHandler), which lets them verify items owned by a department in their subtree
   * -- and change nothing else on them. Such a patch is evaluated as
   * the org_admin's would be (ORG_ASSET_PUBLISH added to its scopes), with
   * {@code ItemServiceImpl.patchItem} restricting the match to the subtree via the request's
   * deptScopedNodeIds.
   */
  private static boolean isDeptAdminVerification(
      DeptAdminScope deptAdminScope, JsonArray allowedScopes, JsonObject body) {
    return deptAdminScope != null
        && allowedScopes.contains(Scopes.DEPT_ASSET_PUBLISH)
        && !allowedScopes.contains(Scopes.ORG_ASSET_PUBLISH)
        && body.containsKey(ITEM_STATUS)
        && VERIFIED.equalsIgnoreCase(body.getString(ITEM_STATUS));
  }

  /** Builds the patch request, applying a dept_admin verification's subtree restriction. */
  private Future<PatchItemRequest> buildPatchItemRequest(
      String id,
      String userId,
      JsonObject body,
      JsonArray allowedScopes,
      List<String> roles,
      DeptAdminScope deptAdminScope,
      boolean deptAdminVerification) {
    if (deptAdminVerification) {
      JsonArray effectiveScopes = allowedScopes.copy().add(Scopes.ORG_ASSET_PUBLISH);
      PatchItemRequest patchItemRequest =
          new PatchItemRequest(
              id,
              deptAdminScope.organizationId().toString(),
              userId,
              body,
              effectiveScopes,
              roles);
      patchItemRequest.setDeptScopedNodeIds(deptAdminScope.nodeIdStrings());
      return Future.succeededFuture(patchItemRequest);
    }

    // Fetch orgId from Keycloak, then (for org-scoped admins) resolve whether
    // the caller is a dept_admin who must be restricted to their own subtree.
    return keycloakUserService
        .getUserById(UUID.fromString(userId))
        .onFailure(err -> LOGGER.error("Failed to fetch user from Keycloak", err))
        .compose(
            keycloakUser -> {
              String orgId = keycloakUser.organisationId();
              return resolveDeptScopedNodeIds(orgId, userId)
                  .map(deptScopedNodeIds -> {
                    PatchItemRequest patchItemRequest =
                        new PatchItemRequest(id, orgId, userId, body, allowedScopes, roles);
                    patchItemRequest.setDeptScopedNodeIds(deptScopedNodeIds);
                    return patchItemRequest;
                  });
            });
  }

  /**
   * Resolves the department-subtree restriction (if any) a dept_admin's
   * patch must be scoped to. Returns {@code null} when the caller isn't a
   * dept_admin (including the org_admin, who stays unrestricted) --
   * callers should fall back to the existing flat org-id query in that case.
   */
  private Future<List<String>> resolveDeptScopedNodeIds(String orgIdStr, String userIdStr) {
    if (orgIdStr == null || orgIdStr.isBlank()) {
      return Future.succeededFuture(null);
    }

    return deptAdminScopeResolver
        .resolveNodeIdStrings(UUID.fromString(orgIdStr), UUID.fromString(userIdStr))
        .recover(err -> Future.succeededFuture(null));
  }

  @Override
  public void register(RouterBuilder builder) {
    Handler<RoutingContext> assetManagementAccess =
        AuthorizationHandler.forScopes(
            Scopes.OWN_ASSET_MANAGEMENT, Scopes.ORG_ASSET_MANAGEMENT, Scopes.ASSET_MANAGEMENT,
            Scopes.ORG_ASSET_PUBLISH);
    // dept_admins may additionally reach the patch routes to verify items in their subtree
    Handler<RoutingContext> patchAccess =
        deptAdminAccess.withDeptScopes(
            AuthorizationHandler.forScopes(
                Scopes.OWN_ASSET_MANAGEMENT, Scopes.ORG_ASSET_MANAGEMENT, Scopes.ASSET_MANAGEMENT,
                Scopes.ASSET_PUBLISH, Scopes.ORG_ASSET_PUBLISH, Scopes.DEPT_ASSET_PUBLISH));
    Handler<RoutingContext> providerScriptAccess =
        AuthorizationHandler.forScopes(Scopes.OWN_ASSET_MANAGEMENT);

    builder
        .operation(CREATE_ITEM)
        .handler(auditingHandler::handleApiAudit)
        .handler(assetManagementAccess)
        .handler(verifyItemTypeAndRole)
        .handler(this::handleCreateOrUpdateItem);

    builder
        .operation(GET_ITEM)
        .handler(auditingHandler::handleApiAudit)
        .handler(this::handleGetItem);

    builder
        .operation(DELETE_ITEM)
        .handler(auditingHandler::handleApiAudit)
        .handler(assetManagementAccess)
        .handler(this::handleDeleteItem);

    builder
        .operation(UPDATE_ITEM)
        .handler(auditingHandler::handleApiAudit)
        .handler(assetManagementAccess)
        .handler(verifyItemTypeAndRole)
        .handler(this::handleCreateOrUpdateItem);

    builder
        .operation(PATCH_ITEM_META_DATA)
        .handler(auditingHandler::handleApiAudit)
        .handler(patchAccess)
        .handler(this::handlePatchItemMetaData);

    builder
        .operation(PATCH_ITEM)
        .handler(auditingHandler::handleApiAudit)
        .handler(patchAccess)
        .handler(this::handlePatchItem);

    builder
        .operation(GET_ITEM_WITH_ACCESS)
        .handler(auditingHandler::handleApiAudit)
        .handler(this::handleGetItemWithAccess);

    builder
        .operation(CHECK_ITEM_NAME_AVAILABILITY)
        .handler(auditingHandler::handleApiAudit)
        .handler(this::handleVerifyItemNameAvailability);

    builder
        .operation(DOWNLOAD_SCRIPT)
        .handler(auditingHandler::handleApiAudit)
        .handler(this::handleDownloadScript);

    LOGGER.debug("Item Controller registered");
  }

  private void handleVerifyItemNameAvailability(RoutingContext ctx) {
    LOGGER.debug("Handling item name availability check");

    try {
      String name = ctx.queryParams().get(NAME);
      if (name == null || name.isBlank()) {
        ctx.fail(new DxBadRequestException("Query param 'name' is required"));
        return;
      }

      itemService
          .isItemNameExists(name)
          .onSuccess(
              exists -> {
                if (Boolean.TRUE.equals(exists)) {
                  //  Already exists → 409
                  ctx.fail(new DxConflictException("Asset name Already Exists"));
                } else {
                  //  Available → 200
                  ResponseBuilder.sendSuccess(ctx, "Asset name is available", this.urnGenerator);
                }
              })
          .onFailure(
              err -> {
                LOGGER.error("Error while checking name availability", err);
                ctx.fail(new DxInternalServerErrorException(err.getMessage()));
              });

    } catch (Exception e) {
      LOGGER.error("Unexpected error in name availability check", e);
      ctx.fail(new DxBadRequestException(e.getMessage()));
    }
  }

  private void handleCreateOrUpdateItem(RoutingContext ctx) {
    LOGGER.debug("Handling create/update item");

    JsonObject body = ctx.body().asJsonObject();

    String itemType = extractAndValidateItemType(ctx, body);
    if (itemType == null) {
      return;
    }

    if (!isValidAccessConstraint(ctx, body)) {
      return;
    }

    String method = ctx.request().method().toString();
    UUID userId = UUID.fromString(ctx.user().subject());
    keycloakUserService
        .getUserById(userId)
        .map(dxUser -> injectKeycloakInfoIfApplicable(ctx, dxUser, body, itemType))
        .compose(doc -> attachHierarchyNodeIdOnCreate(method, userId, doc))
        .onFailure(ctx::fail)
        .onSuccess(
            doc -> {

              // Add @context only if user hasn't provided one
              if (!doc.containsKey(CONTEXT) || doc.getString(CONTEXT).isBlank()) {
                doc.put(CONTEXT, vocContext);
              }

              Promise<JsonObject> validationPromise = Promise.promise();
              validateItemExistence(ctx, itemType, doc, method, validationPromise);

              doc.remove(HTTP_METHOD);
              validationPromise
                  .future()
                  .onComplete(
                      result -> {
                        if (result.failed()) {
                          handleValidationFailure(ctx, result.cause());
                          return;
                        }
                        processItemCreationOrUpdate(ctx, method, result.result());
                      });
            });
  }

  /**
   * Notify the relevant admin when a provider creates a new asset. Org providers (creator has an
   * organization) notify their org admin; platform providers notify the COS/platform admin. No
   * email is sent when the creator is acting as an org/platform admin.
   */
  private void notifyAdminOnItemCreation(RoutingContext ctx, JsonObject itemJson) {
    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    List<String> roles = dxUser.roles();
    boolean isAdmin =
        roles.contains(DxRole.ORG_ADMIN.value()) || roles.contains(DxRole.COS_ADMIN.value());
    boolean isProvider = roles.contains(DxRole.PROVIDER.value());

    if (!isProvider || isAdmin) {
      return; // only providers (not admins) trigger creation notifications
    }

    String orgId = ctx.get(ORGANIZATION_ID);
    if (orgId == null || orgId.isBlank()) {
      orgId = dxUser.organisationId();
    }
    String itemName = itemJson.getString(NAME);

    emailComposer
        .sendEmailForItemCreation(ctx.user(), orgId, itemName)
        .onFailure(
            err ->
                LOGGER.error(
                    "Failed to send item creation notification for item {}: {}",
                    itemJson.getString(ID),
                    err.getMessage(),
                    err));
  }

  private void handlePatchItem(RoutingContext ctx) {
    LOGGER.debug("Handling patch item");
    String id = ctx.queryParams().get(ID);

    if (id == null || id.isBlank()) {
      ctx.fail(new DxBadRequestException(DETAIL_ID_NOT_FOUND));
      return;
    }

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    JsonArray allowedScopes = dxUser.scopes();
    boolean hasOrgAssetPublishScope = allowedScopes.contains(Scopes.ORG_ASSET_PUBLISH);
    boolean hasAssetPublishScope = allowedScopes.contains(Scopes.ASSET_PUBLISH);
    boolean isAdmin  = hasOrgAssetPublishScope || hasAssetPublishScope;

    String userId = dxUser.sub().toString();

    JsonObject body = ctx.body().asJsonObject();
    LOGGER.debug("Patch item request body: {}", body);

    if (body.containsKey(PUBLISH_STATUS) && !hasAssetPublishScope) {
      ctx.fail(new DxForbiddenException(
          "Only cos_admin can update publishStatus"));
      return;
    }

    DeptAdminScope deptAdminScope = DeptAdminAccessHandler.scopeOf(ctx);
    boolean deptAdminVerification =
        isDeptAdminVerification(deptAdminScope, allowedScopes, body);

    if (body.containsKey(ITEM_STATUS)) {
      String itemStatus = body.getString(ITEM_STATUS);

      if (VERIFIED.equalsIgnoreCase(itemStatus)
          && !hasOrgAssetPublishScope
          && !deptAdminVerification) {
        ctx.fail(new DxForbiddenException(
            "Only org_admin or the item's dept_admin can update itemStatus to VERIFIED"));
        return;
      }
    }

    if (deptAdminVerification && !Set.of(ITEM_STATUS).containsAll(body.fieldNames())) {
      ctx.fail(new DxForbiddenException(
          "A dept_admin can only update itemStatus on items of their department"));
      return;
    }

    if (!isAdmin) {

      Set<String> allowedFields = Set.of(DATA_UPLOAD_STATUS, ITEM_STATUS);

      boolean isValidProviderUpdate = allowedFields.containsAll(body.fieldNames());

      if (!isValidProviderUpdate) {
        ctx.fail(
            new DxForbiddenException(
                "Providers can only patch dataUploadStatus or itemStatus fields"));
        return;
      }
    }

    if (body.containsKey(CREATED_BY)) {
      ctx.fail(new DxForbiddenException(CREATED_BY + " cannot be updated"));
      return;
    }

    if (!isValidAccessConstraint(ctx, body)) {
      return;
    }

    body.put(LAST_UPDATED, getUtcDatetimeAsString());
    body.put(LAST_UPDATED_BY, getActorId(ctx));

    buildPatchItemRequest(
            id, userId, body, allowedScopes, dxUser.roles(), deptAdminScope,
            deptAdminVerification)
        .compose(itemPatcher::patchItem)
        .onSuccess(
            elasticsearchResponse -> {
              JsonObject itemJson = elasticsearchResponse.getSource();
              UserActivityAuditLogBuilder auditLogBuilder =
                  ItemAuditLogHelper.buildItemAudit(ctx, itemJson, ItemAuditOperation.UPDATE);
              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);
              ResponseBuilder.sendSuccess(
                  ctx,
                  "Success: Item patched successfully",
                  new JsonArray().add(new JsonObject().put(ID, id)),
                  this.urnGenerator);

              // Notify the asset owner (provider) when an admin approves/rejects the item
              // by patching its publishStatus. Providers cannot patch publishStatus, so the
              // presence of this field implies an admin (COS_ADMIN or ORG_ADMIN) decision.
              if (body.containsKey(PUBLISH_STATUS)) {
                String ownerUserId = itemJson.getString(PROVIDER_USER_ID);
                String itemName = itemJson.getString(NAME);
                String publishStatus = body.getString(PUBLISH_STATUS);
                if (ownerUserId != null && !ownerUserId.isBlank()) {
                  emailComposer
                      .sendEmailForItemPublishStatus(
                          UUID.fromString(ownerUserId), itemName, publishStatus)
                      .onFailure(
                          mailErr ->
                              LOGGER.error(
                                  "Failed to send item publish status email to owner {} for item"
                                      + " {}: {}",
                                  ownerUserId,
                                  id,
                                  mailErr.getMessage(),
                                  mailErr));
                } else {
                  LOGGER.warn("No owner found on item {} to notify of publish status change", id);
                }
              }
            })
        .onFailure(
            err -> {
              LOGGER.error("Patch item failed", err);
              ctx.fail(err);
            });
  }

  private void handlePatchItemMetaData(RoutingContext ctx) {
    LOGGER.debug("Handling patch item");
    String id = ctx.queryParams().get(ID);

    if (id == null || id.isBlank()) {
      ctx.fail(new DxBadRequestException(DETAIL_ID_NOT_FOUND));
      return;
    }

    JsonObject body = ctx.body().asJsonObject();
    LOGGER.debug("Patch item request body: {}", body);
    if (body == null || body.isEmpty()) {
      ctx.fail(new DxBadRequestException("Missing or malformed request"));
      return;
    }

    DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
    JsonArray allowedScopes = dxUser.scopes();
    boolean hasOrgAssetPublishScope = allowedScopes.contains(Scopes.ORG_ASSET_PUBLISH);
    boolean hasAssetPublishScope = allowedScopes.contains(Scopes.ASSET_PUBLISH);

    String userId = dxUser.sub().toString();

    if (body.containsKey(PUBLISH_STATUS) && !hasAssetPublishScope) {
      ctx.fail(new DxForbiddenException(
          "Only cos_admin can update publishStatus"));
      return;
    }

    DeptAdminScope deptAdminScope = DeptAdminAccessHandler.scopeOf(ctx);
    boolean deptAdminVerification =
        isDeptAdminVerification(deptAdminScope, allowedScopes, body);

    if (body.containsKey(ITEM_STATUS)) {
      String itemStatus = body.getString(ITEM_STATUS);

      if (VERIFIED.equalsIgnoreCase(itemStatus)
          && !hasOrgAssetPublishScope
          && !deptAdminVerification) {
        ctx.fail(new DxForbiddenException(
            "Only org_admin or the item's dept_admin can update itemStatus to VERIFIED"));
        return;
      }
    }

    if (deptAdminVerification && !Set.of(ITEM_STATUS).containsAll(body.fieldNames())) {
      ctx.fail(new DxForbiddenException(
          "A dept_admin can only update itemStatus on items of their department"));
      return;
    }

    // Restricted fields
    Set<String> restrictedFields =
        Set.of(PROVIDER_USER_ID, ORGANIZATION_ID, ITEM_CREATED_AT, METRICS, CREATED_BY);

    for (String field : restrictedFields) {
      if (body.containsKey(field)) {
        ctx.fail(new DxForbiddenException(field + " cannot be updated using PATCH /item"));
        return;
      }
    }

    if (!isValidAccessConstraint(ctx, body)) {
      return;
    }

    body.put(LAST_UPDATED, getUtcDatetimeAsString());
    body.put(LAST_UPDATED_BY, getActorId(ctx));

    buildPatchItemRequest(
            id, userId, body, allowedScopes, dxUser.roles(), deptAdminScope,
            deptAdminVerification)
        .compose(itemPatcher::patchItem)
        .onSuccess(
            elasticsearchResponse -> {
              JsonObject itemJson = elasticsearchResponse.getSource();
              UserActivityAuditLogBuilder auditLogBuilder =
                  ItemAuditLogHelper.buildItemAudit(ctx, itemJson, ItemAuditOperation.UPDATE);
              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);
              ResponseBuilder.sendSuccess(
                  ctx,
                  "Success: Item patched successfully",
                  new JsonArray().add(new JsonObject().put(ID, id)),
                  this.urnGenerator);
            })
        .onFailure(
            err -> {
              LOGGER.error("Patch item failed", err);
              ctx.fail(err);
            });
  }

  /**
   * {@code accessConstraint} is an optional marker, separate from {@code accessPolicy}, that flags
   * an item for the sandbox workflow. Only {@code SANDBOX} is accepted; items outside the sandbox
   * simply omit the field. The value is normalised to upper case in place.
   *
   * @return false (after failing the request with 400) when the value is invalid
   */
  private boolean isValidAccessConstraint(RoutingContext ctx, JsonObject body) {
    if (body == null || !body.containsKey(ACCESS_CONSTRAINT)) {
      return true;
    }
    Object value = body.getValue(ACCESS_CONSTRAINT);
    if (value instanceof String str && SANDBOX.equalsIgnoreCase(str.trim())) {
      body.put(ACCESS_CONSTRAINT, SANDBOX);
      return true;
    }
    ctx.fail(
        new DxBadRequestException(
            "Invalid " + ACCESS_CONSTRAINT + ": allowed value is " + SANDBOX
                + "; omit the field for non-sandbox items"));
    return false;
  }

  private String extractAndValidateItemType(RoutingContext ctx, JsonObject body) {
    try {
      JsonArray typeArray = body.getJsonArray(TYPE);
      if (typeArray == null || typeArray.isEmpty()) {
        throw new IllegalArgumentException("Missing or empty 'type' field");
      }
      Set<String> type = new HashSet<>(typeArray.getList());
      type.removeIf(t -> !ITEM_TYPES.contains(t) && !ItemType.isPlatformType(t));
      if (type.isEmpty()) {
        throw new IllegalArgumentException("No valid types found in 'type' field");
      }

      String itemType = type.toString().replaceAll("\\[", "").replaceAll("\\]", "");
      ctx.put(ITEM_TYPE, itemType);
      LOGGER.debug("Info: itemType = {}", itemType);
      return itemType;
    } catch (Exception e) {
      LOGGER.error("Invalid 'type' field", e);
      ctx.fail(new DxBadRequestException("Invalid type for item/type not present"));
      return null;
    }
  }

  /**
   * On item creation, decides the item's owning department ({@code hierarchyNodeId}) -- same
   * auto-attribution already done for organizationId. A provider may belong to several
   * departments, or none:
   *
   * <ul>
   *   <li>given -- it must be one of the creator's departments or lie in a subtree they
   *       administer; the org_admin may pick any department of the organisation;
   *   <li>not given -- the creator's only department when they belong to exactly one; none
   *       (an org-level item) when they belong to none or are the org_admin; refused when they
   *       belong to several, as the department is ambiguous.
   * </ul>
   *
   * Does nothing on update or outside an organisation.
   */
  private Future<JsonObject> attachHierarchyNodeIdOnCreate(
      String method, UUID userId, JsonObject doc) {
    if (!REQUEST_POST.equalsIgnoreCase(method)) {
      return Future.succeededFuture(doc);
    }

    String orgIdStr = doc.getString(ORGANIZATION_ID);
    if (orgIdStr == null || orgIdStr.isBlank()) {
      return Future.succeededFuture(doc);
    }
    UUID orgId = UUID.fromString(orgIdStr);

    UUID requested;
    try {
      String raw = doc.getString("hierarchyNodeId");
      requested = raw == null || raw.isBlank() ? null : UUID.fromString(raw.trim());
    } catch (IllegalArgumentException | ClassCastException e) {
      return Future.failedFuture(new DxBadRequestException("hierarchyNodeId must be a UUID"));
    }

    return organizationUserDAO
        .getByOrganizationIdAndUserId(orgId, userId)
        .compose(
            orgUser -> {
              if (orgUser == null) {
                return Future.succeededFuture(doc);
              }
              if (orgUser.role() == Role.ADMIN) {
                return requested == null
                    ? Future.succeededFuture(doc)
                    : requireDepartmentOfOrg(orgId, requested).map(doc);
              }
              return Future.all(
                      userDepartmentDAO.getByUser(orgId, userId),
                      deptAdminScopeResolver.resolve(orgId, userId))
                  .compose(
                      all -> {
                        List<OrganizationUserDepartment> memberships = all.resultAt(0);
                        DeptAdminScope scope = all.resultAt(1);
                        try {
                          UUID nodeId = itemDepartment(requested, memberships, scope);
                          if (nodeId != null) {
                            doc.put("hierarchyNodeId", nodeId.toString());
                          }
                          return Future.succeededFuture(doc);
                        } catch (RuntimeException e) {
                          return Future.failedFuture(e);
                        }
                      });
            });
  }

  /**
   * The department a non-admin creator's new item belongs to (see {@link
   * #attachHierarchyNodeIdOnCreate}); null for an org-level item.
   */
  static UUID itemDepartment(
      UUID requested, List<OrganizationUserDepartment> memberships, DeptAdminScope scope) {
    if (requested != null) {
      boolean ownDepartment = memberships.stream().anyMatch(m -> m.nodeId().equals(requested));
      if (ownDepartment || (scope != null && scope.covers(requested))) {
        return requested;
      }
      throw new DxForbiddenException(
          "hierarchyNodeId must be one of your departments or one you administer");
    }
    List<UUID> departments =
        memberships.stream().map(OrganizationUserDepartment::nodeId).distinct().toList();
    if (departments.size() > 1) {
      throw new DxBadRequestException(
          "You belong to several departments; pass hierarchyNodeId to choose the item's"
              + " department");
    }
    return departments.isEmpty() ? null : departments.getFirst();
  }

  private Future<Void> requireDepartmentOfOrg(UUID orgId, UUID nodeId) {
    return organizationHierarchyService
        .getNode(orgId, nodeId)
        .compose(
            node ->
                node == null
                    ? Future.failedFuture(
                        new DxBadRequestException(
                            "hierarchyNodeId is not a department of your organisation"))
                    : Future.succeededFuture());
  }

  private JsonObject injectKeycloakInfoIfApplicable(
      RoutingContext ctx, DxUser user, JsonObject body, String itemType) {
    if (ItemType.isPlatformType(itemType)) {
      String orgName = user.organisationName();
      String name = user.name();

      String orgId = user.organisationId();
      ctx.put(ORGANIZATION_ID, orgId);

      // Only set organizationId if it exists in token and not already provided in payload
      if (orgId != null && !orgId.isBlank()) {
        body.put(ORGANIZATION_ID, orgId);
      }
      if (orgName != null && !orgName.isBlank()) {
        body.put(ORGANIZATION, orgName);
      }
      if (name != null && !name.isBlank()) {
        body.put(VERIFIED_BY, name);
      }
      // Add uploadedBy only if user hasn't provided one
      if (!body.containsKey(UPLOADED_BY) || body.getString(UPLOADED_BY).isBlank()) {
        body.put(UPLOADED_BY, uploadedBy);
      }
      body.put(SCOPES, RoutingContextHelper.fromPrincipal(ctx).scopes());
    }

    String method = ctx.request().method().toString();

    String actorId = getActorId(ctx);

    if (REQUEST_POST.equalsIgnoreCase(method)) {

      // Only set owner during creation
      body.put(PROVIDER_USER_ID, user.sub());
      body.put(CREATED_BY, actorId);

      body.put(
          METRICS, new JsonObject().put(VIEWS, 0).put(DOWNLOADS, 0).put(LIKES, 0).put(DISLIKES, 0));

    } else if (REQUEST_PUT.equalsIgnoreCase(method)) {

      // Never allow ownership change
      body.remove(PROVIDER_USER_ID);
      // createdBy is restored from the existing item during validation
      body.remove(CREATED_BY);
    }
    body.put(LAST_UPDATED_BY, actorId);
    return body;
  }

  /**
   * Id of the user actually making the request. Under delegation, ctx.user()'s sub is the
   * delegator (who stays the item owner), so the delegate's own id is used instead.
   */
  private static String getActorId(RoutingContext ctx) {
    UUID delegateId = AuditContextExtractor.getDelegateId(ctx);
    return delegateId != null ? delegateId.toString() : ctx.user().subject();
  }

  private void validateItemExistence(
      RoutingContext ctx,
      String itemType,
      JsonObject body,
      String method,
      Promise<JsonObject> promise) {
    if (!ItemType.isPlatformType(itemType)) {
      ctx.fail(new DxBadRequestException("Unsupported item type: " + itemType));
      return;
    }
    switch (ItemType.fromTypeValue(itemType)) {
      case AI_MODEL ->
          itemExistenceValidator.validateAiModel(ctx.user().subject(), body, method, promise);
      case DATA_BANK ->
          itemExistenceValidator.validateDataBank(ctx.user().subject(), body, method, promise);
      case APPS ->
          itemExistenceValidator.validateApps(ctx.user().subject(), body, method, promise);
    }
  }

  private void handleValidationFailure(RoutingContext ctx, Throwable cause) {
    String msg = cause.getMessage();
    LOGGER.error("Item validation failed: {}", msg);
    if (cause instanceof DxConflictException || cause instanceof DxNotFoundException) {
      ctx.fail(cause);
      return;
    }

    if ("validation failed. Incorrect id".equalsIgnoreCase(msg)) {
      ctx.fail(new DxBadRequestException("Syntax of the UUID is incorrect"));
    } else {
      ctx.fail(new DxBadRequestException(msg));
    }
  }

  private void processItemCreationOrUpdate(RoutingContext ctx, String method, JsonObject body) {
    try {
      body.remove(SCOPES);
      Item item = ItemFactory.parse(body);
      if (REQUEST_POST.equalsIgnoreCase(method)) {
        if (ItemType.DATA_BANK.matches(ctx.get(ITEM_TYPE))) {
          handleDataBankCreate(ctx, item, body);
        } else {
          executeWithCentralCatalogue(
              isCentralCatEnabled,

              // Central create
              () -> centralItemService.createItem(item),

              // Local create
              () -> itemService.createItem(item),

              // Central rollback
              () -> centralItemService.deleteItem(item.getId(), item.getName()),
              ctx,
              res -> {
                UserActivityAuditLogBuilder auditLogBuilder =
                    ItemAuditLogHelper.buildItemAudit(
                        ctx, item.toJson(), ItemAuditOperation.CREATE);
                CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

                ResponseBuilder.sendCreatedPreservingNulls(
                    ctx, "Success: Item created", item.toJson(), this.urnGenerator);

                notifyAdminOnItemCreation(ctx, item.toJson());
              });
        }
      } else {
        String subId = "";
        List<String> roles = new ArrayList<>();
        if (ctx.user() != null) {
          subId = ctx.user().principal().getString(SUB);

          JsonObject realmAccess = ctx.user().principal().getJsonObject(REALM_ACCESS);
          if (realmAccess != null && realmAccess.containsKey(ROLES)) {
            JsonArray rolesJson = realmAccess.getJsonArray(ROLES);
            roles = rolesJson.stream().map(Object::toString).collect(Collectors.toList());
          }
        }

        GetItemRequest request = new GetItemRequest(item.getId(), subId);
        request.setRoles(roles);
        request.setScopes(
            AssetAccessScopes.fromPrincipal(ctx.user() != null ? ctx.user().principal() : null));

        itemFetchService
            .fetchForWrite(request)
            .onSuccess(
                existingItemSnapshot -> {
                  JsonObject existingJson = existingItemSnapshot.toJson();

                  String itemOrgId = existingJson.getString(ORGANIZATION_ID);
                  String itemOwnerId = existingJson.getString(PROVIDER_USER_ID);

                  DxUser dxUser = RoutingContextHelper.fromPrincipal(ctx);
                  String currentUserId = dxUser.sub().toString();
                  String currentUserOrgId = ctx.get(ORGANIZATION_ID);
                  List<String> userRoles = dxUser.roles();

                  boolean isCosAdmin = userRoles.contains(DxRole.COS_ADMIN.value());
                  boolean isOrgAdmin = userRoles.contains(DxRole.ORG_ADMIN.value());
                  boolean isOwner = currentUserId.equals(itemOwnerId);
                  boolean sameOrg = currentUserOrgId != null && currentUserOrgId.equals(itemOrgId);

                  if (!(isCosAdmin || (isOrgAdmin && sameOrg) || isOwner)) {

                    ctx.fail(
                        new DxForbiddenException(
                            "Only COS_ADMIN or ORG_ADMIN of same organization or item owner can "
                                + "update"));
                    return;
                  }

                  executeWithCentralCatalogue(
                      isCentralCatEnabled,

                      // Central update
                      () -> centralItemService.updateItem(item),

                      // Local update
                      () -> itemService.updateItem(item),

                      // rollback
                      () -> centralItemService.updateItem(existingItemSnapshot),
                      ctx,
                      res -> {
                        UserActivityAuditLogBuilder auditLogBuilder =
                            ItemAuditLogHelper.buildItemAudit(
                                ctx, item.toJson(), ItemAuditOperation.UPDATE);
                        CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

                        ResponseBuilder.sendSuccessPreservingNulls(ctx, item.toJson(), urnGenerator);
                      });
                })
            .onFailure(ctx::fail);
      }
    } catch (Exception e) {
      LOGGER.error("Failed to parse item into model", e);
      ctx.fail(new DxBadRequestException(e.getMessage()));
    }
  }

  private void handleDataBankCreate(RoutingContext ctx, Item item, JsonObject originalBody) {
    LOGGER.debug("Handling DataBank item creation with integrations");

    // Extract required data from RoutingContext
    String userId = ctx.user().principal().getString(SUB);
    String token = RoutingContextHelper.getTokenOrThrow(ctx);
    JsonObject dataDescriptor =
        ctx.getBodyAsJson().getJsonObject("dataDescriptor", new JsonObject());

    // Create DTO
    DataBankCreationRequest dataBankCreationRequest =
        new DataBankCreationRequest(userId, token, dataDescriptor, originalBody);

    itemRegistryService
        .createDataBankWithIntegrations(dataBankCreationRequest, item)
        .onSuccess(
            response -> {
              LOGGER.debug("DataBank item created successfully with integrations");
              UserActivityAuditLogBuilder auditLogBuilder =
                  ItemAuditLogHelper.buildItemAudit(ctx, item.toJson(), ItemAuditOperation.CREATE);
              CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);
              ResponseBuilder.sendSuccessPreservingNulls(ctx, response.toJson(), this.urnGenerator);

              notifyAdminOnItemCreation(ctx, item.toJson());
            })
        .onFailure(err -> ctx.fail(err));
  }

  private <T> void executeWithCentralCatalogue(
      boolean isCentralCatEnabled,
      Supplier<Future<T>> centralOp,
      Supplier<Future<T>> localOp,
      Runnable centralRollback,
      RoutingContext ctx,
      Handler<T> onSuccess) {
    if (!isCentralCatEnabled) {
      localOp.get().onSuccess(onSuccess).onFailure(err -> handleOperationError(ctx, err));
      return;
    }

    // Central (with one retry)
    centralOp
        .get()
        .recover(
            err -> {
              LOGGER.warn("Central catalogue failed, retrying once", err);
              return centralOp.get();
            })
        .onFailure(
            err -> {
              LOGGER.error("Central catalogue failed after retry");
              handleOperationError(ctx, err);
            })
        .onSuccess(
            centralRes -> {
              // Local
              localOp
                  .get()
                  .onSuccess(onSuccess)
                  .onFailure(
                      localErr -> {
                        LOGGER.error(
                            "Local operation failed, rolling back central catalogue", localErr);

                        // Rollback central
                        try {
                          centralRollback.run();
                        } catch (Exception rollbackErr) {
                          LOGGER.error("Central rollback failed", rollbackErr);
                        }

                        handleOperationError(ctx, localErr);
                      });
            });
  }

  private void handleOperationError(RoutingContext ctx, Throwable cause) {
    LOGGER.error("Item operation failed", cause);
    String msg = cause.getMessage();
    if (cause instanceof DxConflictException
        || cause instanceof DxNotFoundException
        || cause instanceof DxForbiddenException) {
      ctx.fail(cause);
      return;
    }
    ctx.fail(new DxBadRequestException(msg));
  }

  private void handleDeleteItem(RoutingContext ctx) {
    String id = ctx.queryParams().get(ID);

    if (id == null || id.isBlank()) {
      ctx.fail(new DxBadRequestException("Item ID is required"));
      return;
    }

    String subId = "";
    List<String> roles = new ArrayList<>();
    if (ctx.user() != null) {
      subId = ctx.user().principal().getString(SUB);

      JsonObject realmAccess = ctx.user().principal().getJsonObject(REALM_ACCESS);
      if (realmAccess != null && realmAccess.containsKey(ROLES)) {
        JsonArray rolesJson = realmAccess.getJsonArray(ROLES);
        roles = rolesJson.stream().map(Object::toString).collect(Collectors.toList());
      }
    }

    GetItemRequest request = new GetItemRequest(id, subId);
    request.setRoles(roles);
    request.setScopes(
        AssetAccessScopes.fromPrincipal(ctx.user() != null ? ctx.user().principal() : null));
    // Fetch item once(for audit and rollback)
    itemService
        .getItem(request)
        .onFailure(
            err -> {
              LOGGER.error("Delete item failed", err);
              ctx.fail(err);
            })
        .onSuccess(
            getRes -> {
              // handle local not found
              if (getRes.getElasticsearchResponses() == null
                  || getRes.getElasticsearchResponses().isEmpty()
                  || getRes.getElasticsearchResponses().getFirst() == null
                  || getRes.getElasticsearchResponses().getFirst().isEmpty()) {

                ctx.fail(new DxNotFoundException("Item not found for deletion"));
                return;
              }
              JsonObject itemJson = getRes.getElasticsearchResponses().getFirst();
              Item itemSnapshot = ItemFactory.parse(itemJson);

              UUID assetId = UUID.fromString(id);

              policyService
                  .hasActivePolicies(assetId)
                  .compose(
                      hasActivePolicies -> {
                        if (hasActivePolicies) {
                          return Future.failedFuture(
                              new DxConflictException(
                                  "Item cannot be deleted as it has active policies"));
                        }

                        return itemService.backupDeletedItem(itemSnapshot);
                      })
                  .onSuccess(
                      v ->
                          executeWithCentralCatalogue(
                              isCentralCatEnabled,
                              () -> centralItemService.deleteItem(id, itemSnapshot.getName()),
                              () -> itemService.deleteItem(id, itemSnapshot.getName()),
                              () -> centralItemService.createItem(itemSnapshot),
                              ctx,
                              res -> {
                                UserActivityAuditLogBuilder auditLogBuilder =
                                    ItemAuditLogHelper.buildItemAudit(
                                        ctx, itemJson, ItemAuditOperation.DELETE);

                                CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);

                                ResponseBuilder.sendSuccess(
                                    ctx, "Success: Item deleted successfully", this.urnGenerator);

                                // Async, after the response: drop dependent rows (asset_request,
                                // ...) so they don't show up as stale N/A entries.
                                assetDeletionCleanupService.cleanupAsync(ctx.vertx(), assetId);
                              }))
                  .onFailure(ctx::fail);
            });
  }

  private void handleGetItem(RoutingContext ctx) {
    String itemId = ctx.queryParams().get(ApiConstants.ID);
    String auditEnabledParam = ctx.queryParams().get(AUDIT_ENABLED);
    boolean auditEnabled = auditEnabledParam == null || Boolean.parseBoolean(auditEnabledParam);
    LOGGER.debug("Received GET request for item with ID '{}'", itemId);

    if (itemId == null || itemId.isBlank()) {
      ctx.fail(new DxBadRequestException("Item ID is required"));
      return;
    }

    String subId = "";
    List<String> roles = new ArrayList<>();
    if (ctx.user() != null) {
      subId = ctx.user().principal().getString(SUB);

      JsonObject realmAccess = ctx.user().principal().getJsonObject(REALM_ACCESS);
      if (realmAccess != null && realmAccess.containsKey(ROLES)) {
        JsonArray rolesJson = realmAccess.getJsonArray(ROLES);
        roles = rolesJson.stream().map(Object::toString).collect(Collectors.toList());
      }
    }

    String finalSubId = subId;
    List<String> finalRoles = roles;
    List<String> finalScopes =
        AssetAccessScopes.fromPrincipal(ctx.user() != null ? ctx.user().principal() : null);

    Future<String> orgIdFuture =
        finalSubId == null || finalSubId.isBlank()
            ? Future.succeededFuture(null)
            : keycloakUserService
                .getUserById(UUID.fromString(finalSubId))
                .map(DxUser::organisationId);

    orgIdFuture
        .compose(
            organisationId -> {
              GetItemRequest request = new GetItemRequest(itemId, finalSubId);
              request.setRoles(finalRoles);
              request.setScopes(finalScopes);
              request.setOrganizationId(organisationId);
              request.setIncludeSharedAccess(true);

              return itemService.getItem(request);
            })
        .onSuccess(
            responseModel -> {
              if (responseModel.getTotalHits() == 0) {
                LOGGER.error("Fail: Item not found");
                ctx.fail(new DxNotFoundException("doc doesn't exist"));
              } else {
                LOGGER.debug("Item retrieved successfully for ID '{}'", itemId);
                JsonObject itemJson =
                    responseModel.getResponse().getJsonArray(RESULTS).getJsonObject(0);
                if (ctx.user() != null && auditEnabled) {
                  UserActivityAuditLogBuilder auditLogBuilder =
                      ItemAuditLogHelper.buildItemAudit(ctx, itemJson, ItemAuditOperation.VIEW);
                  CpRoutingContextHelper.setAuditingLogV2(ctx, auditLogBuilder);
                }

                ResponseBuilder.sendSuccessPreservingNulls(
                    ctx,
                    "Success: Item fetched successfully",
                    responseModel.getResponse().getJsonArray(RESULTS),
                    responseModel.getPaginationInfo(),
                    this.urnGenerator);
              }
            })
        .onFailure(
            err -> {
              if (err instanceof DxForbiddenException) {
                ctx.fail(err); // failure handler should map to 403
              } else if (err instanceof DxUnauthorizedException) {
                ctx.fail(new DxUnauthorizedException(err.getMessage())); // failure handler should map to 401
              } else {
                LOGGER.error("Error retrieving item with ID '{}': {}", itemId, err.getMessage());
                ctx.fail(new DxInternalServerErrorException(err.getMessage()));
              }
            });
  }

  private void handleGetItemWithAccess(RoutingContext routingContext) {
    String token = null;
    try {
      token = RoutingContextHelper.getTokenOrThrow(routingContext);
    } catch (Exception e) {
      LOGGER.warn("No token present or invalid token, may be anonymous access");
    }

    String itemId = routingContext.queryParams().get(ID);
    LOGGER.debug("Received GET request for item with ID '{}'", itemId);

    if (itemId == null || itemId.isBlank()) {
      routingContext.fail(new DxBadRequestException("Item ID is required"));
      return;
    }

    DxUser dxUser = null;
    String subId = null;
    List<String> roles = Collections.emptyList();
    List<String> scopes = Collections.emptyList();
    String did = null;

    if (token != null) {
      dxUser = RoutingContextHelper.fromPrincipal(routingContext);
      subId = dxUser.sub().toString();
      roles = dxUser.roles();
      scopes = AssetAccessScopes.fromJsonArray(dxUser.scopes());
      did = dxUser.did(); // default: from token (access-token case)
    }

    final DxUser finalDxUser = dxUser;
    final String finalSubId = subId;
    final List<String> finalRoles = roles;
    final List<String> finalScopes = scopes;
    final String finalToken = token;
    final String finalDid = did;

    Future<String> orgIdFuture =
        finalSubId == null || finalSubId.isBlank()
            ? Future.succeededFuture(null)
            : keycloakUserService
                .getUserById(UUID.fromString(finalSubId))
                .map(DxUser::organisationId);

    orgIdFuture
        .compose(
            organisationId -> {
              GetItemRequest request = new GetItemRequest(itemId, finalSubId);
              request.setRoles(finalRoles);
              request.setScopes(finalScopes);
              request.setToken(finalToken);
              request.setDid(finalDid);
              request.setOrganizationId(organisationId);

              boolean isDelegator =
                  Boolean.parseBoolean(routingContext.queryParams().get(IS_DELEGATOR));
              String didFromParam = routingContext.queryParams().get(DID);

              if (!isDelegator) {
                executeGetItem(request, routingContext);
                return Future.succeededFuture();
              }

              if (didFromParam == null || didFromParam.isBlank()) {
                routingContext.fail(
                    new DxBadRequestException("did is mandatory when isDelegator is true"));
                return Future.succeededFuture();
              }

              if (finalDxUser == null) {
                routingContext.fail(
                    new DxUnauthorizedException("Identity token required for delegator access"));
                return Future.succeededFuture();
              }

              return delegationService
                  // caller (token sub) is the delegate; did is the delegator
                  .checkItemAccess(didFromParam, finalSubId)
                  .onSuccess(
                      response -> {
                        JsonArray result = response.getJsonArray(RESULT);

                        if (result == null) {
                          routingContext.fail(
                              new DxForbiddenException("Invalid delegation response"));
                          return;
                        }

                        // "*" means all items allowed
                        if (!result.contains("*") && !result.contains(itemId)) {
                          routingContext.fail(
                              new DxForbiddenException("Delegator not authorized for this item"));
                          return;
                        }

                        request.setDid(didFromParam);
                        executeGetItem(request, routingContext);
                      })
                  .mapEmpty();
            })
        .onFailure(
            err -> {
              LOGGER.error("Failed to resolve organisation details", err);
              routingContext.fail(err);
            });
  }

  private void executeGetItem(GetItemRequest request, RoutingContext routingContext) {
    String itemId = routingContext.queryParams().get(ID);
    itemService
        .getItemWithAccessChecks(request)
        .onSuccess(
            responseModel -> {
              if (responseModel.getTotalHits() == 0) {
                LOGGER.error("Fail: Item not found");
                routingContext.fail(new DxNotFoundException("doc doesn't exist"));
              } else {
                LOGGER.debug("Item retrieved successfully for ID '{}'", itemId);
                ResponseBuilder.sendSuccessPreservingNulls(
                    routingContext,
                    "Success: Item fetched successfully",
                    responseModel.getResponse().getJsonArray(RESULTS),
                    responseModel.getPaginationInfo(),
                    this.urnGenerator);
              }
            })
        .onFailure(
            err -> {
              if (err instanceof DxForbiddenException) {
                routingContext.fail(err); // failure handler should map to 403
              } else {
                LOGGER.error("Error retrieving item with ID '{}': {}", itemId, err.getMessage());
                routingContext.fail(err);
              }
            });
  }

  private void handleDownloadScript(RoutingContext ctx) {
    LOGGER.debug("Handling script download request");

    String filename = ctx.request().getParam("filename");
    if (filename == null || filename.isBlank()) {
      LOGGER.error("Missing filename parameter");
      ctx.fail(new DxBadRequestException("Filename parameter is required"));
      return;
    }

    // Security: Only allow .py files and prevent directory traversal
    if (!filename.endsWith(".py")
        || filename.contains("..")
        || filename.contains("/")
        || filename.contains("\\")) {
      LOGGER.error("Invalid filename: {}", filename);
      ctx.fail(new DxBadRequestException("Invalid filename"));
      return;
    }

    Path filePath = Paths.get("generated_scripts", filename);

    if (!Files.exists(filePath)) {
      LOGGER.error("Script file not found: {}", filePath);
      ctx.fail(new DxNotFoundException("Script file not found"));
      return;
    }

    HttpServerResponse response = ctx.response();
    prepareScriptDownloadResponse(response, filename);

    response
        .sendFile(filePath.toString())
        .onSuccess(v -> LOGGER.info("Script file downloaded successfully: {}", filename))
        .onFailure(
            err -> {
              LOGGER.error("Error reading script file: {}", filename, err);
              ctx.fail(new DxInternalServerErrorException("Error reading script file"));
            });
  }

  private void prepareScriptDownloadResponse(HttpServerResponse response, String filename) {
    response
        .putHeader("Access-Control-Allow-Origin", "*")
        .putHeader("Access-Control-Allow-Headers", "Content-Type, Authorization")
        .putHeader("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS")
        .putHeader("Content-Type", "text/x-python")
        .putHeader("Content-Disposition", "attachment; filename=\"" + filename + "\"");
  }
}

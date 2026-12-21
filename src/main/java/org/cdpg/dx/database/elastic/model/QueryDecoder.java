package org.cdpg.dx.database.elastic.model;

import static org.cdpg.dx.aaa.common.Constants.ACTIVE;
import static org.cdpg.dx.aaa.common.Constants.ITEM_STATUS;
import static org.cdpg.dx.aaa.common.Constants.VERIFIED;
import static org.cdpg.dx.aaa.common.Constants.VERIFIED_API;
import static org.cdpg.dx.aaa.common.Constants.VERIFIED_SFTP;
import static org.cdpg.dx.database.elastic.util.Constants.*;

import io.vertx.core.json.JsonArray;
import java.util.*;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.cdpg.dx.aaa.common.ItemType;
import org.cdpg.dx.common.exception.DxBadRequestException;
import org.cdpg.dx.common.exception.DxEsException;
import org.cdpg.dx.database.elastic.util.AggregationType;
import org.cdpg.dx.database.elastic.util.QueryType;

public class QueryDecoder {
  private static final Logger LOGGER = LogManager.getLogger(QueryDecoder.class);

  /**
   * Apply default exclusion filters and access policy constraints
   * only for non-asset searches.
   *
   * Rules:
   * - For normal searches:
   *   - Add {@link AccessPolicyQueryDecorator} to enforce access policy rules.
   *   - Exclude DataBank and AiModel items with {@code dataUploadStatus = false}.
   *   - Exclude DataBank, AiModel, and Apps with {@code publishStatus = PENDING}.
   *
   * - For asset searches (searchType matching {@code MY_ASSETS_SEARCH_REGEX} i.e. "myAssetsAll_*"):
   *   - Skip these exclusions to allow owners to view all their assets
   *     regardless of upload or publish status.
   */

  public QueryModel getQueryModel(QueryDecoderRequestDTO request) {

    String searchType = request.getSearchType();
    boolean isValidQuery = false;

    if ("getParentObjectInfo".equalsIgnoreCase(searchType)) {
      LOGGER.info("getParentObjectInfo query");
      return buildGetParentObjectInfoQuery(request);
    }

    Map<FilterType, List<QueryModel>> queryMap = new HashMap<>();
    for (FilterType filterType : FilterType.values()) {
      queryMap.put(filterType, new ArrayList<>());
    }

    if (searchType != null && searchType.matches(SEARCH_CRITERIA_REGEX)) {
      LOGGER.debug("Info: searchCriteria block");
      try {
        expandItemTypeCriteria(request.getSearchCriteriaRequest());
        new SearchCriteriaQueryDecorator(queryMap, request.getSearchCriteriaRequest()).add();
        isValidQuery = true;
      } catch (DxEsException e) {
        LOGGER.error("SearchCriteriaQueryDecorator failed: {}", e.getMessage());
        throw e;
      } catch (Exception e) {
        LOGGER.error("Unexpected error in SearchCriteriaQueryDecorator: {}", e.getMessage());
        throw new DxEsException("Failed to process searchCriteria block");
      }
    }

    if (searchType != null && searchType.matches(TEXTSEARCH_REGEX)) {
      LOGGER.debug("Info: Text search block");
      try {
        new TextSearchQueryDecorator(queryMap, request.getTextSearchRequest()).add();
        isValidQuery = true;
      } catch (DxEsException e) {
        LOGGER.error("TextSearchQueryDecorator failed: {}", e.getMessage());
        throw e;
      } catch (Exception e) {
        LOGGER.error("Unexpected error in TextSearchQueryDecorator: {}", e.getMessage());
        throw new DxEsException("Failed to process text search block");
      }
    }

    if (!searchType.matches(PF_ASSETS_SEARCH_REGEX)
        && !searchType.matches(ORG_ASSETS_SEARCH_REGEX)) {
      try {
        new AccessPolicyQueryDecorator(queryMap, request.getAccessPolicyRequest()).add();
      } catch (DxEsException e) {
        LOGGER.error("AccessPolicyQueryDecorator failed: {}", e.getMessage());
        throw e;
      } catch (Exception e) {
        LOGGER.error("Unexpected error in AccessPolicyQueryDecorator: {}", e.getMessage());
        throw new DxEsException("Failed to process access policy block");
      }
    }

    // Exclude blocks only if NOT myAssetsAll search
    if (!searchType.matches(MY_ASSETS_SEARCH_REGEX)
        && !searchType.matches(PF_ASSETS_SEARCH_REGEX)
        && !searchType.matches(ORG_ASSETS_SEARCH_REGEX)) {
      QueryModel excludeDatabankFalse = buildUploadStatusExclusion(ItemType.DATA_BANK.typeValues());
      QueryModel excludeAiModelFalse = buildUploadStatusExclusion(ItemType.AI_MODEL.typeValues());
      QueryModel activePublishStatus = buildActivePublishStatusQuery(ItemType.allTypeValues());
      queryMap.get(FilterType.MUST_NOT).add(excludeDatabankFalse);
      queryMap.get(FilterType.MUST_NOT).add(excludeAiModelFalse);
      queryMap.get(FilterType.MUST).add(activePublishStatus);
    }

    if (searchType.matches(MY_ASSETS_SEARCH_REGEX)) {
      isValidQuery = true;
    }

    if (searchType.matches(PF_ASSETS_SEARCH_REGEX)) {
      isValidQuery = true;
    }

    if (searchType.matches(ORG_ASSETS_SEARCH_REGEX)) {
      LOGGER.debug("Info: Organisation assets search block;");
      isValidQuery = true;

      // Add organisationId filter by default
      QueryModel boolQuery = buildOrganisationFilter(request);
      queryMap.get(FilterType.MUST).add(boolQuery);
    }

    if (searchType.matches(RESPONSE_FILTER_REGEX)) {
      LOGGER.debug("Info: Response filter block");
      try {
        new ResponseFilterDecorator(queryMap, request.getResponseFilterRequest()).add();
        isValidQuery = true;
      } catch (DxEsException e) {
        LOGGER.error("ResponseFilterDecorator failed: {}", e.getMessage());
        throw e;
      } catch (Exception e) {
        LOGGER.error("Unexpected error in ResponseFilterDecorator: {}", e.getMessage());
        throw new DxEsException("Failed to process response filter block");
      }
    }


    if (!isValidQuery) {
      throw new DxEsException("Invalid search query");
    }

    QueryModel q = new QueryModel();
    q.setQueries(getBoolQuery(queryMap));

    //Setting source field
    for (QueryModel qm : queryMap.get(FilterType.INCLUDES)) {
      if (qm.getIncludeFields() != null) {
        q.setIncludeFields(qm.getIncludeFields());
      }
    }

    // Optional pagination support
    if (request.getSize() != null) {
      int size = request.getSize();
      q.setLimit(String.valueOf(size));
      if (request.getPage() != null) {
        int offset = (request.getPage() - 1) * size;
        q.setOffset(String.valueOf(offset));
      }
      return q;
    }
    return q;
  }

  private static QueryModel buildOrganisationFilter(QueryDecoderRequestDTO request) {

    // --- must: organisationId ---
    Map<String, Object> matchParams = new HashMap<>();
    matchParams.put(FIELD, ORGANIZATION_ID_KEYWORD);
    matchParams.put(VALUE, request.getOrganisationId());

    QueryModel orgMatchQuery = new QueryModel(QueryType.MATCH, matchParams);

    QueryModel boolQuery = new QueryModel(QueryType.BOOL);
    List<QueryModel> mustQueries = new ArrayList<>();
    mustQueries.add(orgMatchQuery);

    // --- must: hierarchyNodeId in subtree (dept_admin callers only) ---
    // Items with no hierarchyNodeId are intentionally never matched -- same
    // policy as getItemIdOrgIdNodeIdsQueryModel.
    if (request.getHierarchyNodeIds() != null) {
      Map<String, Object> termsParams = new HashMap<>();
      termsParams.put(FIELD, "hierarchyNodeId" + KEYWORD_KEY);
      termsParams.put(VALUE, new JsonArray(request.getHierarchyNodeIds()));
      mustQueries.add(new QueryModel(QueryType.TERMS, termsParams));
    }
    boolQuery.setMustQueries(mustQueries);

    // --- must_not: ownerId == sub (only when filter_myassets=true) ---
    if (request.isFilterMyAssets()) {
      String sub = request.getAccessPolicyRequest().getSub();

      if (sub != null && !sub.isBlank()) {
        Map<String, Object> excludeOwnerParams = new HashMap<>();
        excludeOwnerParams.put(FIELD, OWNER_USER_ID_KEYWORD);
        excludeOwnerParams.put(VALUE, sub);

        QueryModel excludeOwnerQuery =
            new QueryModel(QueryType.MATCH, excludeOwnerParams);

        List<QueryModel> mustNotQueries = new ArrayList<>();
        mustNotQueries.add(excludeOwnerQuery);
        boolQuery.setMustNotQueries(mustNotQueries);
      }
    }

    return boolQuery;
  }

  public QueryModel getOrganisationAssetsQuery(QueryDecoderRequestDTO request) {
    LOGGER.debug("getOrganisationAssetsQuery - {}", request);

    // Add organisationId filter by default
    QueryModel boolQuery = buildOrganisationFilter(request);

    // Add publishStatus filter if present in request
    if (request.getPublishStatus() != null && !request.getPublishStatus().isEmpty()) {
      Map<String, Object> statusParams = new HashMap<>();
      statusParams.put(FIELD, "publishStatus.keyword");
      statusParams.put(VALUE, request.getPublishStatus());

      QueryModel statusQuery = new QueryModel(QueryType.MATCH, statusParams);
      boolQuery.addMustQuery(statusQuery);
    }

    QueryModel q = new QueryModel();
    q.setQueries(boolQuery);

    // Pagination support
    if (request.getSize() != null) {
      int size = request.getSize();
      q.setLimit(String.valueOf(size));
      if (request.getPage() != null) {
        int offset = (request.getPage() - 1) * size;
        q.setOffset(String.valueOf(offset));
      }
    }

    return q;
  }

  public QueryModel getPlatformAssetsQuery(QueryDecoderRequestDTO request) {
    LOGGER.debug("getPlatformAssetsQuery - {}", request);

    Map<String, Object> termsParams = new HashMap<>();
    termsParams.put(FIELD, TYPE_KEYWORD);
    termsParams.put(VALUE, ItemType.allTypeValues());

    QueryModel termsQuery = new QueryModel(QueryType.TERMS, termsParams);

    // Create the bool query with the match query in the must clause
    QueryModel boolQuery = new QueryModel();
    boolQuery.setQueryType(QueryType.BOOL);
    List<QueryModel> mustQueries = new ArrayList<>();
    mustQueries.add(termsQuery);

    // Add publishStatus filter if present in request
    if (request.getPublishStatus() != null && !request.getPublishStatus().isEmpty()) {
      Map<String, Object> statusParams = new HashMap<>();
      statusParams.put(FIELD, "publishStatus.keyword");
      statusParams.put(VALUE, request.getPublishStatus());

      QueryModel statusQuery = new QueryModel(QueryType.MATCH, statusParams);
      mustQueries.add(statusQuery);
    }

    boolQuery.setMustQueries(mustQueries);

    QueryModel q = new QueryModel();
    q.setQueries(boolQuery);

    // Pagination support
    if (request.getSize() != null) {
      int size = request.getSize();
      q.setLimit(String.valueOf(size));
      if (request.getPage() != null) {
        int offset = (request.getPage() - 1) * size;
        q.setOffset(String.valueOf(offset));
      }
    }

    return q;
  }

  public QueryModel listMultipleItemTypesQuery(QueryDecoderRequestDTO request) {
    LOGGER.debug("listMultipleItemTypesQuery - {}", request);

    Map<FilterType, List<QueryModel>> queryMap = new HashMap<>();
    for (FilterType filterType : FilterType.values()) {
      queryMap.put(filterType, new ArrayList<>());
    }

    try {
      new AccessPolicyQueryDecorator(queryMap, request.getAccessPolicyRequest()).add();
      expandItemTypeCriteria(request.getSearchCriteriaRequest());
      new SearchCriteriaQueryDecorator(queryMap, request.getSearchCriteriaRequest()).add();
      new InstanceFilterQueryDecorator(queryMap, request.getInstanceFilterRequest()).add();
    } catch (DxEsException ex) {
      LOGGER.error("Failed while creating ES query: {}", ex.getMessage(), ex);
      throw new DxBadRequestException(ex.getMessage(), ex);
    }

    QueryModel excludeDatabankFalse = buildUploadStatusExclusion(ItemType.DATA_BANK.typeValues());
    QueryModel excludeAiModelFalse = buildUploadStatusExclusion(ItemType.AI_MODEL.typeValues());
    QueryModel activePublishStatus = buildActivePublishStatusQuery(ItemType.allTypeValues());
    queryMap.get(FilterType.MUST_NOT).add(excludeDatabankFalse);
    queryMap.get(FilterType.MUST_NOT).add(excludeAiModelFalse);
    queryMap.get(FilterType.MUST).add(activePublishStatus);

    QueryModel finalQuery = new QueryModel();
    finalQuery.setQueries(getBoolQuery(queryMap));

    List<String> filters = request.getFilter();
    int size =
        request.getSize() != null
            ? request.getSize()
            : FILTER_PAGINATION_SIZE - (request.getPage() != null ? request.getPage() : 1);
    List<QueryModel> aggs = new ArrayList<>();

    if (filters != null) {
      for (String filter : filters) {
        String aggField = filter.equals(RESOURCE_SVR_URL) ? filter : filter + KEYWORD_KEY;
        Map<String, Object> aggParams = Map.of(FIELD, aggField, SIZE_KEY, size);

        QueryModel agg = new QueryModel();
        agg.setAggregationType(AggregationType.TERMS);
        agg.setAggregationName(filter);
        agg.setAggregationParameters(aggParams);
        aggs.add(agg);
      }
      finalQuery.setAggregations(aggs);
    }

    if (request.getPage() != null) {
      finalQuery.setLimit(String.valueOf(size));
    }

    return finalQuery;
  }

  /**
   * Widens term filters on the item type to every accepted prefix, e.g. a filter on adex:DataBank
   * also returns iudx:DataBank items when both prefixes are configured.
   */
  private static void expandItemTypeCriteria(SearchCriteriaRequestDTO searchCriteriaRequest) {
    if (searchCriteriaRequest == null || searchCriteriaRequest.getSearchCriteria() == null) {
      return;
    }
    for (SearchCriteriaDTO criterion : searchCriteriaRequest.getSearchCriteria()) {
      boolean isTypeField =
          TYPE_KEY.equals(criterion.getField()) || TYPE_KEYWORD.equals(criterion.getField());
      boolean isTermSearch =
          criterion.getSearchType() == null || TERM.equals(criterion.getSearchType());
      if (isTypeField && isTermSearch && criterion.getValues() != null) {
        criterion.setValues(ItemType.withAliases(criterion.getValues()));
      }
    }
  }

  private QueryModel buildUploadStatusExclusion(List<String> itemTypes) {
    return new QueryModel(QueryType.BOOL)
        .setMustQueries(
            List.of(
                new QueryModel(QueryType.TERMS)
                    .setQueryParameters(
                        Map.of(
                            FIELD, TYPE_KEYWORD,
                            VALUE, itemTypes)),
                new QueryModel(QueryType.TERM)
                    .setQueryParameters(Map.of(FIELD, DATA_UPLOAD_STATUS, VALUE, false))));
  }

  private QueryModel buildActivePublishStatusQuery(List<String> itemTypes) {

    QueryModel verifiedStatuses = new QueryModel(QueryType.BOOL);
    verifiedStatuses.setShouldQueries(
        List.of(
            new QueryModel(QueryType.TERM)
                .setQueryParameters(Map.of(FIELD, ITEM_STATUS + KEYWORD_KEY, VALUE, VERIFIED)),
            new QueryModel(QueryType.TERM)
                .setQueryParameters(Map.of(FIELD, ITEM_STATUS + KEYWORD_KEY, VALUE, VERIFIED_SFTP)),
            new QueryModel(QueryType.TERM)
                .setQueryParameters(
                    Map.of(FIELD, ITEM_STATUS + KEYWORD_KEY, VALUE, VERIFIED_API))));
    verifiedStatuses.setMinimumShouldMatch(String.valueOf(1));

    return new QueryModel(QueryType.BOOL)
        .setMustQueries(
            List.of(
                new QueryModel(QueryType.TERMS)
                    .setQueryParameters(Map.of(FIELD, TYPE_KEYWORD, VALUE, itemTypes)),
                new QueryModel(QueryType.TERM)
                    .setQueryParameters(Map.of(FIELD, PUBLISH_STATUS + KEYWORD_KEY, VALUE, ACTIVE)),
                verifiedStatuses));
  }

  /**
   * The items among {@code ids} that are in the catalogue. With {@code activeOnly}, only those
   * that are active, by the same rule the public search applies: published (publishStatus
   * ACTIVE), verified (itemStatus VERIFIED, VERIFIED-SFTP or VERIFIED-API) and, for DataBank and
   * AiModel items, with their data uploaded. Only each hit's {@code id} is returned.
   */
  public QueryModel getItemsAmongIdsQuery(List<String> ids, boolean activeOnly) {
    // QueryModel TERMS takes a JsonArray (a raw List fails its String cast)
    QueryModel idsQuery =
        new QueryModel(QueryType.TERMS)
            .setQueryParameters(Map.of(FIELD, ID_KEYWORD, VALUE, new JsonArray(ids)));

    QueryModel boolQuery = new QueryModel(QueryType.BOOL);
    if (activeOnly) {
      boolQuery.setMustQueries(
          List.of(idsQuery, buildActivePublishStatusQuery(ItemType.allTypeValues())));
      boolQuery.setMustNotQueries(
          List.of(
              buildUploadStatusExclusion(ItemType.DATA_BANK.typeValues()),
              buildUploadStatusExclusion(ItemType.AI_MODEL.typeValues())));
    } else {
      boolQuery.setMustQueries(List.of(idsQuery));
    }

    QueryModel query = new QueryModel();
    query.setQueries(boolQuery);
    query.setIncludeFields(List.of(ID));
    query.setLimit(String.valueOf(ids.size()));
    return query;
  }

  private QueryModel buildGetParentObjectInfoQuery(QueryDecoderRequestDTO request) {
    String id = request.getId();
    String[] fields = {
      "type",
      "provider",
      "ownerUserId",
      "resourceGroup",
      "name",
      "organizationId",
      "shortDescription",
      "resourceServer",
      "resourceServerRegURL",
      "cos",
      "cos_admin"
    };
    List<QueryModel> mustQueries =
        List.of(
            new QueryModel(QueryType.TERM)
                .setQueryParameters(Map.of(FIELD, ID_KEYWORD, VALUE, id)));
    QueryModel boolQuery = new QueryModel(QueryType.BOOL);
    boolQuery.setMustQueries(mustQueries);
    boolQuery.setIncludeFields(Arrays.asList(fields));
    return boolQuery;
  }

  public QueryModel buildGetItemWithNameExistsQuery(String type, String name) {
    // every accepted prefix of a type shares one namespace, so match any of them
    List<QueryModel> typeAliasQueries = new ArrayList<>();
    for (Object alias : ItemType.withAliases(List.of(type))) {
      typeAliasQueries.add(
          new QueryModel(QueryType.MATCH).setQueryParameters(Map.of(FIELD, TYPE_KEY, VALUE, alias)));
    }
    QueryModel typeMatchQuery = new QueryModel(QueryType.BOOL);
    typeMatchQuery.setShouldQueries(typeAliasQueries);
    typeMatchQuery.setMinimumShouldMatch(String.valueOf(1));
    QueryModel nameMatchQuery = new QueryModel(QueryType.MATCH);
    nameMatchQuery.setQueryParameters(Map.of(FIELD, NAME + KEYWORD_KEY, VALUE, name));

    QueryModel boolQuery = new QueryModel(QueryType.BOOL);
    boolQuery.setMustQueries(List.of(typeMatchQuery, nameMatchQuery));
    return boolQuery;
  }

  public QueryModel getItemIdOrgIdQueryModel(String id, String orgId) {
        List<QueryModel> filterQueries = buildIdTermQuery(id);

        if (!orgId.isBlank()) {
          LOGGER.debug("getItemIdOrgIdQueryModel - orgId: {}", orgId);
            QueryModel ordIdTermQuery = new QueryModel(QueryType.TERM);
            ordIdTermQuery.setQueryParameters(Map.of(FIELD, ORGANIZATION_ID_KEYWORD, VALUE, orgId));
            filterQueries.add(ordIdTermQuery);
        }

        return buildBooleanQuery(filterQueries);
    }

  /**
   * Like {@link #getItemIdOrgIdQueryModel(String, String)}, but additionally
   * restricts the match to a dept_admin's own department subtree -- used
   * instead of the plain org-id variant when the caller is a dept_admin
   * rather than the org_admin. {@code nodeIds} must be the dept_admin's
   * administered department plus all of its descendants (inclusive);
   * items with no hierarchyNodeId set are intentionally never matched here,
   * since an unassigned item remains a root-admin-only concern.
   */
  public QueryModel getItemIdOrgIdNodeIdsQueryModel(String id, String orgId, List<String> nodeIds) {
    List<QueryModel> filterQueries = buildIdTermQuery(id);

    if (orgId != null && !orgId.isBlank()) {
      QueryModel orgIdTermQuery = new QueryModel(QueryType.TERM);
      orgIdTermQuery.setQueryParameters(Map.of(FIELD, ORGANIZATION_ID_KEYWORD, VALUE, orgId));
      filterQueries.add(orgIdTermQuery);
    }

    // "hierarchyNodeId" has no shared Constants entry (unlike ORGANIZATION_ID_KEYWORD) --
    // literal field name + the shared KEYWORD_KEY suffix, same convention used
    // for NAME/ITEM_STATUS/PUBLISH_STATUS above.
    Map<String, Object> termsParams = new HashMap<>();
    termsParams.put(FIELD, "hierarchyNodeId" + KEYWORD_KEY);
    // QueryModel TERMS takes a JsonArray (a raw List fails its String cast when built locally)
    termsParams.put(VALUE, new JsonArray(nodeIds));
    filterQueries.add(new QueryModel(QueryType.TERMS, termsParams));

    return buildBooleanQuery(filterQueries);
  }

  /**
   * Items of the organisation owned by any of the given departments, for counting. Items with no
   * hierarchyNodeId (owned by the organisation itself) never match.
   */
  public QueryModel getItemsInDepartmentsQuery(String orgId, List<String> nodeIds) {
    QueryModel boolQuery =
        new QueryModel(QueryType.BOOL)
            .setMustQueries(
                List.of(
                    new QueryModel(QueryType.TERM)
                        .setQueryParameters(
                            Map.of(FIELD, ORGANIZATION_ID_KEYWORD, VALUE, orgId)),
                    // QueryModel TERMS takes a JsonArray (a raw List fails its String cast)
                    new QueryModel(QueryType.TERMS)
                        .setQueryParameters(
                            Map.of(
                                FIELD,
                                "hierarchyNodeId" + KEYWORD_KEY,
                                VALUE,
                                new JsonArray(nodeIds)))));
    QueryModel query = new QueryModel();
    query.setQueries(boolQuery);
    return query;
  }

  public QueryModel getItemIdOwnerIdQueryModel(String itemId, String ownerId) {
    List<QueryModel> filterQueries = buildIdTermQuery(itemId);

    if (ownerId != null && !ownerId.isBlank()) {
      LOGGER.debug("getItemIdOwnerIdQueryModel - ownerId: {}", ownerId);
      QueryModel ownerIdTermQuery = new QueryModel(QueryType.TERM);
      ownerIdTermQuery.setQueryParameters(Map.of(FIELD, PROVIDER_USER_ID + KEYWORD_KEY, VALUE, ownerId));
      filterQueries.add(ownerIdTermQuery);
    }

    return buildBooleanQuery(filterQueries);
  }


  public QueryModel getItemIdQueryModel(String id) {
        return buildBooleanQuery(buildIdTermQuery(id));
    }

    private List<QueryModel> buildIdTermQuery(String id) {
        QueryModel idTermQuery = new QueryModel(QueryType.TERM);
        idTermQuery.setQueryParameters(Map.of(FIELD, ID_KEYWORD, VALUE, id));
        List<QueryModel> filterQueries = new ArrayList<>();
        filterQueries.add(idTermQuery);
        return filterQueries;
    }

    private QueryModel buildBooleanQuery(List<QueryModel> filterQueries) {
        QueryModel boolQuery = new QueryModel(QueryType.BOOL);
        boolQuery.setMustQueries(filterQueries);

        QueryModel query = new QueryModel();
        query.setQueries(boolQuery);
        return query;
    }

  private QueryModel getBoolQuery(Map<FilterType, List<QueryModel>> filterQueries) {
    QueryModel boolQuery = new QueryModel(QueryType.BOOL);
    for (Map.Entry<FilterType, List<QueryModel>> entry : filterQueries.entrySet()) {
      switch (entry.getKey()) {
        case MUST -> boolQuery.setMustQueries(entry.getValue());
        case FILTER -> boolQuery.setFilterQueries(entry.getValue());
        case MUST_NOT -> boolQuery.setMustNotQueries(entry.getValue());
        case SHOULD -> boolQuery.setShouldQueries(entry.getValue());
      }
    }
    return boolQuery;
  }

  public QueryModel ownerShipTransferQuery(String oldOwnerId, String newOwnerId,String organizationId) {
    QueryModel updateByQueryModel = new QueryModel();

    QueryModel boolQuery = new QueryModel();
    boolQuery.setQueryType(QueryType.BOOL);

    List<QueryModel> mustQueries = new ArrayList<>();

    QueryModel ownerUserIdQuery = new QueryModel();
    ownerUserIdQuery.setQueryType(QueryType.TERM);
    ownerUserIdQuery.setQueryParameters(Map.of(FIELD, OWNER_USER_ID_KEYWORD,VALUE, oldOwnerId));

    QueryModel orgIdQuery = new QueryModel();
    orgIdQuery.setQueryType(QueryType.TERM);
    orgIdQuery.setQueryParameters(Map.of(FIELD, ORGANIZATION_ID_KEYWORD,VALUE, organizationId));

    mustQueries.add(ownerUserIdQuery);
    mustQueries.add(orgIdQuery);

    boolQuery.setMustQueries(mustQueries);

    boolQuery.setScriptSource("ctx._source.ownerUserId = params.newOwner");
    boolQuery.setScriptLanguage("painless");

    Map<String, Object> scriptParams = new HashMap<>();
    scriptParams.put("newOwner", newOwnerId);
    boolQuery.setScriptParams(scriptParams);

    updateByQueryModel.setQueries(boolQuery);

    return updateByQueryModel;

  }

  public QueryModel setCountAggregations() {
    QueryModel agg = new QueryModel();
    agg.setAggregationType(AggregationType.TERMS);
    agg.setAggregationName(RESULTS);
    Map<String, Object> aggParams = Map.of(FIELD, TYPE_KEYWORD);
    agg.setAggregationParameters(aggParams);
    return agg;
  }
}

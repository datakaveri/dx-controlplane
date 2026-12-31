package org.cdpg.dx.database.elastic.model;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch._types.query_dsl.TermsQuery;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * A dept_admin's item patch is narrowed to their departments with a TERMS query on
 * hierarchyNodeId. QueryModel's TERMS conversion only accepts a JsonArray (or a single String), so
 * building it from a raw List used to fail with a ClassCastException and a 500.
 */
class QueryDecoderDeptScopeTest {

  private static final String ITEM_ID = "6b409cc3-7b26-466f-85fd-90b9b25f7f51";
  private static final String ORG_ID = "93d2dece-1f14-4bfe-888e-0c1cc4898be7";

  @Test
  void itemIdOrgIdNodeIdsQueryConvertsWithSeveralDepartments() {
    List<String> nodeIds =
        List.of("8b76599a-3f4f-401c-945d-5d60609619c2", "299eb56a-d3f6-4561-a497-9cbbf9363570");

    Query query =
        new QueryDecoder()
            .getItemIdOrgIdNodeIdsQueryModel(ITEM_ID, ORG_ID, nodeIds)
            .getQueries()
            .toElasticsearchQuery();

    TermsQuery terms = hierarchyNodeTerms(query);
    assertThat(terms.terms().value().stream().map(FieldValue::stringValue))
        .containsExactlyElementsOf(nodeIds);
  }

  @Test
  void itemIdOrgIdNodeIdsQueryConvertsWithOneDepartment() {
    List<String> nodeIds = List.of("8b76599a-3f4f-401c-945d-5d60609619c2");

    Query query =
        new QueryDecoder()
            .getItemIdOrgIdNodeIdsQueryModel(ITEM_ID, ORG_ID, nodeIds)
            .getQueries()
            .toElasticsearchQuery();

    assertThat(hierarchyNodeTerms(query).terms().value().stream().map(FieldValue::stringValue))
        .containsExactlyElementsOf(nodeIds);
  }

  private static TermsQuery hierarchyNodeTerms(Query query) {
    assertThat(query.isBool()).isTrue();
    List<Query> clauses =
        query.bool().must().isEmpty() ? query.bool().filter() : query.bool().must();
    return clauses.stream()
        .filter(Query::isTerms)
        .map(Query::terms)
        .filter(t -> "hierarchyNodeId.keyword".equals(t.field()))
        .findFirst()
        .orElseThrow(() -> new AssertionError("no TERMS clause on hierarchyNodeId: " + query));
  }
}

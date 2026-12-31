package org.cdpg.dx.database.elastic.model;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import co.elastic.clients.elasticsearch._types.query_dsl.TermsQuery;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The share listings' itemActive filter asks Elasticsearch which of the shared items are in the
 * catalogue, and which of those are active.
 */
class QueryDecoderActiveItemsTest {

  private static final List<String> IDS =
      List.of("6b409cc3-7b26-466f-85fd-90b9b25f7f51", "93d2dece-1f14-4bfe-888e-0c1cc4898be7");

  @Test
  void activeItemsQueryConvertsAndCarriesTheIds() {
    // Round-trip through JSON as the ElasticsearchService event-bus proxy does: the item-type
    // TERMS clause shared with the catalogue search carries a raw List, which only converts once
    // serialized to a JsonArray.
    QueryModel model =
        new QueryModel(new QueryDecoder().getItemsAmongIdsQuery(IDS, true).toJson());

    Query query = model.getQueries().toElasticsearchQuery();

    assertThat(query.isBool()).isTrue();
    assertThat(idTerms(query)).containsExactlyElementsOf(IDS);

    // publishStatus / itemStatus checks in must, dataUploadStatus exclusions in must_not
    assertThat(query.bool().must()).hasSize(2);
    assertThat(query.bool().mustNot()).hasSize(2);

    assertThat(model.getIncludeFields()).containsExactly("id");
    assertThat(model.getLimit()).isEqualTo(String.valueOf(IDS.size()));
  }

  @Test
  void itemsQueryWithoutActiveOnlyMatchesOnIdsAlone() {
    QueryModel model = new QueryModel(new QueryDecoder().getItemsAmongIdsQuery(IDS, false).toJson());

    Query query = model.getQueries().toElasticsearchQuery();

    assertThat(idTerms(query)).containsExactlyElementsOf(IDS);
    assertThat(query.bool().must()).hasSize(1);
    assertThat(query.bool().mustNot()).isEmpty();
    assertThat(model.getIncludeFields()).containsExactly("id");
  }

  private static List<String> idTerms(Query query) {
    assertThat(query.isBool()).isTrue();
    TermsQuery ids =
        query.bool().must().stream()
            .filter(Query::isTerms)
            .map(Query::terms)
            .filter(t -> "id.keyword".equals(t.field()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("no TERMS clause on id: " + query));
    return ids.terms().value().stream().map(FieldValue::stringValue).toList();
  }
}

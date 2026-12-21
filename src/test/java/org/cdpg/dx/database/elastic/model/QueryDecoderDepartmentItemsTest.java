package org.cdpg.dx.database.elastic.model;

import static org.assertj.core.api.Assertions.assertThat;

import co.elastic.clients.elasticsearch._types.FieldValue;
import co.elastic.clients.elasticsearch._types.query_dsl.Query;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Deleting a department first counts the catalogue items it or its sub-departments own. */
class QueryDecoderDepartmentItemsTest {

  private static final String ORG = "3fa85f64-5717-4562-b3fc-2c963f66afa6";
  private static final List<String> DEPARTMENTS =
      List.of("3e2a9f7c-5b3d-4c4a-9f0e-9d8c7b6a5f4e", "4f3b0a8d-6c4e-4d5b-8a1f-0e9d8c7b6a5f");

  private static Query convert(QueryModel model) {
    return model.getQueries().toElasticsearchQuery();
  }

  private static void assertMatchesOrgAndDepartments(Query query) {
    assertThat(query.isBool()).isTrue();
    assertThat(query.bool().must()).hasSize(2);
    Query org = query.bool().must().stream().filter(Query::isTerm).findFirst().orElseThrow();
    assertThat(org.term().field()).isEqualTo("organizationId.keyword");
    assertThat(org.term().value().stringValue()).isEqualTo(ORG);
    Query departments =
        query.bool().must().stream().filter(Query::isTerms).findFirst().orElseThrow();
    assertThat(departments.terms().field()).isEqualTo("hierarchyNodeId.keyword");
    assertThat(departments.terms().terms().value())
        .extracting(FieldValue::stringValue)
        .containsExactlyElementsOf(DEPARTMENTS);
  }

  @Test
  void matchesItemsOfTheOrganisationInAnyOfTheDepartments() {
    assertMatchesOrgAndDepartments(
        convert(new QueryDecoder().getItemsInDepartmentsQuery(ORG, DEPARTMENTS)));
  }

  @Test
  void survivesTheEventBusRoundTrip() {
    QueryModel sent = new QueryDecoder().getItemsInDepartmentsQuery(ORG, DEPARTMENTS);

    assertMatchesOrgAndDepartments(convert(new QueryModel(sent.toJson())));
  }
}

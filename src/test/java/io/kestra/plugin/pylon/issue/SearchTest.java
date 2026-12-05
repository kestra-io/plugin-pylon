package io.kestra.plugin.pylon.issue;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.common.FetchType;
import io.kestra.core.runners.RunContextFactory;
import io.kestra.core.serializers.FileSerde;
import io.kestra.core.serializers.JacksonMapper;
import io.kestra.core.utils.IdUtils;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.matching;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.notContaining;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.notNullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

@KestraTest
@WireMockTest
class SearchTest {
    private static final String SEARCH_PATH = "/issues/search";

    @Inject
    private RunContextFactory runContextFactory;

    private Search.SearchBuilder<?, ?> task(WireMockRuntimeInfo wireMockRuntimeInfo) {
        return Search.builder()
            .id(IdUtils.create())
            .type(Search.class.getName())
            .baseUrl(Property.ofValue(wireMockRuntimeInfo.getHttpBaseUrl()))
            .apiToken(Property.ofValue("test-token"));
    }

    @Test
    void sendsRenderedFilterSearchTextSortAndLimit(WireMockRuntimeInfo wireMockRuntimeInfo) throws Exception {
        stubFor(post(urlPathEqualTo(SEARCH_PATH))
            .withRequestBody(equalToJson("""
                {
                  "filter": {
                    "operator": "and",
                    "subfilters": [
                      {"field": "account_id", "operator": "equals", "value": "acct-1"},
                      {"field": "number", "operator": "not_in", "values": ["42"]}
                    ]
                  },
                  "search_text": "invoice",
                  "sort": [{"field": "created_at", "order": "asc"}],
                  "limit": 50
                }
                """))
            .willReturn(okJson("""
                {
                  "data": [{"id": "issue-1", "number": 7, "title": "Same account"}],
                  "request_id": "req-1"
                }
                """)));

        // Templated values nested inside subfilters must be rendered before they are sent. A `filter` map
        // written in flow YAML is held as a JSON expression (Property.ofValue would skip rendering), so build
        // it the same way here.
        Property<Map<String, Object>> filter = Property.ofExpression("""
            {
              "operator": "and",
              "subfilters": [
                {"field": "account_id", "operator": "equals", "value": "{{ accountId }}"},
                {"field": "number", "operator": "not_in", "values": ["{{ issueNumber }}"]}
              ]
            }
            """);

        var output = task(wireMockRuntimeInfo)
            .filter(filter)
            .searchText(Property.ofValue("invoice"))
            .sortBy(Property.ofValue(Search.SortField.CREATED_AT))
            .sortOrder(Property.ofValue(Search.SortOrder.ASC))
            .limit(Property.ofValue(50))
            .fetchType(Property.ofValue(FetchType.FETCH))
            .build()
            .run(runContextFactory.of(Map.of("accountId", "acct-1", "issueNumber", 42)));

        assertThat(output.getRows(), hasSize(1));
        assertThat(output.getSize(), is(1L));
        assertThat(output.getRows().getFirst().get("title"), is("Same account"));
    }

    @Test
    void documentedYamlExampleSendsTheExpectedRequest(WireMockRuntimeInfo wireMockRuntimeInfo) throws Exception {
        stubFor(post(urlPathEqualTo(SEARCH_PATH))
            .withRequestBody(equalToJson("""
                {
                  "filter": {
                    "operator": "and",
                    "subfilters": [
                      {"field": "account_id", "operator": "equals", "value": "acct-1"},
                      {"field": "created_at", "operator": "time_is_after", "value": "${json-unit.any-string}"},
                      {"field": "number", "operator": "not_in", "values": ["42"]}
                    ]
                  },
                  "sort": [{"field": "created_at", "order": "desc"}],
                  "limit": 100
                }
                """))
            .willReturn(okJson("""
                {"data": [{"id": "issue-7"}], "request_id": "req-1"}
                """)));

        // The task block of the first @Example, parsed the way Kestra parses a flow.
        var task = JacksonMapper.ofYaml().readValue("""
            id: search_issues
            type: io.kestra.plugin.pylon.issue.Search
            apiToken: test-token
            baseUrl: "%s"
            filter:
              operator: and
              subfilters:
                - field: account_id
                  operator: equals
                  value: "{{ inputs.account_id }}"
                - field: created_at
                  operator: time_is_after
                  value: "{{ now() | dateAdd(-60, 'DAYS') }}"
                - field: number
                  operator: not_in
                  values:
                    - "{{ inputs.issue_number }}"
            sortBy: CREATED_AT
            sortOrder: DESC
            fetchType: FETCH
            """.formatted(wireMockRuntimeInfo.getHttpBaseUrl()), Search.class);

        var output = task.run(runContextFactory.of(Map.of("inputs", Map.of("account_id", "acct-1", "issue_number", 42))));

        assertThat(output.getSize(), is(1L));
        verify(1, postRequestedFor(urlPathEqualTo(SEARCH_PATH))
            .withRequestBody(matchingJsonPath("$.filter.subfilters[1].value", matching("\\d{4}-\\d{2}-\\d{2}T.*"))));
    }

    @Test
    void sendsOnlyTheLimitWhenNothingElseIsSet(WireMockRuntimeInfo wireMockRuntimeInfo) throws Exception {
        stubFor(post(urlPathEqualTo(SEARCH_PATH))
            .withRequestBody(equalToJson("""
                {"limit": 100}
                """))
            .willReturn(okJson("""
                {"data": [], "request_id": "req-1"}
                """)));

        // sortOrder alone must not produce a `sort` entry: Pylon requires `field` in every sort item.
        var output = task(wireMockRuntimeInfo)
            .sortOrder(Property.ofValue(Search.SortOrder.ASC))
            .searchText(Property.ofValue("   "))
            .fetchType(Property.ofValue(FetchType.FETCH))
            .build()
            .run(runContextFactory.of(Map.of()));

        assertThat(output.getSize(), is(0L));
    }

    @Test
    void followsTheCursorInTheBodyAndResendsTheSameFilterAndSort(WireMockRuntimeInfo wireMockRuntimeInfo) throws Exception {
        stubFor(post(urlPathEqualTo(SEARCH_PATH))
            .withRequestBody(notContaining("\"cursor\""))
            .willReturn(okJson("""
                {
                  "data": [{"id": "issue-1"}],
                  "pagination": {"cursor": "page-2", "has_next_page": true},
                  "request_id": "req-1"
                }
                """)));

        stubFor(post(urlPathEqualTo(SEARCH_PATH))
            .withRequestBody(matchingJsonPath("$.cursor", equalTo("page-2")))
            .willReturn(okJson("""
                {
                  "data": [{"id": "issue-2"}, {"id": "issue-3"}],
                  "pagination": {"cursor": "page-3", "has_next_page": false},
                  "request_id": "req-2"
                }
                """)));

        var output = task(wireMockRuntimeInfo)
            .filter(Property.ofValue(Map.of("field", "state", "operator", "equals", "value", "new")))
            .sortBy(Property.ofValue(Search.SortField.UPDATED_AT))
            .fetchType(Property.ofValue(FetchType.FETCH))
            .build()
            .run(runContextFactory.of(Map.of()));

        assertThat(output.getRows(), hasSize(3));
        assertThat(output.getSize(), is(3L));

        verify(2, postRequestedFor(urlPathEqualTo(SEARCH_PATH))
            .withRequestBody(matchingJsonPath("$.filter.field", equalTo("state")))
            .withRequestBody(matchingJsonPath("$.sort[0].field", equalTo("updated_at")))
            .withRequestBody(matchingJsonPath("$.sort[0].order", equalTo("desc"))));
    }

    @Test
    void fetchOneReadsOnlyTheFirstPage(WireMockRuntimeInfo wireMockRuntimeInfo) throws Exception {
        stubFor(post(urlPathEqualTo(SEARCH_PATH)).willReturn(okJson("""
            {
              "data": [{"id": "issue-1", "title": "First"}, {"id": "issue-2", "title": "Second"}],
              "pagination": {"cursor": "page-2", "has_next_page": true},
              "request_id": "req-1"
            }
            """)));

        var output = task(wireMockRuntimeInfo).fetchType(Property.ofValue(FetchType.FETCH_ONE)).build()
            .run(runContextFactory.of(Map.of()));

        assertThat(output.getRow().get("title"), is("First"));
        assertThat(output.getSize(), is(1L));
        verify(1, postRequestedFor(urlPathEqualTo(SEARCH_PATH)));
    }

    @Test
    void storeStreamsRowsToInternalStorage(WireMockRuntimeInfo wireMockRuntimeInfo) throws Exception {
        stubFor(post(urlPathEqualTo(SEARCH_PATH)).willReturn(okJson("""
            {"data": [{"id": "issue-1"}, {"id": "issue-2"}], "request_id": "req-1"}
            """)));

        var runContext = runContextFactory.of(Map.of());
        var output = task(wireMockRuntimeInfo).build().run(runContext);

        assertThat(output.getUri(), notNullValue());
        assertThat(output.getSize(), is(2L));

        java.util.List<Map> rows;
        try (var inputStream = runContext.storage().getFile(output.getUri());
             var reader = new InputStreamReader(inputStream, StandardCharsets.UTF_8)) {
            rows = FileSerde.readAll(reader, Map.class).collectList().block();
        }
        assertThat(rows, hasSize(2));
    }

    @Test
    void invalidFilterFailsWithPylonsMessagePathAndSuggestion(WireMockRuntimeInfo wireMockRuntimeInfo) {
        stubFor(post(urlPathEqualTo(SEARCH_PATH)).willReturn(aResponse()
            .withStatus(400)
            .withHeader("Content-Type", "application/json")
            .withBody("""
                {
                  "errors": ["Invalid filter field: stat. Did you mean state?"],
                  "request_id": "req-1",
                  "code": "invalid_filter",
                  "filter_errors": [
                    {
                      "code": "unknown_field",
                      "path": "$.subfilters[1]",
                      "message": "Invalid filter field: stat. Did you mean state?",
                      "field": "stat",
                      "operator": "in",
                      "allowed": ["state", "tags"],
                      "suggestion": "state"
                    }
                  ]
                }
                """)));

        var task = task(wireMockRuntimeInfo)
            .filter(Property.ofValue(Map.of("field", "stat", "operator", "in", "values", java.util.List.of("new"))))
            .fetchType(Property.ofValue(FetchType.FETCH))
            .build();

        var ex = assertThrows(IllegalStateException.class, () -> task.run(runContextFactory.of(Map.of())));

        assertThat(ex.getMessage(), containsString("HTTP 400"));
        assertThat(ex.getMessage(), containsString("Invalid filter field: stat. Did you mean state?"));
        assertThat(ex.getMessage(), containsString("$.subfilters[1]"));
        assertThat(ex.getMessage(), containsString("suggestion: 'state'"));
        assertThat(ex.getMessage(), containsString("Check 'filter'"));
    }
}

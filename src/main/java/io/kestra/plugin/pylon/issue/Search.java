package io.kestra.plugin.pylon.issue;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.models.tasks.common.FetchType;
import io.kestra.core.runners.RunContext;
import io.kestra.core.serializers.FileSerde;
import io.kestra.plugin.pylon.AbstractPylon;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.io.BufferedOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@SuperBuilder
@ToString
@EqualsAndHashCode
@Getter
@NoArgsConstructor
@Schema(
    title = "Search Pylon issues",
    description = """
        Calls `POST /issues/search` to find issues matching a Pylon filter (account, state, tags, linked \
        engineering ticket, custom fields, and more) and/or a fuzzy `searchText`, following the pagination \
        cursor until every matching issue is fetched. Unlike `issue.List`, no time range is required — \
        filter on `created_at` or `updated_at` instead. An invalid filter fails the task with Pylon's own \
        error message, the location of the problem in the filter, and Pylon's suggested correction."""
)
@Plugin(
    examples = {
        @Example(
            title = "Find the other issues of the same account created in the last 60 days, newest first, excluding the current issue",
            full = true,
            code = """
                id: related_pylon_issues
                namespace: company.team

                inputs:
                  - id: account_id
                    type: STRING
                  - id: issue_number
                    type: INT

                tasks:
                  - id: search_issues
                    type: io.kestra.plugin.pylon.issue.Search
                    apiToken: "{{ secret('PYLON_API_TOKEN') }}"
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
                """
        ),
        @Example(
            title = "Full-text search across open issues tagged `billing`, stored to internal storage",
            full = true,
            code = """
                id: search_billing_issues
                namespace: company.team

                tasks:
                  - id: search_issues
                    type: io.kestra.plugin.pylon.issue.Search
                    apiToken: "{{ secret('PYLON_API_TOKEN') }}"
                    searchText: "invoice"
                    filter:
                      operator: and
                      subfilters:
                        - field: state
                          operator: in
                          values: ["new", "waiting_on_you"]
                        - field: tags
                          operator: contains
                          value: billing
                """
        )
    }
)
public class Search extends AbstractPylon implements RunnableTask<Search.Output> {

    private static final int DEFAULT_LIMIT = 100;
    private static final String ACTION = "search Pylon issues";

    /** Pylon's sortable fields for `POST /issues/search`; sent lowercase on the wire. */
    public enum SortField {
        CREATED_AT,
        UPDATED_AT,
        LATEST_MESSAGE_TIME,
        RESPONSE_BREACH_TIME,
        RESOLUTION_BREACH_TIME;

        @Override
        public String toString() {
            return super.toString().toLowerCase(Locale.ROOT);
        }
    }

    public enum SortOrder {
        ASC,
        DESC;

        @Override
        public String toString() {
            return super.toString().toLowerCase(Locale.ROOT);
        }
    }

    @Schema(
        title = "Filter",
        description = """
            Pylon issue search filter, sent as-is as the request's `filter` object. A filter is either a \
            condition (`field`, `operator`, and `value` or `values`), a compound filter (`operator` set to \
            `and`, `or` or `not` with `subfilters`, nested at most 5 levels deep), or a `related_object` \
            filter on the issue's `account`, `requester` or `assignee`. Custom fields are filtered by their \
            slug. Values can be templated. See Pylon's issue search reference for the fields and the \
            operators each one accepts — an invalid filter fails the task with Pylon's suggestion."""
    )
    @PluginProperty(group = "processing")
    private Property<Map<String, Object>> filter;

    @Schema(
        title = "Search text",
        description = "Fuzzy text search over issues. When combined with `filter`, issues must match both."
    )
    @PluginProperty(group = "processing")
    private Property<String> searchText;

    @Schema(
        title = "Sort by",
        description = "Field to sort results by. Issues without a breach time sort last in either direction. Leave blank for Pylon's default order."
    )
    @PluginProperty(group = "processing")
    private Property<SortField> sortBy;

    @Schema(
        title = "Sort order",
        description = "Order applied to `sortBy`. Ignored when `sortBy` is not set. Defaults to DESC."
    )
    @Builder.Default
    @PluginProperty(group = "processing")
    private Property<SortOrder> sortOrder = Property.ofValue(SortOrder.DESC);

    @Schema(
        title = "Page size",
        description = "Number of issues fetched per page (Pylon's own `limit`). Must be between 1 and 1000. Defaults to 100."
    )
    @Builder.Default
    @PluginProperty(group = "processing")
    private Property<@Min(1) @Max(1000) Integer> limit = Property.ofValue(DEFAULT_LIMIT);

    @Schema(
        title = "Fetch type",
        description = "FETCH returns all rows, FETCH_ONE returns the first row only, STORE streams rows to internal storage (ION), NONE returns no data. Defaults to STORE."
    )
    @Builder.Default
    @PluginProperty(group = "processing")
    private Property<FetchType> fetchType = Property.ofValue(FetchType.STORE);

    @Override
    public Output run(RunContext runContext) throws Exception {
        var rFetchType = runContext.render(this.fetchType).as(FetchType.class).orElse(FetchType.STORE);
        var body = searchBody(runContext);

        runContext.logger().info("Searching Pylon issues (fetchType={})", rFetchType);

        var output = Output.builder();

        try (var client = client(runContext)) {
            switch (rFetchType) {
                case FETCH_ONE -> {
                    var page = client.firstSearchPage(body, ACTION);
                    var first = page.data().isEmpty() ? null : page.data().getFirst();
                    output.row(first).size(first == null ? 0L : 1L);
                }
                case FETCH -> {
                    var rows = new java.util.ArrayList<Map<String, Object>>();
                    client.walkSearch(body, ACTION, rows::addAll);
                    output.rows(rows).size((long) rows.size());
                }
                case STORE -> {
                    var tempFile = runContext.workingDir().createTempFile(".ion").toFile();
                    var count = new long[]{0};
                    try (var fileOutput = new BufferedOutputStream(new FileOutputStream(tempFile), FileSerde.BUFFER_SIZE)) {
                        client.walkSearch(body, ACTION, rows -> {
                            rows.forEach(row -> {
                                try {
                                    FileSerde.write(fileOutput, row);
                                } catch (IOException e) {
                                    throw new UncheckedIOException(e);
                                }
                            });
                            count[0] += rows.size();
                        });
                    }
                    output.uri(runContext.storage().putFile(tempFile)).size(count[0]);
                }
                case NONE -> output.size(0L);
            }
        }

        return output.build();
    }

    /**
     * Builds the request body sent with every page. Pylon requires the same `sort` on each page of a
     * cursor, so the body is built once and reused; only optional keys that are set are included.
     */
    private Map<String, Object> searchBody(RunContext runContext) throws Exception {
        var body = new LinkedHashMap<String, Object>();

        Map<String, Object> rFilter = runContext.render(this.filter).asMap(String.class, Object.class);
        if (!rFilter.isEmpty()) {
            body.put("filter", rFilter);
        }

        runContext.render(this.searchText).as(String.class)
            .filter(text -> !text.isBlank())
            .ifPresent(text -> body.put("search_text", text));

        var rSortBy = runContext.render(this.sortBy).as(SortField.class);
        if (rSortBy.isPresent()) {
            var rSortOrder = runContext.render(this.sortOrder).as(SortOrder.class).orElse(SortOrder.DESC);
            // Pylon takes `sort` as an array, currently limited to a single key.
            body.put("sort", java.util.List.of(Map.of(
                "field", rSortBy.get().toString(),
                "order", rSortOrder.toString()
            )));
        }

        body.put("limit", runContext.render(this.limit).as(Integer.class).orElse(DEFAULT_LIMIT));
        return body;
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "First row of fetched data", description = "Only populated when fetchType is FETCH_ONE.")
        private final Map<String, Object> row;

        @Schema(title = "List of all fetched rows", description = "Only populated when fetchType is FETCH.")
        private final java.util.List<Map<String, Object>> rows;

        @Schema(title = "URI of stored results", description = "Only populated when fetchType is STORE; file is stored in internal storage using ION format.")
        private final URI uri;

        @Schema(title = "Number of issues fetched")
        private final Long size;
    }
}

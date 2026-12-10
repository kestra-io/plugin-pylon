package io.kestra.plugin.pylon.issue;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.models.tasks.common.FetchType;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.pylon.AbstractPylon;
import io.kestra.plugin.pylon.FetchOutput;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.time.Duration;
import java.time.Instant;

@SuperBuilder
@ToString
@EqualsAndHashCode
@Getter
@NoArgsConstructor
@Schema(
    title = "List Pylon issues",
    description = """
        Calls `GET /issues`, which requires a bounded time range (max 365 days) and returns issues \
        page by page via cursor pagination. Defaults to the last 24 hours if `startTime`/`endTime` \
        are not set."""
)
@Plugin(
    examples = {
        @Example(
            title = "List issues updated in the last 24 hours",
            full = true,
            code = """
                id: list_pylon_issues
                namespace: company.team

                tasks:
                  - id: list_issues
                    type: io.kestra.plugin.pylon.issue.List
                    apiToken: "{{ secret('PYLON_API_TOKEN') }}"
                    fetchType: FETCH
                """
        )
    }
)
public class List extends AbstractPylon implements RunnableTask<FetchOutput> {

    private static final int DEFAULT_LIMIT = 20000;
    private static final Duration DEFAULT_WINDOW = Duration.ofDays(1);

    @Schema(
        title = "Start time",
        description = "Start (inclusive) of the time range to list issues for, RFC3339. Defaults to `endTime` minus 24 hours. The range must not exceed 365 days."
    )
    @PluginProperty(group = "processing")
    private Property<Instant> startTime;

    @Schema(
        title = "End time",
        description = "End (inclusive) of the time range to list issues for, RFC3339. Defaults to now."
    )
    @PluginProperty(group = "processing")
    private Property<Instant> endTime;

    @Schema(
        title = "Page size",
        description = "Number of issues fetched per page (Pylon's own `limit` query parameter). Must be between 1 and 20000. Defaults to 20000."
    )
    @Builder.Default
    @PluginProperty(group = "processing")
    private Property<@Min(1) @Max(20000) Integer> limit = Property.ofValue(DEFAULT_LIMIT);

    @Schema(
        title = "Fetch type",
        description = "FETCH returns all rows, FETCH_ONE returns the first row only, STORE streams rows to internal storage (ION), NONE returns no data. Defaults to STORE."
    )
    @Builder.Default
    @PluginProperty(group = "processing")
    private Property<FetchType> fetchType = Property.ofValue(FetchType.STORE);

    @Override
    public FetchOutput run(RunContext runContext) throws Exception {
        var logger = runContext.logger();
        var rFetchType = runContext.render(this.fetchType).as(FetchType.class).orElse(FetchType.STORE);
        var rLimit = runContext.render(this.limit).as(Integer.class).orElse(DEFAULT_LIMIT);
        var rEndTime = runContext.render(this.endTime).as(Instant.class).orElse(Instant.now());
        var rStartTime = runContext.render(this.startTime).as(Instant.class).orElse(rEndTime.minus(DEFAULT_WINDOW));

        logger.info("Listing Pylon issues between {} and {} (fetchType={})", rStartTime, rEndTime, rFetchType);

        var action = "list Pylon issues";
        try (var client = client(runContext)) {
            return fetch(
                runContext, rFetchType,
                () -> client.firstIssuesPage(rStartTime, rEndTime, rLimit, action),
                consumer -> client.walkIssues(rStartTime, rEndTime, rLimit, action, consumer)
            );
        }
    }
}

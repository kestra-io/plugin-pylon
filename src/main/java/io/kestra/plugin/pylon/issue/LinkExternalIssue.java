package io.kestra.plugin.pylon.issue;

import io.kestra.core.models.annotations.Example;
import io.kestra.core.models.annotations.Plugin;
import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.RunnableTask;
import io.kestra.core.runners.RunContext;
import io.kestra.plugin.pylon.AbstractPylon;
import io.kestra.plugin.pylon.PylonClient;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Builder;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.ToString;
import lombok.experimental.SuperBuilder;

import java.util.LinkedHashMap;
import java.util.Map;

@SuperBuilder
@ToString
@EqualsAndHashCode
@Getter
@NoArgsConstructor
@Schema(
    title = "Link or unlink an external issue on a Pylon issue",
    description = "Calls `POST /issues/{id}/external-issues` to link (or unlink) a GitHub, Linear, Jira, Asana or Shortcut issue."
)
@Plugin(
    examples = {
        @Example(
            title = "Link a GitHub issue to a Pylon issue",
            full = true,
            code = """
                id: link_github_issue
                namespace: company.team

                inputs:
                  - id: issue_id
                    type: STRING
                  - id: github_issue
                    type: STRING
                    description: GitHub issue in the form Owner/Repo/IssueID

                tasks:
                  - id: link_issue
                    type: io.kestra.plugin.pylon.issue.LinkExternalIssue
                    apiToken: "{{ secret('PYLON_API_TOKEN') }}"
                    issueId: "{{ inputs.issue_id }}"
                    source: github
                    externalIssueId: "{{ inputs.github_issue }}"
                """
        )
    }
)
public class LinkExternalIssue extends AbstractPylon implements RunnableTask<LinkExternalIssue.Output> {

    public enum Operation {
        LINK,
        UNLINK;

        @Override
        public String toString() {
            return super.toString().toLowerCase();
        }
    }

    @Schema(title = "Issue ID or number", description = "The Pylon issue to link the external issue to.")
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> issueId;

    @Schema(title = "Source", description = "External system, for example `github`, `linear`, `jira`, `asana` or `shortcut`.")
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> source;

    @Schema(
        title = "External issue ID",
        description = "ID of the issue in the source system: GitHub `Owner/Repo/IssueID`, Jira the numeric issue ID, Linear the issue UUID, Asana the task ID."
    )
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> externalIssueId;

    @Schema(title = "Operation", description = "`LINK` (default) adds the link, `UNLINK` removes it.")
    @Builder.Default
    @PluginProperty(group = "advanced")
    private Property<Operation> operation = Property.ofValue(Operation.LINK);

    @Override
    public Output run(RunContext runContext) throws Exception {
        var logger = runContext.logger();
        var rIssueId = runContext.render(this.issueId).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("Pylon 'issueId' is required."));
        var rSource = runContext.render(this.source).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("Pylon 'source' is required to link an external issue."));
        var rExternalIssueId = runContext.render(this.externalIssueId).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("Pylon 'externalIssueId' is required to link an external issue."));
        var rOperation = runContext.render(this.operation).as(Operation.class).orElse(Operation.LINK);

        var body = new LinkedHashMap<String, Object>();
        body.put("source", rSource);
        body.put("external_issue_id", rExternalIssueId);
        // toString(), not the enum: Jackson serializes enums by name() ("LINK"), Pylon expects "link".
        body.put("operation", rOperation.toString());

        logger.info("Running '{}' for external issue '{}' ({}) on Pylon issue '{}'", rOperation, rExternalIssueId, rSource, rIssueId);

        try (var client = client(runContext)) {
            var issue = client.postForData(
                "/issues/" + PylonClient.encodePathSegment(rIssueId) + "/external-issues",
                body,
                rOperation + " external issue '" + rExternalIssueId + "' on Pylon issue '" + rIssueId + "'"
            );

            return Output.builder()
                .issue(issue)
                .issueId(String.valueOf(issue.get("id")))
                .build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "Issue", description = "The updated Pylon issue, including its `external_issues` list.")
        private final Map<String, Object> issue;

        @Schema(title = "Issue ID", description = "Identifier of the updated issue.")
        private final String issueId;
    }
}

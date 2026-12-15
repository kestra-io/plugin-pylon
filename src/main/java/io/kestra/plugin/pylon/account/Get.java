package io.kestra.plugin.pylon.account;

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

import java.util.Map;

@SuperBuilder
@ToString
@EqualsAndHashCode
@Getter
@NoArgsConstructor
@Schema(
    title = "Get a Pylon account",
    description = "Calls `GET /accounts/{id}` to fetch a single Pylon account by its ID."
)
@Plugin(
    examples = {
        @Example(
            title = "Fetch the account behind a Pylon issue",
            full = true,
            code = """
                id: get_pylon_issue_account
                namespace: company.team

                inputs:
                  - id: issue_id
                    type: STRING

                tasks:
                  - id: get_issue
                    type: io.kestra.plugin.pylon.issue.Get
                    apiToken: "{{ secret('PYLON_API_TOKEN') }}"
                    issueId: "{{ inputs.issue_id }}"

                  - id: get_account
                    type: io.kestra.plugin.pylon.account.Get
                    apiToken: "{{ secret('PYLON_API_TOKEN') }}"
                    accountId: "{{ outputs.get_issue.issue.account.id }}"
                """
        )
    }
)
public class Get extends AbstractPylon implements RunnableTask<Get.Output> {

    @Schema(title = "Account ID", description = "The Pylon account ID to fetch.")
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> accountId;

    @Override
    public Output run(RunContext runContext) throws Exception {
        var logger = runContext.logger();
        var rAccountId = runContext.render(this.accountId).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("Pylon 'accountId' is required."));

        logger.info("Fetching Pylon account '{}'", rAccountId);

        try (var client = client(runContext)) {
            var account = client.getForData(
                "/accounts/" + PylonClient.encodePathSegment(rAccountId),
                "get Pylon account '" + rAccountId + "'"
            );

            return Output.builder()
                .account(account)
                .accountId(String.valueOf(account.get("id")))
                .build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "Account", description = "Full Pylon account object as returned by the API.")
        private final Map<String, Object> account;

        @Schema(title = "Account ID", description = "Pylon-assigned identifier of the account.")
        private final String accountId;
    }
}

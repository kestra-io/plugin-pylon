package io.kestra.plugin.pylon.user;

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
    title = "Get a Pylon user",
    description = "Calls `GET /users/{id}` to fetch a single Pylon user by ID."
)
@Plugin(
    examples = {
        @Example(
            title = "Fetch a Pylon user, for example an issue's assignee",
            full = true,
            code = """
                id: get_pylon_user
                namespace: company.team

                inputs:
                  - id: user_id
                    type: STRING

                tasks:
                  - id: get_user
                    type: io.kestra.plugin.pylon.user.Get
                    apiToken: "{{ secret('PYLON_API_TOKEN') }}"
                    userId: "{{ inputs.user_id }}"

                  - id: log_user
                    type: io.kestra.plugin.core.log.Log
                    message: "User {{ outputs.get_user.userId }}: {{ outputs.get_user.user.name }}"
                """
        )
    }
)
public class Get extends AbstractPylon implements RunnableTask<Get.Output> {

    @Schema(title = "User ID", description = "The Pylon user ID to fetch, for example an issue's `assignee.id`.")
    @NotNull
    @PluginProperty(group = "main")
    private Property<String> userId;

    @Override
    public Output run(RunContext runContext) throws Exception {
        var logger = runContext.logger();
        var rUserId = runContext.render(this.userId).as(String.class)
            .orElseThrow(() -> new IllegalArgumentException("Pylon 'userId' is required."));

        logger.info("Fetching Pylon user '{}'", rUserId);

        try (var client = client(runContext)) {
            var user = client.getForData(
                "/users/" + PylonClient.encodePathSegment(rUserId),
                "get Pylon user '" + rUserId + "'"
            );

            return Output.builder()
                .user(user)
                .userId(String.valueOf(user.get("id")))
                .build();
        }
    }

    @Builder
    @Getter
    public static class Output implements io.kestra.core.models.tasks.Output {
        @Schema(title = "User", description = "Full Pylon user object as returned by the API.")
        private final Map<String, Object> user;

        @Schema(title = "User ID", description = "Pylon-assigned identifier of the user.")
        private final String userId;
    }
}

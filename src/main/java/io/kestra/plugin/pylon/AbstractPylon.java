package io.kestra.plugin.pylon;

import io.kestra.core.models.annotations.PluginProperty;
import io.kestra.core.models.property.Property;
import io.kestra.core.models.tasks.Task;
import io.kestra.core.models.tasks.common.FetchType;
import io.kestra.core.runners.RunContext;
import io.kestra.core.serializers.FileSerde;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Connection base class for every Pylon task. A {@link io.kestra.core.models.triggers.AbstractTrigger}
 * cannot extend {@code Task}, so {@code io.kestra.plugin.pylon.issue.Trigger} redeclares
 * {@link #apiToken}/{@link #baseUrl} — kept in lockstep via the shared title/description constants
 * below. The HTTP call logic and client construction live once in {@link PylonClient}.
 */
@SuperBuilder
@ToString
@EqualsAndHashCode
@Getter
@NoArgsConstructor
public abstract class AbstractPylon extends Task {

    public static final String DEFAULT_BASE_URL = "https://api.usepylon.com";

    public static final String API_TOKEN_TITLE = "Pylon API token";
    public static final String API_TOKEN_DESCRIPTION = """
        API token created by a Pylon Admin user (Pylon Settings > API), sent as \
        `Authorization: Bearer <token>` on every request. Store it as a Kestra secret and reference \
        it with `{{ secret('PYLON_API_TOKEN') }}` — never hardcode it in a flow.""";

    public static final String BASE_URL_TITLE = "Pylon API base URL";
    public static final String BASE_URL_DESCRIPTION = """
        Base URL of the Pylon API. Defaults to the US region (`https://api.usepylon.com`); override \
        with `https://api.eu.usepylon.com` for the EU region.""";

    @Schema(title = API_TOKEN_TITLE, description = API_TOKEN_DESCRIPTION)
    @NotNull
    @PluginProperty(secret = true, group = "connection")
    @ToString.Exclude
    protected Property<String> apiToken;

    @Schema(title = BASE_URL_TITLE, description = BASE_URL_DESCRIPTION)
    @Builder.Default
    @PluginProperty(group = "connection")
    protected Property<String> baseUrl = Property.ofValue(DEFAULT_BASE_URL);

    protected PylonClient client(RunContext runContext) throws Exception {
        var rApiToken = runContext.render(this.apiToken).as(String.class).orElse(null);
        if (rApiToken == null || rApiToken.isBlank()) {
            throw new IllegalArgumentException(
                "Pylon 'apiToken' is required — create an API token as a Pylon Admin user (Settings > API) and store it as a Kestra secret."
            );
        }
        var rBaseUrl = runContext.render(this.baseUrl).as(String.class).orElse(DEFAULT_BASE_URL);

        return PylonClient.connect(runContext, rBaseUrl, rApiToken);
    }

    /** Fetches only the first page, without following the cursor. */
    @FunctionalInterface
    protected interface FirstPage {
        PylonClient.ListPage get() throws Exception;
    }

    /** Walks every cursor page, handing each one to the consumer. */
    @FunctionalInterface
    protected interface PageWalker {
        void walk(Consumer<List<Map<String, Object>>> consumer) throws Exception;
    }

    /** Applies {@code fetchType} to a paged Pylon listing: first row, all rows, ION file in storage, or nothing. */
    protected FetchOutput fetch(RunContext runContext, FetchType fetchType, FirstPage firstPage, PageWalker walker) throws Exception {
        var output = FetchOutput.builder();

        switch (fetchType) {
            case FETCH_ONE -> {
                var page = firstPage.get();
                var first = page.data().isEmpty() ? null : page.data().getFirst();
                output.row(first).size(first == null ? 0L : 1L);
            }
            case FETCH -> {
                var rows = new ArrayList<Map<String, Object>>();
                walker.walk(rows::addAll);
                output.rows(rows).size((long) rows.size());
            }
            case STORE -> {
                var tempFile = runContext.workingDir().createTempFile(".ion").toFile();
                var count = new long[]{0};
                try (var fileOutput = new BufferedOutputStream(new FileOutputStream(tempFile), FileSerde.BUFFER_SIZE)) {
                    walker.walk(rows -> {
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

        return output.build();
    }
}

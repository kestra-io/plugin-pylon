package io.kestra.plugin.pylon;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Builder;
import lombok.Getter;

import java.net.URI;
import java.util.List;
import java.util.Map;

/** Output shared by the tasks that page through Pylon issues and honor a {@code fetchType}. */
@Builder
@Getter
public class FetchOutput implements io.kestra.core.models.tasks.Output {
    @Schema(
        title = "First row of fetched data",
        description = """
            Only populated when fetchType is FETCH_ONE."""
    )
    private final Map<String, Object> row;

    @Schema(
        title = "List of all fetched rows",
        description = """
            Only populated when fetchType is FETCH."""
    )
    private final List<Map<String, Object>> rows;

    @Schema(
        title = "URI of stored results",
        description = """
            Only populated when fetchType is STORE; file is stored in internal storage using ION format."""
    )
    private final URI uri;

    @Schema(title = "Number of issues fetched")
    private final Long size;
}

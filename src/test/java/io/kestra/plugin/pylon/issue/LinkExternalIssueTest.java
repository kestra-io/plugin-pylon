package io.kestra.plugin.pylon.issue;

import com.github.tomakehurst.wiremock.junit5.WireMockRuntimeInfo;
import com.github.tomakehurst.wiremock.junit5.WireMockTest;
import io.kestra.core.junit.annotations.KestraTest;
import io.kestra.core.models.property.Property;
import io.kestra.core.runners.RunContextFactory;
import io.kestra.core.utils.IdUtils;
import jakarta.inject.Inject;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

@KestraTest
@WireMockTest
class LinkExternalIssueTest {
    private static final String PATH = "/issues/issue-42/external-issues";
    private static final String ISSUE_RESPONSE = """
        {"data": {"id": "issue-42", "external_issues": [{"source": "github", "external_id": "kestra-io/plugin-pylon/26"}]}}
        """;

    @Inject
    private RunContextFactory runContextFactory;

    @Test
    void linkSendsFullBody(WireMockRuntimeInfo wireMockRuntimeInfo) throws Exception {
        stubFor(post(urlPathEqualTo(PATH))
            .withRequestBody(equalToJson(body("link")))
            .willReturn(okJson(ISSUE_RESPONSE)));

        var task = task(wireMockRuntimeInfo)
            .operation(Property.ofValue(LinkExternalIssue.Operation.LINK))
            .build();

        var output = task.run(runContextFactory.of(Map.of()));

        assertThat(output.getIssueId(), is("issue-42"));
        assertThat(output.getIssue(), hasKey("external_issues"));
    }

    @Test
    void defaultOperationIsLink(WireMockRuntimeInfo wireMockRuntimeInfo) throws Exception {
        // Stub only matches the lowercase "link" body; anything else gets a WireMock 404 and the task throws.
        stubFor(post(urlPathEqualTo(PATH))
            .withRequestBody(equalToJson(body("link")))
            .willReturn(okJson(ISSUE_RESPONSE)));

        var output = task(wireMockRuntimeInfo).build().run(runContextFactory.of(Map.of()));

        assertThat(output.getIssueId(), is("issue-42"));
    }

    @Test
    void unlinkSendsUnlink(WireMockRuntimeInfo wireMockRuntimeInfo) throws Exception {
        stubFor(post(urlPathEqualTo(PATH))
            .withRequestBody(equalToJson(body("unlink")))
            .willReturn(okJson(ISSUE_RESPONSE)));

        var task = task(wireMockRuntimeInfo)
            .operation(Property.ofValue(LinkExternalIssue.Operation.UNLINK))
            .build();

        var output = task.run(runContextFactory.of(Map.of()));

        assertThat(output.getIssueId(), is("issue-42"));
    }

    @Test
    void notFoundShowsPylonMessage(WireMockRuntimeInfo wireMockRuntimeInfo) {
        stubFor(post(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(404)
            .withHeader("Content-Type", "application/json")
            .withBody("""
                {"errors": ["issue not found"]}
                """)));

        var task = task(wireMockRuntimeInfo).build();
        var runContext = runContextFactory.of(Map.of());

        var ex = assertThrows(Exception.class, () -> task.run(runContext));
        assertThat(ex.getMessage(), containsString("404"));
        assertThat(ex.getMessage(), containsString("issue not found"));
        assertThat(ex.getMessage(), containsString("issue-42"));
    }

    @Test
    void badRequestShowsPylonMessage(WireMockRuntimeInfo wireMockRuntimeInfo) {
        stubFor(post(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(400)
            .withHeader("Content-Type", "application/json")
            .withBody("""
                {"errors": ["invalid source"]}
                """)));

        var task = task(wireMockRuntimeInfo).build();
        var runContext = runContextFactory.of(Map.of());

        var ex = assertThrows(Exception.class, () -> task.run(runContext));
        assertThat(ex.getMessage(), containsString("400"));
        assertThat(ex.getMessage(), containsString("invalid source"));
    }

    private static String body(String operation) {
        return """
            {"source": "github", "external_issue_id": "kestra-io/plugin-pylon/26", "operation": "%s"}
            """.formatted(operation);
    }

    private LinkExternalIssue.LinkExternalIssueBuilder<?, ?> task(WireMockRuntimeInfo wireMockRuntimeInfo) {
        return LinkExternalIssue.builder()
            .id(IdUtils.create())
            .type(LinkExternalIssue.class.getName())
            .baseUrl(Property.ofValue(wireMockRuntimeInfo.getHttpBaseUrl()))
            .apiToken(Property.ofValue("test-token"))
            .issueId(Property.ofValue("issue-42"))
            .source(Property.ofValue("github"))
            .externalIssueId(Property.ofValue("kestra-io/plugin-pylon/26"));
    }
}

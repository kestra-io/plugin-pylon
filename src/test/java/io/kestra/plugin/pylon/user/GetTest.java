package io.kestra.plugin.pylon.user;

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
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.verify;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

@KestraTest
@WireMockTest
class GetTest {
    @Inject
    private RunContextFactory runContextFactory;

    @Test
    void run(WireMockRuntimeInfo wireMockRuntimeInfo) throws Exception {
        stubFor(get(urlPathEqualTo("/users/user-7")).willReturn(okJson("""
            {"data": {"id": "user-7", "name": "Ada Lovelace", "email": "ada@example.com"}}
            """)));

        var output = task(wireMockRuntimeInfo, "user-7").run(runContextFactory.of(Map.of()));

        assertThat(output.getUserId(), is("user-7"));
        assertThat(output.getUser().get("name"), is("Ada Lovelace"));
        verify(getRequestedFor(urlPathEqualTo("/users/user-7"))
            .withHeader("Authorization", equalTo("Bearer test-token")));
    }

    @Test
    void notFoundNamesTheUserId(WireMockRuntimeInfo wireMockRuntimeInfo) {
        stubFor(get(urlPathEqualTo("/users/missing-user")).willReturn(aResponse().withStatus(404)
            .withHeader("Content-Type", "application/json")
            .withBody("""
                {"errors": ["user not found"]}
                """)));

        var task = task(wireMockRuntimeInfo, "missing-user");
        var runContext = runContextFactory.of(Map.of());

        var ex = assertThrows(IllegalStateException.class, () -> task.run(runContext));
        assertThat(ex.getMessage(), containsString("404"));
        assertThat(ex.getMessage(), containsString("missing-user"));
        assertThat(ex.getMessage(), containsString("user not found"));
    }

    private Get task(WireMockRuntimeInfo wireMockRuntimeInfo, String userId) {
        return Get.builder()
            .id(IdUtils.create())
            .type(Get.class.getName())
            .baseUrl(Property.ofValue(wireMockRuntimeInfo.getHttpBaseUrl()))
            .apiToken(Property.ofValue("test-token"))
            .userId(Property.ofValue(userId))
            .build();
    }
}

package io.kestra.plugin.pylon.account;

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

    private Get.GetBuilder<?, ?> task(WireMockRuntimeInfo wireMockRuntimeInfo, String accountId) {
        return Get.builder()
            .id(IdUtils.create())
            .type(Get.class.getName())
            .baseUrl(Property.ofValue(wireMockRuntimeInfo.getHttpBaseUrl()))
            .apiToken(Property.ofValue("test-token"))
            .accountId(Property.ofValue(accountId));
    }

    @Test
    void run(WireMockRuntimeInfo wireMockRuntimeInfo) throws Exception {
        stubFor(get(urlPathEqualTo("/accounts/account-42")).willReturn(okJson("""
            {"data": {
                "id": "account-42",
                "name": "Acme Ltd",
                "domains": ["acme.example"],
                "owner": {"id": "user-7"}
            }}
            """)));

        var output = task(wireMockRuntimeInfo, "account-42").build().run(runContextFactory.of(Map.of()));

        assertThat(output.getAccountId(), is("account-42"));
        assertThat(output.getAccount().get("name"), is("Acme Ltd"));
        assertThat(output.getAccount().get("domains"), is(java.util.List.of("acme.example")));

        verify(getRequestedFor(urlPathEqualTo("/accounts/account-42"))
            .withHeader("Authorization", equalTo("Bearer test-token")));
    }

    @Test
    void notFoundNamesTheAccountId(WireMockRuntimeInfo wireMockRuntimeInfo) {
        stubFor(get(urlPathEqualTo("/accounts/missing-id")).willReturn(aResponse().withStatus(404)
            .withHeader("Content-Type", "application/json")
            .withBody("""
                {"errors": ["account not found"]}
                """)));

        var task = task(wireMockRuntimeInfo, "missing-id").build();
        var runContext = runContextFactory.of(Map.of());

        var ex = assertThrows(Exception.class, () -> task.run(runContext));
        assertThat(ex.getMessage(), containsString("missing-id"));
        assertThat(ex.getMessage(), containsString("404"));
        assertThat(ex.getMessage(), containsString("account not found"));
    }
}

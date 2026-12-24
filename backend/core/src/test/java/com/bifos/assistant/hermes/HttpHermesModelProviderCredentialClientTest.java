package com.bifos.assistant.hermes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.bifos.assistant.hermes.application.dto.ModelProviderCredentialWrite;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.HttpHermesModelProviderCredentialClient;
import com.bifos.assistant.shared.error.ApiException;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** 대시보드 plugin 의 개인 구독 토큰 쓰기와 지우기 경로를 부른다. */
class HttpHermesModelProviderCredentialClientTest {
    private static final String BASE = "https://dashboard.example.test";
    private static final String URL = BASE + "/api/model-provider-credentials";
    private static final String TOKEN = "sk-ant-oat01-SyntheticHttpTokenValue_123";
    private HttpHermesModelProviderCredentialClient client;
    private MockRestServiceServer server;


    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new HttpHermesModelProviderCredentialClient(
            new HermesProperties("unused", BASE + "/", "test-dashboard-token", BASE, null, null, null, null));
        ReflectionTestUtils.setField(client, "client", builder.build());
    }


    @Test
    @DisplayName("쓰기는 서비스 토큰과 네 칸을 보내고 답의 changed, refused, reason 을 읽는다")
    void putsCredential() {
        server.expect(requestTo(URL))
            .andExpect(method(HttpMethod.PUT))
            .andExpect(header("Authorization", "Bearer test-dashboard-token"))
            .andExpect(content().json("{\"profile\":\"p1\",\"provider\":\"sub\",\"value\":\"" + TOKEN + "\",\"revision\":\"r1\"}"))
            .andRespond(withSuccess("{\"changed\":false,\"refused\":true,\"reason\":\"IMAGE_NOT_NATIVE\"}", MediaType.APPLICATION_JSON));

        assertThat(client.putCredential("p1", "sub", TOKEN, "r1"))
            .isEqualTo(new ModelProviderCredentialWrite(false, true, "IMAGE_NOT_NATIVE"));
        server.verify();
    }


    @Test
    @DisplayName("실패한 쓰기는 HERMES_UNAVAILABLE 이고 메시지에 토큰이 없다")
    void failedPutHidesToken() {
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.CONFLICT).body("echo " + TOKEN));

        assertThatThrownBy(() -> client.putCredential("p1", "sub", TOKEN, "r1"))
            .isInstanceOf(ApiException.class)
            .satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(TOKEN));
    }


    @Test
    @DisplayName("지우기는 DELETE 로 profile 과 provider 를 보내고, 실패하면 HERMES_UNAVAILABLE 이다")
    void deletesCredential() {
        server.expect(requestTo(URL))
            .andExpect(method(HttpMethod.DELETE))
            .andExpect(content().json("{\"profile\":\"p1\",\"provider\":\"sub\"}"))
            .andRespond(withSuccess("{\"changed\":true,\"refused\":false,\"reason\":null}", MediaType.APPLICATION_JSON));
        client.deleteCredential("p1", "sub");
        server.verify();

        server.reset();
        server.expect(requestTo(URL)).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThatThrownBy(() -> client.deleteCredential("p1", "sub")).isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("두 사진 판정이 원본 전달일 때만 허용한다")
    void imageCheckRequiresBothDecisions() {
        server.expect(requestTo(URL + "/image-check"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer test-dashboard-token"))
            .andExpect(content().json("{\"profile\":\"p1\",\"provider\":\"sub-provider\",\"model\":\"m1\"}"))
            .andRespond(withSuccess("{\"mode\":\"native\",\"supportsVision\":true}", MediaType.APPLICATION_JSON));
        assertThat(client.allowsNativeImages("p1", "sub-provider", "m1")).isTrue();
        server.verify();

        for (String reply : new String[] {
            "{\"mode\":\"text\",\"supportsVision\":true}",
            "{\"mode\":\"native\",\"supportsVision\":false}",
            "{\"mode\":\"native\",\"supportsVision\":null}",
            "{\"mode\":\"native\",\"supportsVision\":\"true\"}"
        }) {
            server.reset();
            server.expect(requestTo(URL + "/image-check")).andRespond(withSuccess(reply, MediaType.APPLICATION_JSON));
            assertThat(client.allowsNativeImages("p1", "sub-provider", "m1")).isFalse();
            server.verify();
        }
        server.reset();
        server.expect(requestTo(URL + "/image-check")).andRespond(withStatus(HttpStatus.BAD_GATEWAY));
        assertThat(client.allowsNativeImages("p1", "sub-provider", "m1")).isFalse();
        server.verify();
    }


    @Test
    @DisplayName("단계가 쓰는 모델은 새 plugin 에만 보내고, 네 칸 쓰기의 본문에는 모델 칸이 없다")
    void putsTierModelsOnlyWhenGiven() {
        String four = "{\"profile\":\"p1\",\"provider\":\"sub\",\"value\":\"" + TOKEN + "\",\"revision\":\"r1\"}";
        server.expect(requestTo(URL)).andExpect(content().json(four, JsonCompareMode.STRICT))
            .andRespond(withSuccess("{\"changed\":true,\"refused\":false,\"reason\":null}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL))
            .andExpect(content().json(four.replace("}", ",\"models\":[\"claude-sonnet-9-9\"]}"), JsonCompareMode.STRICT))
            .andRespond(withSuccess("{\"changed\":true,\"refused\":false,\"reason\":null}", MediaType.APPLICATION_JSON));

        client.putCredential("p1", "sub", TOKEN, "r1");
        client.putCredential("p1", "sub", TOKEN, "r1", List.of("claude-sonnet-9-9"));

        server.verify();
    }
}

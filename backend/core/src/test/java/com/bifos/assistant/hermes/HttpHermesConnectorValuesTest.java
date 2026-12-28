package com.bifos.assistant.hermes;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.bifos.assistant.hermes.domain.ConnectorTransport;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorRemote;
import com.bifos.assistant.hermes.application.dto.ConnectorRequestValues;
import com.bifos.assistant.hermes.application.port.ConnectorRequestValuesSource;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.BindValues;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.HttpHermesConnectorClient;
import com.bifos.assistant.hermes.infra.HttpHermesEventFeedClient;
import com.bifos.assistant.hermes.infra.SandboxAttachmentDirectory;
import com.bifos.assistant.testsupport.TestHermesProperties;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/**
 * 대시보드에 보내는 연결 값의 본문 모양을 본다(docs/features/platform/user-secret-store/design.md 의 「Control Plane 이 부르는 경로」,
 * {@code hermes/plugins/dashboard-profile-api/README.md} 의 경로 표).
 */
class HttpHermesConnectorValuesTest {
    private static final String BASE = "https://dashboard.example.test";
    private static final String DEMO = "demo-notes";
    private static final String PROFILE = "user-demo";
    private static final String SECRET = "synthetic-secret-01";
    private static final HermesProperties PROPERTIES = TestHermesProperties.of("unused", BASE, "test-dashboard-token", BASE);
    private static final ConnectorRequestValuesSource SOURCE = (profile, connectorId) -> PROFILE.equals(profile)
        ? Optional.of(new ConnectorRequestValues(Map.of("token", SECRET), "https://cp.example.test/internal/connector-token/k1", null))
        : Optional.empty();

    private HttpHermesConnectorClient client;
    private MockRestServiceServer server;
    private RestClient rest;

    @TempDir
    Path attachmentRoot;


    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        rest = builder.build();
        client = new HttpHermesConnectorClient(PROPERTIES, new SandboxAttachmentDirectory(attachmentRoot.toString()),
            new StaticListableBeanFactory(Map.of("source", SOURCE)).getBeanProvider(ConnectorRequestValuesSource.class), event -> {
            });
        ReflectionTestUtils.setField(client, "client", rest);
        ReflectionTestUtils.setField(client, "executeClient", rest);
        ReflectionTestUtils.setField(client, "prepareClient", rest);
    }


    @Test
    @DisplayName("카탈로그의 transport 는 stdio 와 http 만 읽고, 칸이 없거나 모르는 값이면 방식을 모르는 것이다")
    void readsTransport() {
        String item = "{\"id\":\"%s\",\"title\":\"t\",\"fields\":[],\"verify\":{\"tool\":\"v\"},\"mcp_server\":\"%s\"%s}";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard")).andRespond(withSuccess("[" + String.join(",",
            item.formatted("a-local", "a", ",\"transport\":\"stdio\""), item.formatted("b-remote", "b", ",\"transport\":\"http\""),
            item.formatted("c-old", "c", ""), item.formatted("d-odd", "d", ",\"transport\":\"sse\"")) + "]", MediaType.APPLICATION_JSON));

        List<ConnectorManifest> catalog = client.readCatalog();

        assertThat(catalog).extracting(ConnectorManifest::transport).containsExactly(ConnectorTransport.LOCAL, ConnectorTransport.REMOTE, null, null);
        assertThat(catalog).extracting(ConnectorManifest::remote).containsExactly(false, true, false, false);
        assertThat(catalog).extracting(ConnectorManifest::transportKnown).containsExactly(true, true, false, false);
    }


    @Test
    @DisplayName("카탈로그의 remote 는 주소와 칸 key 로 쓴 헤더 틀을 읽고, 로컬 항목과 모양이 틀린 항목은 null 이며 칸 없는 원격은 로그인 없는 서버라고 적었을 때만 중계한다")
    void readsRemote() {
        String field = "{\"key\":\"api_key\",\"env\":\"API_KEY\",\"secret\":true,\"required\":true}";
        String item = "{\"id\":\"%s\",\"title\":\"t\",\"fields\":[%s],\"verify\":{\"tool\":\"v\"},\"mcp_server\":\"%s\""
            + ",\"transport\":\"%s\"%s}";
        String remote = ",\"remote\":{\"url\":\"https://remote.example.test/mcp\","
            + "\"headers\":[{\"name\":\"Authorization\",\"prefix\":\"Bearer \",\"field\":\"%s\"}]}";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard")).andRespond(withSuccess("[" + String.join(",",
            item.formatted("a-remote", field, "a", "http", remote.formatted("api_key")),
            item.formatted("b-local", field, "b", "stdio", ""),
            item.formatted("c-odd", field, "c", "http", remote.formatted("other")),
            item.formatted("d-bare", "", "d", "http", ",\"remote\":{\"url\":\"https://remote.example.test/mcp\",\"headers\":[]}"),
            item.formatted("e-open", "", "e", "http", ",\"remote\":{\"url\":\"https://remote.example.test/mcp\",\"headers\":[],\"login\":\"none\"}"),
            item.formatted("f-field", field, "f", "http", ",\"remote\":{\"url\":\"https://remote.example.test/mcp\",\"headers\":[],\"login\":\"none\"}"))
            + "]", MediaType.APPLICATION_JSON));

        List<ConnectorManifest> catalog = client.readCatalog();

        assertThat(catalog.get(0).remoteServer()).isEqualTo(new ConnectorRemote("https://remote.example.test/mcp",
            List.of(new ConnectorRemote.Header("Authorization", "Bearer ", "api_key"))));
        assertThat(catalog.get(0).remoteServer().toString()).doesNotContain("remote.example.test");
        assertThat(catalog.get(1).remoteServer()).isNull();
        assertThat(catalog.get(2).remoteServer()).isNull();
        assertThat(catalog).extracting(ConnectorManifest::relayed).containsExactly(true, false, false, false, true, true);
        assertThat(catalog.get(4).remoteServer().open()).isTrue();
        assertThat(catalog.get(5).remoteServer().open()).as("칸이 있으면 로그인 없는 서버가 아니다").isFalse();
    }


    @Test
    @DisplayName("카탈로그에서 도구 선택 고정값을 읽고 인증 헤더의 고정값은 거절한다")
    void readsOnlyToolSelectionAsAStaticHeader() {
        String item = """
            {"id":"%s","title":"t","fields":[],"mcp_server":"remote","transport":"http",
             "remote":{"url":"https://remote.example.test/mcp","headers":[{"name":"%s","value":"search,create"}]}}
            """;
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard")).andRespond(withSuccess("[" + String.join(",",
            item.formatted("a-tools", "X-MCP-Tools"), item.formatted("b-authorization", "aUtHoRiZaTiOn"),
            item.formatted("c-key", "X-Api-Key")) + "]", MediaType.APPLICATION_JSON));

        List<ConnectorManifest> catalog = client.readCatalog();

        assertThat(catalog.get(0).remoteServer().headers())
            .containsExactly(new ConnectorRemote.Header("X-MCP-Tools", null, null, "search,create"));
        assertThat(catalog.get(1).remoteServer()).isNull();
        assertThat(catalog.get(2).remoteServer()).isNull();
    }


    @Test
    @DisplayName("확인 호출은 값과 통로 주소를, 로컬 설치는 값 받기 주소를, 원격 설치는 값을 본문에 넣는다")
    void callAndBindBodies() {
        server.expect(requestTo(BASE + "/api/connectors/" + DEMO + "/call"))
            .andExpect(content().json("{\"tool\":\"list_scopes\",\"values\":{\"token\":\"" + SECRET + "\"},"
                + "\"oauth_token_url\":\"https://cp.example.test/t\"}", true))
            .andRespond(withSuccess("{\"ok\":true,\"result\":{}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors")).andExpect(method(HttpMethod.PUT))
            .andExpect(content().json("{\"bind\":{\"vault\":\"c1\",\"values_url\":\"https://cp.example.test/v\"}}"))
            .andRespond(withSuccess(installed(), MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors")).andExpect(method(HttpMethod.PUT))
            .andExpect(content().json("{\"bind\":{\"vault\":\"c1\",\"values\":{\"token\":\"" + SECRET + "\"}}}"))
            .andRespond(withSuccess(installed(), MediaType.APPLICATION_JSON));

        assertThat(client.call(DEMO, "list_scopes", Map.of("token", SECRET), "https://cp.example.test/t").ok()).isTrue();
        client.bindConnector(PROFILE, DEMO, "c1", "alice", null, false, new BindValues("https://cp.example.test/v", null));
        client.bindConnector(PROFILE, DEMO, "c1", "alice", null, false, new BindValues(null, Map.of("token", SECRET)));
        server.verify();
        server.reset();
        String relay = "https://cp.example.test/internal/connector-relay/r1.c2ln";
        server.expect(requestTo(BASE + "/api/connectors")).andExpect(method(HttpMethod.PUT))
            .andExpect(jsonPath("$.bind.relay_url").value(relay))
            .andExpect(jsonPath("$.bind.values").doesNotExist())
            .andExpect(jsonPath("$.bind.values_url").doesNotExist())
            .andRespond(withSuccess(installed(), MediaType.APPLICATION_JSON));
        client.bindConnector(PROFILE, DEMO, "c1", "alice", null, false, BindValues.relay(relay));
        server.verify();
        assertThat(BindValues.relay(relay).toString()).doesNotContain("connector-relay");
        assertThat(new BindValues(null, Map.of("token", SECRET)).toString()).doesNotContain(SECRET);
    }


    @Test
    @DisplayName("승인 실행은 그 바인딩의 연결 값을 본문에 넣고, 값이 없는 바인딩은 지금처럼 값 없이 보낸다")
    void executeCarriesBindingValues() {
        server.expect(requestTo(BASE + "/api/connectors/" + DEMO + "/execute"))
            .andExpect(content().json("{\"profile\":\"user-demo\",\"values\":{\"token\":\"" + SECRET + "\"},"
                + "\"oauth_token_url\":\"https://cp.example.test/internal/connector-token/k1\"}"))
            .andRespond(withSuccess("{\"ok\":true,\"result\":{}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors/" + DEMO + "/execute"))
            .andExpect(request -> assertThat(request.getBody().toString()).doesNotContain("values"))
            .andRespond(withSuccess("{\"ok\":true,\"result\":{}}", MediaType.APPLICATION_JSON));

        client.execute(PROFILE, DEMO, "mcp__demo__write", "{\"text\":\"a\"}");
        client.execute("other-profile", DEMO, "mcp__demo__write", "{\"text\":\"a\"}");
        server.verify();
    }


    @Test
    @DisplayName("사건 감지 조회도 그 바인딩의 연결 값을 본문에 넣는다")
    void eventsCarryBindingValues() {
        HttpHermesEventFeedClient feed = new HttpHermesEventFeedClient(PROPERTIES,
            new StaticListableBeanFactory(Map.of("source", SOURCE)).getBeanProvider(ConnectorRequestValuesSource.class));
        ReflectionTestUtils.setField(feed, "client", rest);
        server.expect(requestTo(BASE + "/api/connectors/" + DEMO + "/events"))
            .andExpect(content().json("{\"profile\":\"user-demo\",\"since\":0,\"values\":{\"token\":\"" + SECRET + "\"}}"))
            .andRespond(withSuccess("{\"ok\":true,\"items\":[],\"truncated\":false}", MediaType.APPLICATION_JSON));

        assertThat(feed.listEvents(DEMO, PROFILE, Instant.EPOCH, List.of()).error()).isNull();
        server.verify();
    }


    private static String installed() {
        return "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":true,\"changed\":false,\"restart_required\":false}";
    }
}

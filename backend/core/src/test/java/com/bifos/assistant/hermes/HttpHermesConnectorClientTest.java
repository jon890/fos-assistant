package com.bifos.assistant.hermes;

import com.bifos.assistant.hermes.domain.ConnectorSnapshotCapabilities;
import com.bifos.assistant.hermes.application.dto.ConnectorProbeFailure;
import com.bifos.assistant.hermes.application.port.ConnectorExecutionUnknown;
import com.bifos.assistant.hermes.application.port.DashboardCallFailed;
import com.bifos.assistant.hermes.application.port.ConnectorInstallConflict;
import com.bifos.assistant.hermes.application.port.ConnectorProfileRejected;
import com.bifos.assistant.hermes.application.port.ConnectorSandboxUnavailable;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.infra.HttpHermesConnectorClient;
import com.bifos.assistant.hermes.infra.SandboxAttachmentDirectory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.bifos.assistant.hermes.application.port.HermesConnectorClient.InstallResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.ProbeResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient.SkippedSkill;
import com.bifos.assistant.hermes.domain.CallResult;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.hermes.domain.ConnectorCompanion;
import com.bifos.assistant.hermes.domain.ConnectorErrorDetail;
import com.bifos.assistant.hermes.domain.ConnectorField;
import com.bifos.assistant.hermes.domain.ConnectorFieldGuide;
import com.bifos.assistant.hermes.domain.ConnectorFieldOptions;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration;
import com.bifos.assistant.hermes.domain.ConnectorOAuthDeclaration.AppScope;
import com.bifos.assistant.hermes.domain.ConnectorRecovery;
import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.hermes.domain.ConnectorUnknownDetail;
import com.bifos.assistant.hermes.domain.ConnectorUseCase;
import com.bifos.assistant.testsupport.TestHermesProperties;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@ExtendWith(OutputCaptureExtension.class)
class HttpHermesConnectorClientTest {
    private static final String BASE = "https://dashboard.example.test";
    private static final String DEMO = "demo-notes";
    private static final String PROFILE = "user-demo";
    private static final String TOKEN = "demo_ok_0123456789";
    private static final String CATALOG = """
            [{"id":"demo-notes","title":"검사용 메모","description":"검사에서만 쓰는 커넥터입니다.",
              "fields":[
                {"key":"token","env":"DEMO_TOKEN","label":"토큰","description":"검사용 토큰입니다.",
                 "secret":true,"required":true,"pattern":"^demo_[a-z]+_[0-9]{10}$"},
                {"key":"scope","env":"DEMO_SCOPE","label":"범위","required":false,
                 "options":{"tool":"list_scopes","items":"scopes","value":"id","label":"name",
                            "auto_select_single":true}}],
              "verify":{"tool":"list_scopes"},"mcp_server":"demo"}]
            """;
    private HttpHermesConnectorClient client;
    private MockRestServiceServer server;

    @TempDir
    Path attachmentRoot;


    @BeforeEach
    void setUp() {
        var builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        client = new HttpHermesConnectorClient(
            TestHermesProperties.of("unused", BASE, "test-dashboard-token", BASE),
            new SandboxAttachmentDirectory(attachmentRoot.toString()));
        ReflectionTestUtils.setField(client, "client", builder.build());
        // 실행 경로는 읽기 제한이 다른 클라이언트를 쓴다. 같은 대역 서버에 붙인다.
        ReflectionTestUtils.setField(client, "executeClient", builder.build());
        ReflectionTestUtils.setField(client, "prepareClient", builder.build());
    }


    @Test
    @DisplayName("실제 Python producer의 Gmail 카탈로그 인자 이름을 읽는다")
    void readsArgumentLabelsFromPythonCatalog() throws Exception {
        String raw = Files.readString(Path.of("../test/resources/connector-argument-catalog.json"));
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(raw, MediaType.APPLICATION_JSON));
        List<ConnectorManifest> catalog = client.readCatalog();
        assertThat(catalog).extracting(ConnectorManifest::id).containsExactly("gmail");
        assertThat(catalog.getFirst().tools().stream().filter(tool -> tool.name().equals("send_message"))
            .findFirst().orElseThrow().argLabels()).containsEntry("to", "받는 사람");
        server.verify();
    }


    @Test
    @DisplayName("잘못된 인자 표시 이름만 버리고 도구 정책과 카탈로그는 유지한다")
    void dropsMalformedArgumentLabelsWithoutDroppingCatalog() {
        String tail = "\"mcp_server\":\"demo\"";
        String policies = ",\"schema\":2,\"tools\":{"
            + "\"valid\":{\"risk\":\"WRITE\",\"arg_labels\":{\"to\":\"받는 사람\"}},"
            + "\"nested\":{\"risk\":\"WRITE\",\"arg_labels\":{\"to\":{}}},"
            + "\"array\":{\"risk\":\"WRITE\",\"arg_labels\":[]},"
            + "\"old\":{\"risk\":\"WRITE\"}}";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(CATALOG.replace(tail, tail + policies), MediaType.APPLICATION_JSON));
        List<ConnectorTool> tools = client.readCatalog().getFirst().tools();
        assertThat(tools).extracting(ConnectorTool::argLabels)
            .containsExactly(Map.of("to", "받는 사람"), Map.of(), Map.of(), Map.of());
        assertThat(tools).extracting(ConnectorTool::risk).containsOnly("WRITE");
        server.verify();
    }


    @Test
    @DisplayName("원격 플러그인의 OAuth 선언은 대신할 칸이 비어 있어야 하고, client ID 칸은 선언한 칸일 때만 읽는다")
    void readsRemoteOAuthAndClientIdField() {
        String item = CATALOG.strip().substring(1, CATALOG.strip().length() - 1);
        String local = item.replace("\"mcp_server\":\"demo\"", """
            "mcp_server":"demo","oauth":{"provider":"google","app_scope":"shared","fields":["token"],"client_id_field":"scope",
            "settings_url":"https://accounts.example.test/settings"}""");
        String undeclared = local.replace("\"client_id_field\":\"scope\"", "\"client_id_field\":\"undeclared\"");
        String remoteWithFields = local.replace("\"mcp_server\":\"demo\"", "\"mcp_server\":\"demo\",\"transport\":\"http\"");
        String remote = remoteWithFields.replace("\"fields\":[\"token\"],\"client_id_field\":\"scope\"", "\"fields\":[]");
        String localWithoutFields = local.replace("\"fields\":[\"token\"],\"client_id_field\":\"scope\"", "\"fields\":[]");
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard")).andRespond(withSuccess(
            "[" + String.join(",", List.of(local, remote, undeclared, remoteWithFields, localWithoutFields)) + "]", MediaType.APPLICATION_JSON));

        List<ConnectorManifest> catalog = client.readCatalog();

        assertThat(catalog.getFirst().oauth().clientIdField()).isEqualTo("scope");
        assertThat(catalog.get(1).oauth()).isEqualTo(
            new ConnectorOAuthDeclaration("google", AppScope.SHARED, List.of(), "https://accounts.example.test/settings", null));
        assertThat(catalog.get(1).remoteOAuth()).isTrue();
        assertThat(catalog.subList(2, 5)).extracting(ConnectorManifest::oauth).containsOnlyNulls();
    }


    @Test
    @DisplayName("전용 Google 앱 선언을 공유 앱으로 읽고, 원격 플러그인만 확인 도구 없이 읽는다")
    void readsDedicatedGoogleAppAndRemoteWithoutVerifyTool() {
        JsonMapper json = JsonMapper.builder().build();
        String local = CATALOG.strip().substring(1, CATALOG.strip().length() - 1).replace("\"mcp_server\":\"demo\"", """
            "mcp_server":"demo","oauth":{"provider":"google-agent","app_scope":"shared","fields":["token"],
            "settings_url":"https://accounts.example.test/settings"}""");
        String withoutVerify = json.writeValueAsString(((ObjectNode)json.readTree(local)).putNull("verify"));
        String remote = withoutVerify.replace("\"mcp_server\":\"demo\"", "\"mcp_server\":\"demo\",\"transport\":\"http\"")
            .replace("\"fields\":[\"token\"]", "\"fields\":[]");
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess("[" + local + "," + remote + "]", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess("[" + withoutVerify + "]", MediaType.APPLICATION_JSON));

        List<ConnectorManifest> catalog = client.readCatalog();

        assertThat(catalog).extracting(manifest -> manifest.oauth().provider()).containsExactly("google-agent", "google-agent");
        assertThat(catalog).extracting(manifest -> manifest.oauth().appScope()).containsOnly(AppScope.SHARED);
        assertThat(catalog.get(0).verifyTool()).isNotNull();
        assertThat(catalog.get(1).verifyTool()).isNull();
        assertThatThrownBy(client::readCatalog).as("로컬 플러그인에는 확인 도구가 있어야 한다").isInstanceOf(RuntimeException.class);
    }


    @Test
    @DisplayName("정상 OAuth 선언은 읽고 어긋난 선언만 비워 수동 입력 칸을 유지한다")
    void readsOAuthAndKeepsManualFieldsForMalformedDeclarations(CapturedOutput output) {
        String oauth = """
            "oauth":{"provider":"github","app_scope":"plugin","fields":["token"],
            "settings_url":"https://accounts.example.test/settings","install_settings_url":"https://accounts.example.test/installations"}
            """.strip();
        String item = CATALOG.strip().substring(1, CATALOG.strip().length() - 1);
        String withOAuth = item.replace("\"mcp_server\":\"demo\"", "\"mcp_server\":\"demo\"," + oauth);
        String brokenFields = withOAuth.replace("\"fields\":[\"token\"]", "\"fields\":[\"undeclared\"]");
        String brokenProvider = withOAuth.replace("\"github\"", "\"provider-test-value\"");
        String brokenScope = withOAuth.replace("\"app_scope\":\"plugin\"", "\"app_scope\":\"shared\"");
        String brokenUrl = withOAuth.replace("https://accounts.example.test/settings", "javascript:alert(1)");
        String standard = withOAuth.replace("\"mcp_server\":\"demo\"", "\"mcp_server\":\"demo\",\"schema\":3");
        String nonSecret = withOAuth.replace("\"fields\":[\"token\"]", "\"fields\":[\"token\",\"scope\"]");
        String raw = "[" + String.join(",", List.of(withOAuth, nonSecret, brokenFields, brokenProvider, brokenScope, brokenUrl, standard, item))
            + "]";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(raw, MediaType.APPLICATION_JSON));

        List<ConnectorManifest> catalog = client.readCatalog();
        assertThat(catalog.getFirst().oauth()).isEqualTo(new ConnectorOAuthDeclaration(
            "github", AppScope.PLUGIN, List.of("token"),
            "https://accounts.example.test/settings", "https://accounts.example.test/installations"));
        // 비밀 아닌 칸(scope)도 단추가 대신할 수 있다. 공유 Google 앱의 client ID 가 그런 칸이다.
        assertThat(catalog.get(1).oauth().fields()).containsExactly("token", "scope");
        assertThat(catalog.subList(2, catalog.size())).allSatisfy(manifest -> {
            assertThat(manifest.oauth()).isNull();
            assertThat(manifest.fields()).extracting(ConnectorField::key).containsExactly("token", "scope");
        });
        assertThat(output.getAll()).contains(
            "connector demo-notes OAuth 선언을 읽지 못했다: 지원하지 않는 제공자다",
            "제공자의 앱 범위와 app_scope 가 맞지 않는다",
            "fields 는 로컬이면 겹치지 않는 선언 칸 목록이고 원격이면 비어 있어야 한다",
            "설정 주소는 올바른 HTTPS 주소여야 한다",
            "표준 플러그인은 단추 연결을 선언할 수 없다")
            .doesNotContain("provider-test-value", "javascript:alert(1)");
        server.verify();
    }


    @Test
    @DisplayName("snapshot 다섯 필드와 compile 전용 capability를 읽고 옛 생성자를 보존한다")
    void readsCompileOnlySnapshotDeclaration() {
        String declaration = "\"snapshot\":{\"protocol\":\"content-snapshot-v1\",\"compile_tool\":\"compile_snapshot\","
            + "\"start_tool\":\"start_snapshot\",\"status_tool\":\"status_snapshot\","
            + "\"capabilities\":{\"compile\":true,\"start\":false,\"status\":false}}";
        String tail = "\"mcp_server\":\"demo\"";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard")).andRespond(withSuccess(CATALOG, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(CATALOG.replace(tail, tail + "," + declaration), MediaType.APPLICATION_JSON));
        for (String broken : List.of(declaration.replace("\"compile\":true", "\"compile\":false"),
            declaration.replace("\"status\":false", "\"status\":true"),
            declaration.replace("\"compile_snapshot\"", "\"start_snapshot\""),
            declaration.replace(",\"status\":false", ""))) {
            server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
                .andRespond(withSuccess(CATALOG.replace(tail, tail + "," + broken), MediaType.APPLICATION_JSON));
        }
        assertThat(client.readCatalog().getFirst().snapshot()).isNull();
        var current = client.readCatalog().getFirst();
        assertThat(current.snapshot().capabilities()).isEqualTo(new ConnectorSnapshotCapabilities(true, false, false));
        var old = new ConnectorManifest(current.id(), current.title(), current.description(), current.fields(), current.verifyTool(),
            current.mcpServer(), current.schema(), current.tools(), current.skills(),
            current.appearance(), current.singleBinding(), current.ownerBrowser(), current.ownerBrowserLoginUrl(),
            current.executionGuard(), current.executionGuardManifestSha256());
        assertThat(old.snapshot()).isNull();
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(client::readCatalog).isInstanceOf(IllegalStateException.class);
        }
        server.verify();
    }


    @Test
    @DisplayName("바인딩 보호 맥락은 선택 본문으로 전달하고 옛 상태의 누락은 미지원이다")
    void bindingGuardIsOptionalAndOldStateIsUnsupported() {
        var guard = JsonMapper.builder().build().readTree("""
                {"v":1,"protocol":"approval-claim-v2","bindingId":"14","connectionId":"13",
                 "connectionUpdatedAt":"2026-10-10T00:00:00Z","manifestSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}
                """);
        server.expect(requestTo(BASE + "/api/connectors"))
            .andExpect(content().json("""
                        {"profile":"user-demo","plugin":"demo-notes","enabled":true,"sandbox_owner":"owner",
                         "bind":{"vault":"c1","guard":{"v":1,"protocol":"approval-claim-v2","bindingId":"14","connectionId":"13",
                         "connectionUpdatedAt":"2026-10-10T00:00:00Z","manifestSha256":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}}}
                        """, JsonCompareMode.STRICT))
            .andRespond(withSuccess("""
                        {"profile":"user-demo","plugin":"demo-notes","enabled":true,"restart_required":false}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors?profile=" + PROFILE))
            .andRespond(withSuccess("""
                        {"profile":"user-demo","connectors":[{"plugin":"demo-notes","enabled":true,"configured":true,"mode":"bind"}]}
                        """, MediaType.APPLICATION_JSON));
        client.bindConnector(PROFILE, DEMO, "c1", "owner", guard);
        assertThat(client.readConnector(PROFILE, DEMO)
            .executionGuard()
            .path("state")
            .stringValue())
                .isEqualTo("unsupported");
        server.verify();
    }


    @Test
    @DisplayName("보호 선언은 원형으로 전달하고 같은 manifest의 SHA-256도 보존한다")
    void preservesExecutionGuardWithoutCoercion() {
        String manifestSha256 = "a".repeat(64);
        String raw = CATALOG.replace(
            "\"mcp_server\":\"demo\"",
            "\"mcp_server\":\"demo\"," + "\"execution_guard\":{\"protocol\":false,\"extra\":7},"
                + "\"execution_guard_manifest_sha256\":\"" + manifestSha256 + "\"");
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(raw, MediaType.APPLICATION_JSON));
        ConnectorManifest manifest = client.readCatalog().getFirst();
        var guard = manifest.executionGuard();
        assertThat(guard.propertyNames()).containsExactlyInAnyOrder("protocol", "extra");
        assertThat(guard.get("protocol").isBoolean()).isTrue();
        assertThat(guard.get("extra").intValue()).isEqualTo(7);
        assertThat(manifest.executionGuardManifestSha256()).isEqualTo(manifestSha256);
        server.verify();
    }


    @Test
    @DisplayName("카탈로그와 보호 선언의 중복 키 및 뒤따르는 JSON을 원문 파싱에서 거절한다")
    void rejectsDuplicateAndTrailingCatalogJson() {
        for (String raw : new String[] {
            CATALOG + "[]",
            CATALOG.replace(
                "\"mcp_server\":\"demo\"",
                "\"mcp_server\":\"demo\",\"execution_guard\":{\"protocol\":1,\"protocol\":2}")
        }) {
            server.reset();
            server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
                .andRespond(withSuccess(raw, MediaType.APPLICATION_JSON));
            assertThatThrownBy(client::readCatalog)
                .isInstanceOf(IllegalStateException.class)
                .hasNoCause();
        }
    }


    @Test
    @DisplayName("옛 카탈로그의 보호 선언 누락은 null로 남는다")
    void preservesMissingExecutionGuardAsUnsupported() {
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(CATALOG, MediaType.APPLICATION_JSON));
        ConnectorManifest manifest = client.readCatalog().getFirst();
        assertThat(manifest.executionGuard()).isNull();
        assertThat(manifest.executionGuardManifestSha256()).isNull();
    }


    @DisplayName("카탈로그에서 칸의 env, 선택지, 확인 도구, MCP 서버 이름을 읽는다")
    @Test
    void readsCatalogWithEnvOptionsVerifyToolAndMcpServer() {
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andExpect(method(HttpMethod.GET))
            .andExpect(header("Authorization", "Bearer test-dashboard-token"))
            .andRespond(withSuccess(CATALOG, MediaType.APPLICATION_JSON));

        List<ConnectorManifest> catalog = client.readCatalog();

        assertThat(catalog)
            .containsExactly(new ConnectorManifest(
                DEMO,
                "검사용 메모",
                "검사에서만 쓰는 커넥터입니다.",
                List.of(
                    new ConnectorField(
                        "token",
                        "DEMO_TOKEN",
                        "토큰",
                        "검사용 토큰입니다.",
                        true,
                        true,
                        "^demo_[a-z]+_[0-9]{10}$",
                        null),
                    new ConnectorField(
                        "scope",
                        "DEMO_SCOPE",
                        "범위",
                        "",
                        false,
                        false,
                        null,
                        new ConnectorFieldOptions("list_scopes", "scopes", "id", "name", true))),
                "list_scopes",
                "demo",
                1,
                List.of()));
        server.verify();
    }


    @DisplayName("칸의 만드는 방법을 읽고, https 가 아니거나 글이 비었거나 길면 그 칸의 방법만 버린다")
    @Test
    void readsFieldGuideAndDropsOnlyBrokenOne() {
        String long201 = "가".repeat(201);
        String catalog = """
            [{"id":"demo-notes","title":"검사용 메모","description":"",
              "fields":[
                {"key":"a","env":"DEMO_A","label":"A","secret":true,
                 "guide":{"url":"https://example.com/tokens/new","text":"읽기 권한만 고른다"}},
                {"key":"b","env":"DEMO_B","label":"B","guide":{"url":"http://example.com/tokens","text":"글"}},
                {"key":"c","env":"DEMO_C","label":"C","guide":{"url":"https://example.com/tokens","text":" "}},
                {"key":"d","env":"DEMO_D","label":"D","guide":{"url":"https://example.com/tokens","text":"%s"}},
                {"key":"e","env":"DEMO_E","label":"E","guide":"https://example.com/tokens"}],
              "verify":{"tool":"list_scopes"},"mcp_server":"demo"}]
            """.formatted(long201);
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(catalog, MediaType.APPLICATION_JSON));

        List<ConnectorField> fields = client.readCatalog().getFirst().fields();

        assertThat(fields).extracting(ConnectorField::key).containsExactly("a", "b", "c", "d", "e");
        assertThat(fields.getFirst().guide()).isEqualTo(new ConnectorFieldGuide("https://example.com/tokens/new", "읽기 권한만 고른다"));
        assertThat(fields.subList(1, 5)).allSatisfy(field -> assertThat(field.guide()).isNull());
        server.verify();
    }


    @DisplayName("카탈로그의 아이콘과 링크를 읽고, 칸이 없는 옛 응답은 둘 다 비우고, 틀린 아이콘은 그 칸만 버린다")
    @Test
    void readsIconAndLinkAndDropsOnlyTheBrokenField() {
        String url = BASE + "/api/connectors/catalog?include=standard";
        String tail = "\"mcp_server\":\"demo\"";
        String svg = Base64.getEncoder()
            .encodeToString("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes(StandardCharsets.UTF_8));
        String script = Base64.getEncoder().encodeToString("<svg><script/></svg>".getBytes(StandardCharsets.UTF_8));
        String link = ",\"link\":\"https://notes.example.test/\"";
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"icon\":{\"media_type\":\"image/svg+xml\",\"data\":\"" + svg + "\"}" + link),
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(CATALOG, MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"icon\":{\"media_type\":\"image/svg+xml\",\"data\":\"" + script + "\"}"
                        + link),
                MediaType.APPLICATION_JSON));

        ConnectorManifest declared = client.readCatalog().get(0);
        ConnectorManifest old = client.readCatalog().get(0);
        List<ConnectorManifest> broken = client.readCatalog();

        assertThat(declared.appearance())
            .isEqualTo(new ConnectorAppearance("data:image/svg+xml;base64," + svg, "https://notes.example.test/"));
        assertThat(old.appearance()).isEqualTo(ConnectorAppearance.NONE);
        assertThat(broken).extracting(ConnectorManifest::id).containsExactly(DEMO);
        assertThat(broken.get(0).appearance()).isEqualTo(new ConnectorAppearance(null, "https://notes.example.test/"));
        server.verify();
    }


    @DisplayName("HTTP 카탈로그의 두 링크를 독립 검증하고 기존 정책과 구버전 응답을 유지한다")
    @Test
    void readsReadmeAndProjectFromHttpCatalog() {
        String catalog = CATALOG.replace("\"items\":\"scopes\"", "\"items\":\"result.scopes\"")
            .replace("\"value\":\"id\"", "\"value\":\"identity.id\"")
            .replace("\"label\":\"name\"", "\"label\":\"display.name\"");
        String tail = "\"mcp_server\":\"demo\"";
        String metadata = ",\"link\":\"http://invalid.example.test/\",\"readme_url\":\"https://example.com/README.md\",\"link_kind\":\"project\"";
        String guard = ",\"execution_guard\":{\"protocol\":false,\"extra\":7},"
            + "\"execution_guard_manifest_sha256\":\"" + "a".repeat(64) + "\"";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(catalog.replace(tail, tail + metadata + guard), MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(catalog, MediaType.APPLICATION_JSON));
        ConnectorManifest read = client.readCatalog().get(0);
        ConnectorManifest legacy = client.readCatalog().get(0);
        assertThat(read.appearance()).isEqualTo(new ConnectorAppearance(null, null, "https://example.com/README.md", "project"));
        assertThat(read.tools()).isEqualTo(legacy.tools());
        assertThat(read.fields()).isEqualTo(legacy.fields());
        var options = read.fields().get(1).options();
        assertThat(options.items()).isEqualTo("result.scopes");
        assertThat(options.value()).isEqualTo("identity.id");
        assertThat(options.label()).isEqualTo("display.name");
        assertThat(read.executionGuard().get("protocol").isBoolean()).isTrue();
        assertThat(read.executionGuard().propertyNames()).containsExactlyInAnyOrder("protocol", "extra");
        assertThat(read.executionGuardManifestSha256()).isEqualTo("a".repeat(64));
        assertThat(legacy.executionGuard()).isNull();
        assertThat(legacy.executionGuardManifestSha256()).isNull();
        assertThat(legacy.appearance()).isEqualTo(ConnectorAppearance.NONE);
        server.verify();
    }


    @DisplayName("카탈로그의 owned_sites 를 소문자로 읽고 호스트 모양이 아닌 항목은 버리며, 칸이 없거나 모양이 틀리면 빈 목록이다")
    @Test
    void readsOwnedSites() {
        String url = BASE + "/api/connectors/catalog?include=standard";
        String tail = "\"mcp_server\":\"demo\"";
        server.expect(requestTo(url))
            .andRespond(withSuccess(CATALOG.replace(tail, tail + ",\"owned_sites\":[\"Mail.Google.com\",1,\"com\",\"tossinvest.com\"]"),
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(CATALOG, MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(CATALOG.replace(tail, tail + ",\"owned_sites\":\"mail.google.com\""), MediaType.APPLICATION_JSON));

        assertThat(client.readCatalog().get(0).ownedSites()).containsExactly("mail.google.com", "tossinvest.com");
        assertThat(client.readCatalog().get(0).ownedSites()).isEmpty();
        assertThat(client.readCatalog().get(0).ownedSites()).isEmpty();
        server.verify();
    }


    @DisplayName("카탈로그의 owner_browser 와 로그인 주소를 읽고, 칸이 없는 옛 카탈로그는 거짓과 null 이며 https 가 아닌 주소는 버린다")
    @Test
    void readsOwnerBrowserAndLoginUrl() {
        String url = BASE + "/api/connectors/catalog?include=standard";
        String tail = "\"mcp_server\":\"demo\"";
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"owner_browser\":true,"
                        + "\"owner_browser_login_url\":\"https://login.example.test/sign-in\""),
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(CATALOG, MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"owner_browser\":true,"
                        + "\"owner_browser_login_url\":\"http://login.example.test/\""),
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                CATALOG.replace(tail, tail + ",\"owner_browser\":\"true\""), MediaType.APPLICATION_JSON));

        ConnectorManifest declared = client.readCatalog().get(0);
        ConnectorManifest old = client.readCatalog().get(0);
        ConnectorManifest plainHttp = client.readCatalog().get(0);

        assertThat(declared.ownerBrowser()).isTrue();
        assertThat(declared.ownerBrowserLoginUrl()).isEqualTo("https://login.example.test/sign-in");
        assertThat(old.ownerBrowser()).isFalse();
        assertThat(old.ownerBrowserLoginUrl()).isNull();
        assertThat(plainHttp.ownerBrowser()).isTrue();
        assertThat(plainHttp.ownerBrowserLoginUrl()).isNull();
        assertThatThrownBy(() -> client.readCatalog()).isInstanceOf(IllegalStateException.class);
        server.verify();
    }


    @DisplayName("카탈로그의 single_binding 을 읽고, 칸이 없으면 거짓이며 boolean 이 아니면 거절한다")
    @Test
    void readsDeclaredSingleBinding() {
        String url = BASE + "/api/connectors/catalog?include=standard";
        String tail = "\"mcp_server\":\"demo\"";
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                CATALOG.replace(tail, tail + ",\"single_binding\":true"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(CATALOG, MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                CATALOG.replace(tail, tail + ",\"single_binding\":\"true\""), MediaType.APPLICATION_JSON));

        assertThat(client.readCatalog().get(0).singleBinding()).isTrue();
        assertThat(client.readCatalog().get(0).singleBinding()).isFalse();
        assertThatThrownBy(() -> client.readCatalog()).isInstanceOf(IllegalStateException.class);
        server.verify();
    }


    @DisplayName("start_use_case 는 같은 항목의 사례를 가리킬 때만 읽고, 없는 id 나 선언이 없으면 null 이다")
    @Test
    void readsStartUseCase() {
        String url = BASE + "/api/connectors/catalog?include=standard";
        String tail = "\"mcp_server\":\"demo\"";
        String cases = ",\"use_cases\":[{\"id\":\"first\",\"title\":\"첫째\",\"prompt\":\"첫째 일을 해 줘\"}]";
        server.expect(requestTo(url)).andRespond(withSuccess(
            CATALOG.replace(tail, tail + cases + ",\"start_use_case\":\"first\""), MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(
            CATALOG.replace(tail, tail + cases + ",\"start_use_case\":\"missing\""), MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(CATALOG.replace(tail, tail + cases), MediaType.APPLICATION_JSON));

        assertThat(client.readCatalog().get(0).startUseCase())
            .isEqualTo(new ConnectorUseCase("first", "첫째", "첫째 일을 해 줘", null, null, null));
        assertThat(client.readCatalog().get(0).startUseCase()).isNull();
        assertThat(client.readCatalog().get(0).startUseCase()).isNull();
        server.verify();
    }


    @DisplayName("companions 는 선언 순서로 읽고, 규칙을 하나라도 어기면 칸 전체를 버리며, 선언이 없으면 빈 목록이다")
    @Test
    void readsCompanions() {
        String url = BASE + "/api/connectors/catalog?include=standard";
        String tail = "\"mcp_server\":\"demo\"";
        String first = "{\"id\":\"other-1\",\"reason\":\"%s\"}".formatted("가".repeat(80));
        String second = "{\"id\":\"other-2\",\"reason\":\"둘째 까닭\"}";
        String six = IntStream.range(0, 6).mapToObj(index -> "{\"id\":\"more-" + index + "\",\"reason\":\"까닭\"}")
            .collect(Collectors.joining(",", "[", "]"));
        List<String> wrong = List.of(
            "null", "\"other-1\"", second, "[\"other-2\"]", "[" + second + "," + second + "]",
            "[{\"id\":\"demo-notes\",\"reason\":\"자기 자신\"}]", "[" + second + ",{\"id\":\"other-3\"}]",
            "[{\"id\":\"other-3\",\"reason\":\" \"}]", "[{\"id\":\"other-3\",\"reason\":\"%s\"}]".formatted("가".repeat(81)), six);
        server.expect(requestTo(url)).andRespond(withSuccess(
            CATALOG.replace(tail, tail + ",\"companions\":[" + first + "," + second + "]"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(CATALOG, MediaType.APPLICATION_JSON));
        for (String declared : wrong) {
            server.expect(requestTo(url)).andRespond(withSuccess(
                CATALOG.replace(tail, tail + ",\"companions\":" + declared), MediaType.APPLICATION_JSON));
        }

        assertThat(client.readCatalog().get(0).companions()).containsExactly(
            new ConnectorCompanion("other-1", "가".repeat(80)), new ConnectorCompanion("other-2", "둘째 까닭"));
        assertThat(client.readCatalog().get(0).companions()).isEmpty();
        for (String declared : wrong) {
            assertThat(client.readCatalog().get(0).companions()).as(declared).isEmpty();
        }
        server.verify();
    }


    @DisplayName("사례의 steps 는 앞뒤 빈칸을 지워 읽고, 칸이 없으면 빈 목록이며, 1개나 5개, 빈 배열, null, 41자, 문자열 아님이면 그 사례만 뺀다")
    @Test
    void readsUseCaseSteps() {
        String url = BASE + "/api/connectors/catalog?include=standard";
        String tail = "\"mcp_server\":\"demo\"";
        String longStep = "가".repeat(41);
        server.expect(requestTo(url)).andRespond(withSuccess(CATALOG.replace(tail, tail + ",\"use_cases\":["
            + "{\"id\":\"two\",\"title\":\"둘\",\"prompt\":\"글\",\"steps\":[\" 물건 정하기 \",\"찾기\"]},"
            + "{\"id\":\"none\",\"title\":\"없음\",\"prompt\":\"글\"},"
            + "{\"id\":\"one\",\"title\":\"하나\",\"prompt\":\"글\",\"steps\":[\"하나\"]},"
            + "{\"id\":\"five\",\"title\":\"다섯\",\"prompt\":\"글\",\"steps\":[\"가\",\"나\",\"다\",\"라\",\"마\"]},"
            + "{\"id\":\"long\",\"title\":\"긴\",\"prompt\":\"글\",\"steps\":[\"가\",\"" + longStep + "\"]},"
            + "{\"id\":\"number\",\"title\":\"숫자\",\"prompt\":\"글\",\"steps\":[\"가\",2]},"
            + "{\"id\":\"empty\",\"title\":\"빈\",\"prompt\":\"글\",\"steps\":[]},"
            + "{\"id\":\"null\",\"title\":\"널\",\"prompt\":\"글\",\"steps\":null},"
            + "{\"id\":\"text\",\"title\":\"글자\",\"prompt\":\"글\",\"steps\":\"가, 나\"}]"),
            MediaType.APPLICATION_JSON));

        assertThat(client.readCatalog().get(0).useCases()).containsExactly(
            new ConnectorUseCase("two", "둘", "글", null, null, null, List.of("물건 정하기", "찾기")),
            new ConnectorUseCase("none", "없음", "글", null, null, null, List.of()));
        server.verify();
    }


    @DisplayName("agent_skills 가운데 sandbox_env 가 빈 목록이 아닌 스킬이 있으면 셸이 필요한 플러그인이고, 모양이 틀리면 아니다")
    @Test
    void readsNeedsShellFromAgentSkills() {
        String url = BASE + "/api/connectors/catalog?include=standard";
        String tail = "\"mcp_server\":\"demo\"";
        server.expect(requestTo(url)).andRespond(withSuccess(CATALOG.replace(tail, tail
            + ",\"agent_skills\":[{\"name\":\"a\",\"sandbox_env\":[]},{\"name\":\"b\",\"sandbox_env\":[\"CLAUDE_PLUGIN_ROOT\"]}]"),
            MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(CATALOG.replace(tail, tail
            + ",\"agent_skills\":[{\"name\":\"a\",\"sandbox_env\":[]}]"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(CATALOG.replace(tail, tail
            + ",\"agent_skills\":{\"name\":\"a\"}"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(CATALOG, MediaType.APPLICATION_JSON));

        assertThat(client.readCatalog().get(0).needsShell()).isTrue();
        assertThat(client.readCatalog().get(0).needsShell()).isFalse();
        assertThat(client.readCatalog().get(0).needsShell()).isFalse();
        assertThat(client.readCatalog().get(0).needsShell()).isFalse();
        server.verify();
    }


    @DisplayName("카탈로그의 use_cases 를 순서대로 읽고, 칸이 없으면 빈 목록이며 필수 칸이 빈 사례만 뺀다")
    @Test
    void readsDeclaredUseCases() {
        String url = BASE + "/api/connectors/catalog?include=standard";
        String tail = "\"mcp_server\":\"demo\"";
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                CATALOG.replace(tail, tail + ",\"use_cases\":["
                    + "{\"id\":\"first\",\"title\":\"첫째\",\"prompt\":\"첫째 일을 해 줘\",\"description\":\"설명\",\"category\":\"mail\",\"icon\":\"inbox\"},"
                    + "{\"id\":\"broken\",\"title\":\"\",\"prompt\":\"글\"},"
                    + "\"글\","
                    + "{\"id\":\"second\",\"title\":\"둘째\",\"prompt\":\"둘째 일을 해 줘\"}]"),
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(CATALOG, MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(CATALOG.replace(tail, tail + ",\"use_cases\":{}"), MediaType.APPLICATION_JSON));

        assertThat(client.readCatalog().get(0).useCases()).containsExactly(
            new ConnectorUseCase("first", "첫째", "첫째 일을 해 줘", "설명", "mail", "inbox"),
            new ConnectorUseCase("second", "둘째", "둘째 일을 해 줘", null, null, null));
        assertThat(client.readCatalog().get(0).useCases()).isEmpty();
        assertThat(client.readCatalog().get(0).useCases()).isEmpty();
        server.verify();
    }


    @DisplayName("카탈로그의 schema 와 tools 를 받은 글자 그대로 읽고, title 이 없으면 null 이다")
    @Test
    void readsSchemaAndToolPolicies() {
        String tail = "\"mcp_server\":\"demo\"";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"schema\":2,\"tools\":{"
                        + "\"list_scopes\":{\"risk\":\"READ\",\"approval\":\"none\"},"
                        + "\"write_note\":{\"risk\":\"WRITE\",\"approval\":\"required\","
                        + "\"title\":\"메모 쓰기\"},"
                        + "\"odd\":{\"risk\":\"UNKNOWN\"}}"),
                MediaType.APPLICATION_JSON));

        ConnectorManifest declared = client.readCatalog().get(0);

        assertThat(declared.schema()).isEqualTo(2);
        assertThat(declared.tools())
            .containsExactly(
                new ConnectorTool("list_scopes", "READ", "none", null, null),
                new ConnectorTool("write_note", "WRITE", "required", "메모 쓰기", null),
                // 모르는 위험도와 빠진 승인 방식은 여기서 거르지 않는다. 받는 쪽이 그 커넥터만 뺀다.
                new ConnectorTool("odd", "UNKNOWN", null, null, null));
        server.verify();
    }


    @DisplayName("도구의 grant 는 칸이 없으면 null, boolean 이면 그 값이고 그 밖의 모양은 거짓으로 읽는다")
    @Test
    void readsGrantOfToolPolicies() {
        String tail = "\"mcp_server\":\"demo\"";
        String required = "{\"risk\":\"WRITE\",\"approval\":\"required\"";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"schema\":2,\"tools\":{"
                        + "\"absent\":" + required + "},"
                        + "\"open\":" + required + ",\"grant\":true},"
                        + "\"closed\":" + required + ",\"grant\":false},"
                        + "\"word\":" + required + ",\"grant\":\"true\"},"
                        + "\"number\":" + required + ",\"grant\":1},"
                        + "\"empty\":" + required + ",\"grant\":null}}"),
                MediaType.APPLICATION_JSON));

        ConnectorManifest declared = client.readCatalog().get(0);

        assertThat(declared.tools())
            .extracting(ConnectorTool::name, ConnectorTool::grant)
            .containsExactly(
                tuple("absent", null),
                tuple("open", true),
                tuple("closed", false),
                // 읽을 수 없는 선언은 상시 허락을 여는 쪽으로 읽지 않는다.
                tuple("word", false),
                tuple("number", false),
                tuple("empty", false));
        server.verify();
    }


    @DisplayName("도구의 outbound 는 칸이 없으면 null, boolean 이면 그 값이고 그 밖의 모양은 참으로 읽는다")
    @Test
    void readsOutboundOfToolPolicies() {
        String tail = "\"mcp_server\":\"demo\"";
        String required = "{\"risk\":\"WRITE\",\"approval\":\"required\"";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"schema\":2,\"tools\":{"
                        + "\"absent\":" + required + "},"
                        + "\"inside\":" + required + ",\"outbound\":false},"
                        + "\"outside\":" + required + ",\"outbound\":true},"
                        + "\"word\":" + required + ",\"outbound\":\"false\"},"
                        + "\"empty\":" + required + ",\"outbound\":null}}"),
                MediaType.APPLICATION_JSON));

        ConnectorManifest declared = client.readCatalog().get(0);

        assertThat(declared.tools())
            .extracting(ConnectorTool::name, ConnectorTool::outbound)
            .containsExactly(
                tuple("absent", null),
                tuple("inside", false),
                tuple("outside", true),
                // 읽을 수 없는 선언은 대화 허락을 여는 쪽으로 읽지 않는다.
                tuple("word", true),
                tuple("empty", true));
        server.verify();
    }


    @DisplayName("도구의 conversation_grant 는 칸이 없으면 null, boolean 이면 그 값이고 그 밖의 모양은 거짓으로 읽는다")
    @Test
    void readsConversationGrantOfToolPolicies() {
        String tail = "\"mcp_server\":\"demo\"";
        String required = "{\"risk\":\"WRITE\",\"approval\":\"required\",\"outbound\":false";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"schema\":2,\"tools\":{"
                        + "\"absent\":" + required + "},"
                        + "\"open\":" + required + ",\"conversation_grant\":true},"
                        + "\"closed\":" + required + ",\"conversation_grant\":false},"
                        + "\"word\":" + required + ",\"conversation_grant\":\"true\"},"
                        + "\"empty\":" + required + ",\"conversation_grant\":null}}"),
                MediaType.APPLICATION_JSON));

        ConnectorManifest declared = client.readCatalog().get(0);

        assertThat(declared.tools())
            .extracting(ConnectorTool::name, ConnectorTool::conversationGrant)
            .containsExactly(
                tuple("absent", null),
                tuple("open", true),
                tuple("closed", false),
                // 읽을 수 없는 선언은 대화 허락을 여는 쪽으로 읽지 않는다.
                tuple("word", false),
                tuple("empty", false));
        server.verify();
    }


    @DisplayName("도구의 attended_only 는 칸이 없으면 거짓, boolean 이면 그 값이고 그 밖의 모양은 참으로 읽는다")
    @Test
    void readsAttendedOnlyOfToolPolicies() {
        String tail = "\"mcp_server\":\"demo\"";
        String read = "{\"risk\":\"READ\",\"approval\":\"none\"";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"schema\":2,\"tools\":{"
                        + "\"absent\":" + read + "},"
                        + "\"open\":" + read + ",\"attended_only\":true},"
                        + "\"closed\":" + read + ",\"attended_only\":false},"
                        + "\"word\":" + read + ",\"attended_only\":\"false\"}}"),
                MediaType.APPLICATION_JSON));

        ConnectorManifest declared = client.readCatalog().get(0);

        assertThat(declared.tools())
            .extracting(ConnectorTool::name, ConnectorTool::attendedOnly)
            // 읽을 수 없는 선언은 사람이 없는 실행에 도구를 여는 쪽으로 읽지 않는다.
            .containsExactly(tuple("absent", false), tuple("open", true), tuple("closed", false), tuple("word", true));
        server.verify();
    }


    @DisplayName("도구의 secret_arguments 는 칸이 없으면 빈 목록, 이름 배열이면 그 목록이고 읽을 수 없으면 null 이다")
    @Test
    void readsSecretArgumentsOfToolPolicies() {
        String tail = "\"mcp_server\":\"demo\"";
        String read = "{\"risk\":\"READ\",\"approval\":\"none\"";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"schema\":2,\"tools\":{"
                        + "\"absent\":" + read + "},"
                        + "\"named\":" + read + ",\"secret_arguments\":[\"approvalNumber\"]},"
                        + "\"word\":" + read + ",\"secret_arguments\":\"approvalNumber\"},"
                        + "\"number\":" + read + ",\"secret_arguments\":[1]}}"),
                MediaType.APPLICATION_JSON));

        ConnectorManifest declared = client.readCatalog().get(0);

        assertThat(declared.tools())
            .extracting(ConnectorTool::name, ConnectorTool::secretArguments)
            // 읽을 수 없는 선언을 빈 목록으로 읽으면 가리라고 한 값이 기록에 남는다.
            .containsExactly(tuple("absent", List.of()), tuple("named", List.of("approvalNumber")), tuple("word", null), tuple("number", null));
        server.verify();
    }


    @DisplayName("도구의 formula_free 는 칸이 없으면 null, 인자 이름이면 그 이름이고 읽을 수 없으면 빈 글이다")
    @Test
    void readsFormulaFreeOfToolPolicies() {
        String tail = "\"mcp_server\":\"demo\"";
        String write = "{\"risk\":\"WRITE\",\"approval\":\"none\",\"outbound\":false";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"schema\":2,\"tools\":{"
                        + "\"absent\":" + write + "},"
                        + "\"named\":" + write + ",\"formula_free\":\"values\"},"
                        + "\"nothing\":" + write + ",\"formula_free\":null},"
                        + "\"listed\":" + write + ",\"formula_free\":[\"values\"]}}"),
                MediaType.APPLICATION_JSON));

        assertThat(client.readCatalog().get(0).tools())
            .extracting(ConnectorTool::name, ConnectorTool::formulaFree)
            // 읽을 수 없는 선언을 없는 것으로 읽으면 막으라고 한 수식이 나간다.
            .containsExactly(tuple("absent", null), tuple("named", "values"), tuple("nothing", ""), tuple("listed", ""));
        server.verify();
    }


    @DisplayName("도구의 unmarked_read 는 참일 때만 참이고, 칸이 없거나 읽을 수 없으면 거짓이라 표시 없는 도구가 닫힌다")
    @Test
    void readsUnmarkedReadOfToolPolicies() {
        String tail = "\"mcp_server\":\"demo\"";
        String read = "{\"risk\":\"READ\",\"approval\":\"none\"";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"schema\":2,\"tools\":{"
                        + "\"absent\":" + read + "},"
                        + "\"open\":" + read + ",\"unmarked_read\":true},"
                        + "\"shut\":" + read + ",\"unmarked_read\":false},"
                        + "\"nothing\":" + read + ",\"unmarked_read\":null},"
                        + "\"word\":" + read + ",\"unmarked_read\":\"true\"}}"),
                MediaType.APPLICATION_JSON));

        assertThat(client.readCatalog().get(0).tools())
            .extracting(ConnectorTool::name, ConnectorTool::unmarkedRead)
            .containsExactly(tuple("absent", false), tuple("open", true), tuple("shut", false), tuple("nothing", false), tuple("word", false));
        server.verify();
    }


    @DisplayName("도구의 scheduled_write 는 모양이 맞을 때만 읽고, 칸이 없거나 모르는 값이면 닫힌 것으로 읽는다")
    @Test
    void readsScheduledWriteOfToolPolicies() {
        String write = "{\"risk\":\"WRITE\",\"approval\":\"required\",\"outbound\":false";
        String items = "\"items\":\"subjects\"";
        Map<String, String> closed = new LinkedHashMap<>();
        closed.put("bool", "true");
        closed.put("nothing", "null");
        closed.put("empty", "{}");
        closed.put("unknown_key", "{" + items + ",\"money\":true}");
        closed.put("card_text", "{" + items + ",\"ask\":\"메모를 옮기려고 해요\"}");
        closed.put("no_items", "{\"ids\":\"note_ids\",\"undone_by\":\"restore_notes\"}");
        closed.put("list_items", "{\"items\":[\"subjects\"]}");
        closed.put("path_items", "{\"items\":\"notes[].subject\"}");
        closed.put("ids_only", "{" + items + ",\"ids\":\"note_ids\"}");
        closed.put("undone_only", "{" + items + ",\"undone_by\":\"restore_notes\"}");
        closed.put("list_target", "{" + items + ",\"target\":[\"book_id\"]}");
        closed.put("null_target", "{" + items + ",\"target\":null}");
        closed.put("items_target", "{" + items + ",\"target\":\"subjects\"}");
        closed.put("ids_target", "{" + items + ",\"ids\":\"note_ids\",\"undone_by\":\"restore_notes\",\"target\":\"note_ids\"}");
        closed.put("link_only", "{" + items + ",\"target_link\":\"https://books.example.com/d/{target}\"}");
        closed.put("plain_link", "{" + items + ",\"target\":\"book_id\",\"target_link\":\"http://books.example.com/d/{target}\"}");
        closed.put("host_link", "{" + items + ",\"target\":\"book_id\",\"target_link\":\"https://{target}/d\"}");
        closed.put("same_ids", "{" + items + ",\"ids\":\"subjects\",\"undone_by\":\"restore_notes\"}");
        StringBuilder tools = new StringBuilder("\"absent\":" + write + "}"
            + ",\"create\":" + write + ",\"scheduled_write\":{" + items + "}}"
            + ",\"trash\":" + write + ",\"scheduled_write\":{" + items
            + ",\"ids\":\"note_ids\",\"undone_by\":\"restore_notes\"}}"
            + ",\"append\":" + write + ",\"scheduled_write\":{" + items + ",\"target\":\"book_id\",\"target_link\":\"https://books.example.com/d/{target}/edit\"}}");
        closed.forEach((name, value) -> tools.append(",\"" + name + "\":" + write + ",\"scheduled_write\":" + value + "}"));
        String tail = "\"mcp_server\":\"demo\"";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(CATALOG.replace(tail, tail + ",\"schema\":2,\"tools\":{" + tools + "}"), MediaType.APPLICATION_JSON));

        List<ConnectorTool> read = client.readCatalog().get(0).tools();

        assertThat(read).hasSize(4 + closed.size());
        assertThat(read)
            .filteredOn(tool -> tool.scheduledWrite() != null)
            .extracting(ConnectorTool::name, ConnectorTool::scheduledWrite)
            .containsExactly(
                tuple("create", new ConnectorScheduledWrite("subjects", null, null)),
                tuple("trash", new ConnectorScheduledWrite("subjects", "note_ids", "restore_notes")),
                tuple("append", new ConnectorScheduledWrite("subjects", null, null, "book_id", "https://books.example.com/d/{target}/edit")));
        server.verify();
    }


    @DisplayName("도구의 payment_context 는 boolean 참일 때만 참이고, 칸이 없거나 그 밖의 모양은 거짓으로 읽는다")
    @Test
    void readsPaymentContextOfToolPolicies() {
        String tail = "\"mcp_server\":\"demo\"";
        String read = "{\"risk\":\"READ\",\"approval\":\"none\"";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"schema\":2,\"tools\":{"
                        + "\"absent\":" + read + "},"
                        + "\"open\":" + read + ",\"payment_context\":true},"
                        + "\"word\":" + read + ",\"payment_context\":\"true\"}}"),
                MediaType.APPLICATION_JSON));

        ConnectorManifest declared = client.readCatalog().get(0);

        assertThat(declared.tools())
            .extracting(ConnectorTool::name, ConnectorTool::paymentContext)
            // 읽을 수 없는 선언은 맥락을 싣지 않는 쪽으로 읽는다.
            .containsExactly(tuple("absent", false), tuple("open", true), tuple("word", false));
        server.verify();
    }


    @DisplayName("도구의 pending 은 \"replace\" 일 때만 참이고, 칸이 없거나 그 밖의 값과 모양은 거짓으로 읽는다")
    @Test
    void readsPendingReplaceOfToolPolicies() {
        String tail = "\"mcp_server\":\"demo\"";
        String write = "{\"risk\":\"WRITE\",\"approval\":\"required\"";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"schema\":2,\"tools\":{"
                        + "\"absent\":" + write + "},"
                        + "\"replace\":" + write + ",\"pending\":\"replace\"},"
                        + "\"keep\":" + write + ",\"pending\":\"keep\"},"
                        + "\"flag\":" + write + ",\"pending\":true}}"),
                MediaType.APPLICATION_JSON));

        ConnectorManifest declared = client.readCatalog().get(0);

        assertThat(declared.tools())
            .extracting(ConnectorTool::name, ConnectorTool::replacesPending)
            // 읽을 수 없는 선언은 앞 카드를 닫지 않는 쪽으로 읽는다.
            .containsExactly(tuple("absent", false), tuple("replace", true), tuple("keep", false), tuple("flag", false));
        server.verify();
    }


    @DisplayName("도구의 identifiers 는 문자열 배열이면 그 순서대로 읽고, 칸이 없거나 그 밖의 모양이면 빈 목록으로 읽는다")
    @Test
    void readsIdentifiersOfToolPolicies() {
        String tail = "\"mcp_server\":\"demo\"";
        String required = "{\"risk\":\"WRITE\",\"approval\":\"required\"";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(
                CATALOG.replace(
                    tail,
                    tail + ",\"schema\":2,\"tools\":{"
                        + "\"absent\":" + required + "},"
                        + "\"listed\":" + required + ",\"identifiers\":[\"filter_id\",\"label\"]},"
                        + "\"word\":" + required + ",\"identifiers\":\"filter_id\"},"
                        + "\"mixed\":" + required + ",\"identifiers\":[\"filter_id\",1]}}"),
                MediaType.APPLICATION_JSON));

        ConnectorManifest declared = client.readCatalog().get(0);

        assertThat(declared.tools())
            .extracting(ConnectorTool::name, ConnectorTool::identifiers)
            .containsExactly(
                tuple("absent", List.of()),
                tuple("listed", List.of("filter_id", "label")),
                // 읽을 수 없는 선언은 가림을 푸는 쪽으로 읽지 않는다.
                tuple("word", List.of()),
                tuple("mixed", List.of()));
        server.verify();
    }


    @DisplayName("schema 가 정수가 아니거나 tools 가 객체가 아닌 커넥터는 받는 쪽이 거르는 값으로 읽고 다른 커넥터는 그대로 읽는다")
    @Test
    void readsMalformedSchemaOrToolsAsUnjudgeableWithoutFailingCatalog() {
        String url = BASE + "/api/connectors/catalog?include=standard";
        String tail = "\"mcp_server\":\"demo\"";
        String other = ",{\"id\":\"other-notes\",\"title\":\"다른 메모\",\"fields\":[],"
            + "\"verify\":{\"tool\":\"list_scopes\"},\"mcp_server\":\"other\",\"schema\":2,"
            + "\"tools\":{\"list_scopes\":{\"risk\":\"READ\",\"approval\":\"none\"}}}]";
        String declared = ",\"tools\":{\"list_scopes\":{\"risk\":\"READ\",\"approval\":\"none\"}}";
        List<String> malformed = List.of(
            // 판이 글자다. 도구 선언이 멀쩡해도 함께 버린다.
            ",\"schema\":\"2\"" + declared,
            // 도구 선언이 배열이다. 판이 없어 도구를 선언하지 않는 판으로 읽히면 안 된다.
            ",\"tools\":[\"list_scopes\"]",
            ",\"schema\":2,\"tools\":[\"list_scopes\"]");
        for (String broken : malformed) {
            String catalog = CATALOG.replace(tail, tail + broken).strip();
            server.expect(requestTo(url))
                .andRespond(withSuccess(
                    catalog.substring(0, catalog.length() - 1) + other, MediaType.APPLICATION_JSON));
        }

        for (String broken : malformed) {
            List<ConnectorManifest> read = client.readCatalog();

            assertThat(read)
                .as("틀린 선언 %s", broken)
                .extracting(ConnectorManifest::id)
                .containsExactly(DEMO, "other-notes");
            assertThat(read.get(0).schema()).as("틀린 선언 %s 의 판", broken).isZero();
            assertThat(read.get(0).tools()).as("틀린 선언 %s 의 도구", broken).isEmpty();
            assertThat(read.get(1).schema()).isEqualTo(2);
            assertThat(read.get(1).tools())
                .containsExactly(new ConnectorTool("list_scopes", "READ", "none", null, null));
        }
        server.verify();
    }


    @DisplayName("설치 목록의 policy_hook 은 JSON true 일 때만 참이다")
    @Test
    void readsPolicyHookOnlyWhenJsonTrue() {
        String url = BASE + "/api/connectors?profile=user-demo";
        String connectors = "\"connectors\":[{\"plugin\":\"demo-notes\",\"enabled\":true,\"configured\":true,\"mode\":\"bind\"}]}";
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"policy_hook\":true," + connectors, MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"policy_hook\":false," + connectors, MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"policy_hook\":\"true\"," + connectors,
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"policy_hook\":true,\"connectors\":[]}",
                MediaType.APPLICATION_JSON));

        assertThat(client.readConnector(PROFILE, DEMO).policyHook()).isTrue();
        assertThat(client.readConnector(PROFILE, DEMO).policyHook()).isFalse();
        assertThat(client.readConnector(PROFILE, DEMO).policyHook()).isFalse();
        // 설치되지 않은 것으로 읽는 응답도 최상위의 값을 그대로 담는다.
        assertThat(client.readConnector(PROFILE, DEMO).policyHook()).isTrue();
        server.verify();
    }


    @DisplayName("profile 단위의 판정 plugin 은 플러그인 없이 읽고, tool_guard 와 policy_hook 이 모두 JSON true 일 때만 참이다")
    @Test
    void readsProfileToolGuardWithoutConnector() {
        String url = BASE + "/api/connectors?profile=user-demo";
        String connectors = "\"connectors\":[{\"plugin\":\"demo-notes\",\"enabled\":true,\"configured\":true,\"mode\":\"bind\"}]}";
        server.expect(requestTo(url))
            .andRespond(withSuccess("{\"profile\":\"user-demo\",\"policy_hook\":true,\"tool_guard\":true," + connectors,
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess("{\"profile\":\"user-demo\",\"policy_hook\":true,\"tool_guard\":false," + connectors,
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess("{\"profile\":\"user-demo\",\"policy_hook\":false,\"tool_guard\":true,\"connectors\":[]}",
                MediaType.APPLICATION_JSON));

        assertThat(client.readToolGuard(PROFILE)).as("설치된 플러그인이 있어도 profile 값을 읽는다").isTrue();
        assertThat(client.readToolGuard(PROFILE)).isFalse();
        assertThat(client.readToolGuard(PROFILE)).as("정책 hook 이 없으면 막을 수 없다").isFalse();
        server.verify();
    }


    @DisplayName("바인딩 설치 응답의 reload_pending 을 읽고, 없으면 거짓이다")
    @Test
    void readsReloadPendingFromBindResponse() {
        String body = "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":true,\"restart_required\":false";
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withSuccess(body + ",\"reload_pending\":true}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withSuccess(body + "}", MediaType.APPLICATION_JSON));

        assertThat(client.bindConnector(PROFILE, DEMO, "c7", "u1"))
            .isEqualTo(new InstallResult(false, false, true));
        assertThat(client.bindConnector(PROFILE, DEMO, "c7", "u1"))
            .isEqualTo(new InstallResult(false, false, false));
        server.verify();
    }


    @DisplayName("바인딩 설치 응답의 skipped_skills 를 이름과 까닭으로 읽고, 없거나 null 이면 빈 목록이다")
    @Test
    void readsSkippedSkillsFromBindResponse() {
        String body = "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":true,\"restart_required\":false";
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withSuccess(
                body + ",\"skipped_skills\":[{\"name\":\"demo-runner\",\"reasons\":[\"terminal_off\",\"sandbox_env_missing\"]}]}",
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withSuccess(body + "}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withSuccess(body + ",\"skipped_skills\":null}", MediaType.APPLICATION_JSON));

        assertThat(client.bindConnector(PROFILE, DEMO, "c7", "u1").skippedSkills())
            .containsExactly(new SkippedSkill("demo-runner", List.of("terminal_off", "sandbox_env_missing")));
        assertThat(client.bindConnector(PROFILE, DEMO, "c7", "u1").skippedSkills()).as("옛 대시보드 plugin").isEmpty();
        assertThat(client.bindConnector(PROFILE, DEMO, "c7", "u1").skippedSkills()).isEmpty();
        server.verify();
    }


    @DisplayName("모양이 틀린 skipped_skills 는 설치를 실패로 보지 않고 빈 목록으로 읽는다")
    @Test
    void readsMalformedSkippedSkillsAsEmpty() {
        String body = "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":true,\"restart_required\":true"
            + ",\"skipped_skills\":";
        List<String> malformed = List.of(
            "{}", "[{\"reasons\":[\"terminal_off\"]}]", "[{\"name\":\"demo-runner\"}]",
            "[{\"name\":\"demo-runner\",\"reasons\":[7]}]", "[{\"name\":\"demo-runner\",\"reasons\":[\" \"]}]");
        for (String skipped : malformed) {
            server.expect(requestTo(BASE + "/api/connectors"))
                .andRespond(withSuccess(body + skipped + "}", MediaType.APPLICATION_JSON));
        }

        for (int i = 0; i < malformed.size(); i++) {
            assertThat(client.bindConnector(PROFILE, DEMO, "c7", "u1"))
                .as(malformed.get(i))
                .isEqualTo(new InstallResult(true, false, false));
        }
        server.verify();
    }


    @DisplayName("커넥터가 하나도 없는 카탈로그는 빈 목록이다")
    @Test
    void readsEmptyCatalog() {
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));

        assertThat(client.readCatalog()).isEmpty();
        server.verify();
    }


    @DisplayName("모양이 틀린 카탈로그를 거절한다")
    @Test
    void rejectsMalformedCatalog() {
        String url = BASE + "/api/connectors/catalog?include=standard";
        server.expect(requestTo(url)).andRespond(withSuccess("{\"connectors\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                CATALOG.replace("\"mcp_server\":\"demo\"", "\"mcp_server\":7"), MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(CATALOG.replace("\"env\":\"DEMO_TOKEN\",", ""), MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                CATALOG.replace("\"verify\":{\"tool\":\"list_scopes\"},", ""), MediaType.APPLICATION_JSON));

        for (int attempt = 0; attempt < 4; attempt++) {
            assertThatThrownBy(() -> client.readCatalog()).isInstanceOf(IllegalStateException.class);
        }
        server.verify();
    }


    @DisplayName("도구 호출은 커넥터 경로에 도구와 값을 보내고 성공 결과를 돌려준다")
    @Test
    void callSendsToolAndValuesAndReturnsResult() {
        server.expect(requestTo(BASE + "/api/connectors/demo-notes/call"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer test-dashboard-token"))
            .andExpect(content().json("{\"tool\":\"list_scopes\",\"values\":{\"token\":\"" + TOKEN + "\"}}"))
            .andRespond(withSuccess(
                "{\"ok\":true,\"result\":{\"scopes\":[{\"id\":\"a\",\"name\":\"범위 A\"}]}}",
                MediaType.APPLICATION_JSON));

        CallResult result = client.call(DEMO, "list_scopes", Map.of("token", TOKEN));

        assertThat(result.ok()).isTrue();
        assertThat(result.error()).isNull();
        assertThat(result.result().get("scopes").get(0).get("id").asString()).isEqualTo("a");
        server.verify();
    }


    @DisplayName("도구 호출의 실패는 공통 어휘 하나로 읽는다")
    @Test
    void callReadsFailureAsCommonErrorWord() {
        String url = BASE + "/api/connectors/demo-notes/call";
        for (String word : List.of("credential_rejected", "forbidden", "invalid_input", "unavailable")) {
            server.expect(requestTo(url))
                .andRespond(withSuccess("{\"ok\":false,\"error\":\"" + word + "\"}", MediaType.APPLICATION_JSON));
        }

        assertThat(List.of(
            client.call(DEMO, "list_scopes", Map.of()),
            client.call(DEMO, "list_scopes", Map.of()),
            client.call(DEMO, "list_scopes", Map.of()),
            client.call(DEMO, "list_scopes", Map.of())))
                .extracting(CallResult::error)
                .containsExactly(
                    ConnectorCallError.CREDENTIAL_REJECTED,
                    ConnectorCallError.FORBIDDEN,
                    ConnectorCallError.INVALID_INPUT,
                    ConnectorCallError.UNAVAILABLE);
        server.verify();
    }


    @DisplayName("실행은 profile 과 등록 이름과 JSON 값으로 읽은 인자를 보내고 성공 결과를 돌려준다")
    @Test
    void executeSendsProfileToolAndArgumentsAsJsonAndReturnsResult() {
        server.expect(requestTo(BASE + "/api/connectors/demo-notes/execute"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(header("Authorization", "Bearer test-dashboard-token"))
            .andExpect(content()
                .json(
                    "{\"profile\":\"user-demo\",\"hermes_tool\":\"mcp__demo__write_note\","
                        + "\"args\":{\"text\":\"안녕\",\"count\":2}}",
                    JsonCompareMode.STRICT))
            .andRespond(withSuccess("{\"ok\":true,\"result\":{\"saved\":true}}", MediaType.APPLICATION_JSON));

        // 저장한 글의 공백은 값에 들지 않는다. 값이 같은 JSON 으로 나간다.
        CallResult result = client.execute(PROFILE, DEMO, "mcp__demo__write_note", "{\"text\":\"안녕\",   \"count\":2}");

        assertThat(result.ok()).isTrue();
        assertThat(result.result().get("saved").asBoolean()).isTrue();
        server.verify();
    }


    @DisplayName("실행의 200 실패 응답은 공통 어휘 하나로 읽는다")
    @Test
    void executeReadsFailureAsCommonErrorWord() {
        server.expect(requestTo(BASE + "/api/connectors/demo-notes/execute"))
            .andRespond(withSuccess("{\"ok\":false,\"error\":\"forbidden\"}", MediaType.APPLICATION_JSON));

        CallResult result = client.execute(PROFILE, DEMO, "mcp__demo__write_note", "{}");

        assertThat(result.ok()).isFalse();
        assertThat(result.error()).isEqualTo(ConnectorCallError.FORBIDDEN);
        server.verify();
    }


    @DisplayName("실행의 실패 응답에 실린 오류 코드와 정수 세부와 복구 어휘를 읽고, 글 세부와 모르는 복구 어휘는 버린다")
    @Test
    void executeReadsDeclaredErrorDetail() {
        server.expect(requestTo(BASE + "/api/connectors/demo-notes/execute"))
            .andRespond(withSuccess(
                "{\"ok\":false,\"error\":\"invalid_input\",\"code\":\"GMAIL_TARGET_COUNT_CHANGED\","
                    + "\"recovery\":\"recheck\",\"details\":{\"actual_count\":17,\"message\":\"raw\"}}",
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors/demo-notes/execute"))
            .andRespond(withSuccess(
                "{\"ok\":false,\"error\":\"forbidden\",\"code\":\"GMAIL_FORBIDDEN\",\"recovery\":\"call_us\"}",
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors/demo-notes/execute"))
            .andRespond(withSuccess(
                "{\"ok\":false,\"error\":\"forbidden\",\"code\":\"Request had insufficient scopes\"}",
                MediaType.APPLICATION_JSON));

        CallResult changed = client.execute(PROFILE, DEMO, "mcp__demo__write_note", "{}");
        CallResult forbidden = client.execute(PROFILE, DEMO, "mcp__demo__write_note", "{}");
        CallResult raw = client.execute(PROFILE, DEMO, "mcp__demo__write_note", "{}");

        assertThat(changed.error()).isEqualTo(ConnectorCallError.INVALID_INPUT);
        assertThat(changed.detail())
            .isEqualTo(new ConnectorErrorDetail(
                "GMAIL_TARGET_COUNT_CHANGED", Map.of("actual_count", 17L), ConnectorRecovery.RECHECK));
        assertThat(forbidden.detail()).isEqualTo(new ConnectorErrorDetail("GMAIL_FORBIDDEN", Map.of(), null));
        assertThat(raw.error()).isEqualTo(ConnectorCallError.FORBIDDEN);
        assertThat(raw.detail()).as("코드 형식이 아닌 글은 코드로 읽지 않는다").isNull();
        server.verify();
    }


    @DisplayName("파일 보내기는 전용 경로에 파일과 연결 값만 보내고, 결과를 모르는 답과 보내기 전의 거절을 구분한다")
    @Test
    void sendFileCarriesOnlyFileAndValues() {
        String url = BASE + "/api/connectors/demo-notes/send-file";
        server.expect(requestTo(url)).andExpect(content().json("""
            {"file":{"address":"me@example.com","name":"확인서.pdf","type":"application/pdf","content_base64":"AQID"},"values":{"token":"demo_ok_0123456789"}}
            """, JsonCompareMode.STRICT)).andRespond(withSuccess("{\"ok\":true,\"result\":{\"id\":\"m1\"}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.CONTENT_TOO_LARGE));
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.GATEWAY_TIMEOUT));

        assertThat(sendNote().ok()).isTrue();
        assertThat(sendNote().error()).isEqualTo(ConnectorCallError.UNAVAILABLE);
        assertThatThrownBy(this::sendNote).isInstanceOf(ConnectorExecutionUnknown.class);
        server.verify();
    }


    private CallResult sendNote() {
        return client.sendFile(DEMO, "me@example.com", "확인서.pdf", "application/pdf", new byte[] {1, 2, 3}, Map.of("token", TOKEN), null);
    }


    @DisplayName("실행의 504 와 5xx 와 읽을 수 없는 본문은 원문 없는 ConnectorExecutionUnknown 이다")
    @Test
    void executeTreatsTimeoutServerErrorAndUnreadableBodyAsUnknown() {
        String url = BASE + "/api/connectors/demo-notes/execute";
        server.expect(requestTo(url))
            .andRespond(withStatus(HttpStatus.GATEWAY_TIMEOUT).body("{\"detail\":\"remote secret detail\"}"));
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        server.expect(requestTo(url)).andRespond(withSuccess("not json", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess("{\"ok\":false,\"error\":\"unheard_of\"}", MediaType.APPLICATION_JSON));

        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(() -> client.execute(PROFILE, DEMO, "mcp__demo__write_note", "{}"))
                .as("%d번째 응답", attempt + 1)
                .isInstanceOfSatisfying(ConnectorExecutionUnknown.class, ex -> {
                    assertThat(ex.getMessage()).isNull();
                    assertThat(ex.getCause()).isNull();
                    assertThat(ex.detail()).isEmpty();
                });
        }
        server.verify();
    }


    @DisplayName("실행의 504 본문에서 선언한 오류 코드와 재시도 식별자만 읽고 다른 칸과 식별자 형식이 아닌 값은 버린다")
    @Test
    void executeReadsDeclaredCodeAndRetryIdentifierFromUnknownAnswer() {
        String url = BASE + "/api/connectors/demo-notes/execute";
        String attemptId = "0b7f3c1e-5d2a-4c8e-9f61-2a3b4c5d6e7f";
        // career 의 5xx 를 대시보드 plugin 이 옮긴 모양이다. plugin 이 걸러야 하는 칸이 섞여 와도 읽지 않는다.
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.GATEWAY_TIMEOUT).body(
            "{\"detail\":\"도구가 실행 결과를 모른다고 답했다\",\"code\":\"CAREER_OUTCOME_UNKNOWN\","
                + "\"retry\":{\"attemptId\":\"" + attemptId + "\"},\"message\":\"raw\",\"answer\":\"private answer\"}"));
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.GATEWAY_TIMEOUT).body(
            "{\"code\":\"CAREER_OUTCOME_UNKNOWN\",\"retry\":{\"attemptId\":\"me@example.com\"}}"));
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.GATEWAY_TIMEOUT).body(
            "{\"code\":\"CAREER_OUTCOME_UNKNOWN\",\"retry\":{\"attemptId\":\"a\",\"other\":\"b\"}}"));
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.GATEWAY_TIMEOUT).body(
            "{\"code\":\"Request had insufficient scopes\",\"retry\":{\"attemptId\":\"a\"}}"));

        ConnectorUnknownDetail declared = unknownDetail();
        assertThat(declared).isEqualTo(new ConnectorUnknownDetail("CAREER_OUTCOME_UNKNOWN", "attemptId", attemptId));
        assertThat(declared.toStored()).doesNotContain("private answer").doesNotContain("raw");
        assertThat(unknownDetail()).as("식별자 형식이 아닌 값").isEqualTo(
            new ConnectorUnknownDetail("CAREER_OUTCOME_UNKNOWN", null, null));
        assertThat(unknownDetail()).as("칸이 둘인 retry").isEqualTo(
            new ConnectorUnknownDetail("CAREER_OUTCOME_UNKNOWN", null, null));
        assertThat(unknownDetail()).as("코드 형식이 아닌 글").isNull();
        server.verify();
    }


    private ConnectorUnknownDetail unknownDetail() {
        try {
            client.execute(PROFILE, DEMO, "mcp__demo__write_note", "{}");
        } catch (ConnectorExecutionUnknown ex) {
            return ex.detail().orElse(null);
        }
        throw new AssertionError("결과를 모르는 실행이어야 한다");
    }


    @DisplayName("실행의 400 과 401 과 404 는 실행되지 않은 것이라 unavailable 실패 결과다")
    @Test
    void executeReadsRefusalsAsNotExecutedFailure() {
        String url = BASE + "/api/connectors/demo-notes/execute";
        for (HttpStatus refused : List.of(HttpStatus.BAD_REQUEST, HttpStatus.UNAUTHORIZED, HttpStatus.NOT_FOUND)) {
            server.expect(requestTo(url)).andRespond(withStatus(refused).body("{\"detail\":\"refused\"}"));
        }

        for (int attempt = 0; attempt < 3; attempt++) {
            CallResult result = client.execute(PROFILE, DEMO, "mcp__demo__write_note", "{}");
            assertThat(result.error()).as("%d번째 응답", attempt + 1).isEqualTo(ConnectorCallError.UNAVAILABLE);
        }
        server.verify();
    }


    @DisplayName("저장한 인자가 JSON object 가 아니면 보내지 않고 invalid_input 실패 결과다")
    @Test
    void executeDoesNotSendArgumentsThatAreNotAnObject() {
        assertThat(client.execute(PROFILE, DEMO, "mcp__demo__write_note", "[1]").error())
            .isEqualTo(ConnectorCallError.INVALID_INPUT);
        assertThat(client.execute(PROFILE, DEMO, "mcp__demo__write_note", "not json")
            .error())
                .isEqualTo(ConnectorCallError.INVALID_INPUT);
        // 대역 서버에 기대한 요청이 없다. 요청이 나갔으면 대역이 실패시킨다.
        server.verify();
    }


    @DisplayName("도구 호출의 모양이 틀린 응답과 거절 응답은 값을 싣지 않은 예외로 끝난다")
    @Test
    void callRejectsMalformedAndRefusedResponsesWithoutLeakingValues() {
        String url = BASE + "/api/connectors/demo-notes/call";
        server.expect(requestTo(url)).andRespond(withSuccess("{\"ok\":true}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess("{\"ok\":false,\"error\":\"something_else\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess("{\"result\":{\"scopes\":[]}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withStatus(HttpStatus.BAD_REQUEST).body(TOKEN).contentType(MediaType.TEXT_PLAIN));

        for (int attempt = 0; attempt < 4; attempt++) {
            assertThatThrownBy(() -> client.call(DEMO, "list_scopes", Map.of("token", TOKEN)))
                .isInstanceOf(IllegalStateException.class)
                .satisfies(error -> {
                    assertThat(error.getCause()).isNull();
                    assertThat(error.toString()).doesNotContain(TOKEN);
                });
        }
        server.verify();
    }


    @DisplayName("환경 변수 쓰기는 profile 범위의 JSON 으로 보내고 재시작 필요 여부를 유지한다")
    @Test
    void envWritesUseProfileScopedJsonAndPreserveRestart() {
        server.expect(requestTo(BASE + "/api/env"))
            .andExpect(method(HttpMethod.PUT))
            .andExpect(
                content().json("{\"profile\":\"user-demo\",\"key\":\"DEMO_TOKEN\",\"value\":\"test-secret\"}"))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"key\":\"DEMO_TOKEN\",\"restart_required\":true}",
                MediaType.APPLICATION_JSON));
        assertThat(client.putEnv(PROFILE, "DEMO_TOKEN", "test-secret")).isTrue();
        server.verify();
    }


    @DisplayName("설치 목록 항목의 skipped_skills 는 있으면 읽고 칸이 없으면 모름(null)으로 둔다")
    @Test
    void readsSkippedSkillsOfInstalledConnector() {
        String url = BASE + "/api/connectors?profile=user-demo";
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"connectors\":[{\"plugin\":\"demo-notes\",\"enabled\":true,"
                    + "\"configured\":true,\"mode\":\"bind\","
                    + "\"skipped_skills\":[{\"name\":\"demo-runner\",\"reasons\":[\"name_taken\"]}]}]}",
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"connectors\":[{\"plugin\":\"demo-notes\",\"enabled\":true,"
                    + "\"configured\":true,\"mode\":\"bind\"}]}",
                MediaType.APPLICATION_JSON));

        assertThat(client.readConnector(PROFILE, DEMO).skippedSkills())
            .containsExactly(new HermesConnectorClient.SkippedSkill("demo-runner", List.of("name_taken")));
        assertThat(client.readConnector(PROFILE, DEMO).skippedSkills()).isNull();
        server.verify();
    }


    @DisplayName("모양이 맞는 목록에 받은 커넥터가 없으면 설치되지 않은 것으로 읽는다")
    @Test
    void readsConnectorMissingFromWellFormedListAsNotInstalled() {
        String url = BASE + "/api/connectors?profile=user-demo";
        server.expect(requestTo(url))
            .andRespond(withSuccess("{\"profile\":\"user-demo\",\"connectors\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"connectors\":["
                    + "{\"plugin\":\"other\",\"enabled\":true,\"configured\":true}]}",
                MediaType.APPLICATION_JSON));

        for (int attempt = 0; attempt < 2; attempt++) {
            var state = client.readConnector(PROFILE, DEMO);
            assertThat(state.profile()).isEqualTo(PROFILE);
            assertThat(state.enabled()).isFalse();
            assertThat(state.configured()).isFalse();
        }
        server.verify();
    }


    @DisplayName("설치 목록의 모양이 틀리면 설치되지 않은 것으로 읽지 않고 거절한다")
    @Test
    void rejectsMalformedConnectorListInsteadOfReadingAsNotInstalled() {
        String url = BASE + "/api/connectors?profile=user-demo";
        server.expect(requestTo(url))
            .andRespond(withSuccess("{\"profile\":\"user-demo\"}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess("{\"profile\":\"user-demo\",\"connectors\":{}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(
                withSuccess("{\"profile\":\"another-user\",\"connectors\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"connectors\":[{\"plugin\":\"demo-notes\",\"enabled\":true}]}",
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

        for (int attempt = 0; attempt < 5; attempt++) {
            assertThatThrownBy(() -> client.readConnector(PROFILE, DEMO)).isInstanceOf(IllegalStateException.class);
        }
        server.verify();
    }


    @DisplayName("본문이 빈 성공 응답과 다른 profile 의 응답을 거절한다")
    @Test
    void rejectsEmptySuccessAndWrongProfileResponses() {
        server.expect(requestTo(BASE + "/api/env")).andRespond(withSuccess());
        server.expect(requestTo(BASE + "/api/env"))
            .andRespond(withSuccess(
                "{\"profile\":\"another-user\",\"key\":\"DEMO_TOKEN\",\"restart_required\":false}",
                MediaType.APPLICATION_JSON));
        assertThatThrownBy(() -> client.putEnv(PROFILE, "DEMO_TOKEN", "test-secret")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> client.putEnv(PROFILE, "DEMO_TOKEN", "test-secret"))
            .isInstanceOf(IllegalStateException.class);
        server.verify();
    }


    @DisplayName("받은 이름의 서버를 점검하고 도구 이름이 잘못되면 거절한다")
    @Test
    void probesGivenServerAndRejectsMalformedToolNames() {
        String url = BASE + "/api/mcp/servers/demo/test?profile=user-demo";
        server.expect(requestTo(url))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withSuccess(
                "{\"ok\":true,\"tools\":[{\"name\":\"list_scopes\"}]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url))
            .andRespond(withSuccess("{\"ok\":true,\"tools\":[{\"name\":\"\"}]}", MediaType.APPLICATION_JSON));
        assertThat(client.probe(PROFILE, "demo").tools()).containsExactly("list_scopes");
        assertThatThrownBy(() -> client.probe(PROFILE, "demo")).isInstanceOf(IllegalStateException.class);
        server.verify();
    }


    @DisplayName("실패한 probe 는 오류 글을 옮기지 않고 정해 둔 까닭 낱말로만 돌려준다")
    @Test
    void probeFailureKeepsOnlyReasonWord() {
        String url = BASE + "/api/mcp/servers/demo/test?profile=user-demo";
        server.expect(requestTo(url)).andRespond(withSuccess(
            "{\"ok\":false,\"error\":\"Connection closed: synthetic-secret-01\",\"tools\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(
            "{\"ok\":false,\"tools\":[]}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(url)).andRespond(withSuccess(
            "{\"ok\":false,\"error\":\"synthetic-secret-01\",\"tools\":[]}", MediaType.APPLICATION_JSON));

        assertThat(client.probe(PROFILE, "demo")).isEqualTo(new ProbeResult(false, List.of(), ConnectorProbeFailure.CONNECTION_CLOSED));
        assertThat(client.probe(PROFILE, "demo").failure()).isEqualTo(ConnectorProbeFailure.UNKNOWN);
        assertThat(client.probe(PROFILE, "demo").failure()).isEqualTo(ConnectorProbeFailure.ERROR);
        server.verify();
    }


    @DisplayName("원격이 돌려준 비밀값을 예외와 원인에서 버린다")
    @Test
    void discardsRemoteSecretFromExceptionAndCause() {
        server.expect(requestTo(BASE + "/api/env"))
            .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                .body("test-secret-echo")
                .contentType(MediaType.TEXT_PLAIN));
        assertThatThrownBy(() -> client.putEnv(PROFILE, "DEMO_TOKEN", "test-secret-echo"))
            .isInstanceOf(IllegalStateException.class)
            .satisfies(error -> {
                assertThat(error.getCause()).isNull();
                assertThat(error.toString()).doesNotContain("test-secret-echo");
            });
        server.verify();
    }


    @DisplayName("카탈로그의 skills 를 읽고, 칸이 없는 옛 카탈로그는 빈 목록이다")
    @Test
    void readsSkillNamesAndDefaultsToEmpty() {
        String tail = "\"mcp_server\":\"demo\"";
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(
                CATALOG.replace(tail, tail + ",\"skills\":[\"demo-notes-guide\"]"),
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors/catalog?include=standard"))
            .andRespond(withSuccess(CATALOG, MediaType.APPLICATION_JSON));

        assertThat(client.readCatalog().get(0).skills()).containsExactly("demo-notes-guide");
        assertThat(client.readCatalog().get(0).skills()).isEmpty();
        server.verify();
    }


    @DisplayName("끄기 설치는 bind.cycle 을 off 로 싣고, 답의 cycle_available 과 cycle_off 를 읽으며 없으면 거짓이다")
    @Test
    void sendsCycleOffAndReadsCycleFields() {
        String head = "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":true,";
        server.expect(requestTo(BASE + "/api/connectors"))
            .andExpect(content()
                .json(head + "\"bind\":{\"vault\":\"c7\",\"cycle\":\"off\"},\"sandbox_owner\":\"u1\"}", JsonCompareMode.STRICT))
            .andRespond(withSuccess(head + "\"restart_required\":false,\"cycle_off\":true}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors"))
            .andExpect(content()
                .json(head + "\"bind\":{\"vault\":\"c7\"},\"sandbox_owner\":\"u1\"}", JsonCompareMode.STRICT))
            .andRespond(withSuccess(head + "\"restart_required\":true,\"cycle_available\":true}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withSuccess(head + "\"restart_required\":true}", MediaType.APPLICATION_JSON));

        assertThat(client.bindConnector(PROFILE, DEMO, "c7", "u1", null, true))
            .isEqualTo(new InstallResult(false, false, false, false, true));
        assertThat(client.bindConnector(PROFILE, DEMO, "c7", "u1", null, false))
            .isEqualTo(new InstallResult(true, false, false, true, false));
        assertThat(client.bindConnector(PROFILE, DEMO, "c7", "u1"))
            .isEqualTo(new InstallResult(true, false, false, false, false));
        server.verify();
    }


    @DisplayName("붙이기와 떼기 모두 sandbox_owner 를 보내고 붙이기만 bind 에 보관 파일 이름을 보낸다")
    @Test
    void bindsWithVaultAndUnbindsWithoutBindField() {
        server.expect(requestTo(BASE + "/api/connectors"))
            .andExpect(method(HttpMethod.PUT))
            .andExpect(content()
                .json(
                    "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":true,"
                        + "\"bind\":{\"vault\":\"c7\"},\"sandbox_owner\":\"u1\"}",
                    JsonCompareMode.STRICT))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":true,"
                    + "\"restart_required\":true,\"plugin_updated\":false}",
                MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors"))
            .andExpect(method(HttpMethod.PUT))
            .andExpect(content()
                .json(
                    "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":false,\"sandbox_owner\":\"u1\"}",
                    JsonCompareMode.STRICT))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":false,"
                    + "\"restart_required\":false}",
                MediaType.APPLICATION_JSON));

        assertThat(client.bindConnector(PROFILE, DEMO, "c7", "u1")).isEqualTo(new InstallResult(true, false));
        assertThat(client.unbindConnector(PROFILE, DEMO, "u1")).isEqualTo(new InstallResult(false, false));
        server.verify();
    }


    @DisplayName("도구 호출과 바인딩 설치에 중계 주소를 보내지 않는다")
    @Test
    void omitsOwnerBrowser() {
        String ok = "{\"ok\":true,\"result\":{\"scopes\":[]}}";
        server.expect(requestTo(BASE + "/api/connectors/demo-notes/call"))
            .andExpect(content()
                .json(
                    "{\"tool\":\"list_scopes\",\"values\":{}}",
                    JsonCompareMode.STRICT))
            .andRespond(withSuccess(ok, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors"))
            .andExpect(content()
                .json(
                    "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":true,"
                        + "\"bind\":{\"vault\":\"c7\"},\"sandbox_owner\":\"u1\"}",
                    JsonCompareMode.STRICT))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":true,"
                    + "\"restart_required\":false}",
                MediaType.APPLICATION_JSON));
        assertThat(client.call(DEMO, "list_scopes", Map.of()).ok()).isTrue();
        assertThat(client.bindConnector(PROFILE, DEMO, "c7", "u1")).isEqualTo(new InstallResult(false, false));
        server.verify();
    }


    @DisplayName("바인딩 설치는 보내기 전에 그 주인의 첨부 디렉터리를 만든다")
    @Test
    void bindCreatesTheOwnersAttachmentDirectoryFirst() {
        server.expect(requestTo(BASE + "/api/connectors"))
            .andExpect(content().json("{\"enabled\":true,\"sandbox_owner\":\"u3\"}"))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":true,"
                    + "\"restart_required\":false}",
                MediaType.APPLICATION_JSON));

        assertThat(client.bindConnector(PROFILE, DEMO, "c7", "u3")).isEqualTo(new InstallResult(false, false));
        assertThat(attachmentRoot.resolve("users").resolve(SandboxAttachmentDirectory.key("u3")))
            .isDirectory();
        server.verify();
    }


    @DisplayName("바인딩 설치는 첨부 디렉터리를 만들지 못해도 요청을 보내고, 대시보드의 409 를 설치 충돌로 돌려준다")
    @Test
    void bindSendsEvenWhenTheAttachmentDirectoryCannotBeMade() throws Exception {
        Path users = Files.createDirectory(attachmentRoot.resolve("users"));
        Path other = Files.createDirectory(users.resolve(SandboxAttachmentDirectory.key("u4")));
        Files.createSymbolicLink(users.resolve(SandboxAttachmentDirectory.key("u5")), other);
        // 첨부를 선언하지 않은 커넥터는 대시보드가 디렉터리를 보지 않으므로 설치된다.
        server.expect(requestTo(BASE + "/api/connectors"))
            .andExpect(content().json("{\"enabled\":true,\"sandbox_owner\":\"u5\"}"))
            .andRespond(withSuccess(
                "{\"profile\":\"user-demo\",\"plugin\":\"demo-notes\",\"enabled\":true,"
                    + "\"restart_required\":true}",
                MediaType.APPLICATION_JSON));
        // 첨부를 선언한 커넥터는 대시보드가 링크를 보고 409 로 거절한다.
        server.expect(requestTo(BASE + "/api/connectors"))
            .andExpect(content().json("{\"enabled\":true,\"sandbox_owner\":\"u5\"}"))
            .andRespond(withStatus(HttpStatus.CONFLICT));

        assertThat(client.bindConnector(PROFILE, DEMO, "c7", "u5")).isEqualTo(new InstallResult(true, false));
        assertThatThrownBy(() -> client.bindConnector(PROFILE, DEMO, "c7", "u5"))
            .isInstanceOf(ConnectorInstallConflict.class);
        assertThat(Files.isSymbolicLink(users.resolve(SandboxAttachmentDirectory.key("u5"))))
            .isTrue();
        server.verify();
    }


    @DisplayName("바인딩 설치의 409 와 401 은 각자의 예외이고 응답 본문을 싣지 않는다")
    @Test
    void mapsBindConflictAndProfileRefusalWithoutBody() {
        String detail = "{\"detail\":\"conflicts with MY_SECRET_ENV\"}";
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withStatus(HttpStatus.CONFLICT).body(detail).contentType(MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withStatus(HttpStatus.UNAUTHORIZED).body(detail).contentType(MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withStatus(HttpStatus.CONFLICT).body(detail).contentType(MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withStatus(HttpStatus.BAD_REQUEST).body(detail).contentType(MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.bindConnector(PROFILE, DEMO, "c7", "u1"))
            .isInstanceOfSatisfying(ConnectorInstallConflict.class, ex -> assertNoDetail(ex));
        assertThatThrownBy(() -> client.bindConnector(PROFILE, DEMO, "c7", "u1"))
            .isInstanceOfSatisfying(ConnectorProfileRejected.class, ex -> assertNoDetail(ex));
        assertThatThrownBy(() -> client.unbindConnector(PROFILE, DEMO, "u1"))
            .isInstanceOfSatisfying(ConnectorInstallConflict.class, ex -> assertNoDetail(ex));
        assertThatThrownBy(() -> client.bindConnector(PROFILE, DEMO, "c7", "u1"))
            .isInstanceOfSatisfying(DashboardCallFailed.class, ex -> {
                assertThat(ex.getMessage()).isEqualTo("DashboardCallFailed reason=http_status status=400");
                assertThat(ex.getCause()).isNull();
                assertThat(ex.toString()).doesNotContain("MY_SECRET_ENV");
            });
        server.verify();
    }


    @DisplayName("바인딩 설치의 409 는 본문 code 가 sandbox_unavailable 일 때만 실행 공간 거절이고 그 밖은 설치 충돌이다")
    @Test
    void mapsSandboxUnavailableConflictByBodyCode() {
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withStatus(HttpStatus.CONFLICT)
                .body("{\"detail\":\"x\",\"code\":\"sandbox_unavailable\"}")
                .contentType(MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/api/connectors"))
            .andRespond(withStatus(HttpStatus.CONFLICT)
                .body("{\"detail\":\"x\"}")
                .contentType(MediaType.APPLICATION_JSON));

        assertThatThrownBy(() -> client.bindConnector(PROFILE, DEMO, "c7", "u1"))
            .isInstanceOfSatisfying(ConnectorSandboxUnavailable.class, ex -> assertNoDetail(ex));
        assertThatThrownBy(() -> client.bindConnector(PROFILE, DEMO, "c7", "u1"))
            .isInstanceOfSatisfying(ConnectorInstallConflict.class, ex -> assertNoDetail(ex));
        server.verify();
    }


    @DisplayName("설치 목록은 bind 방식만 읽고 누락되거나 다른 방식은 거절한다")
    @Test
    void readsBindInstallMode() {
        String url = BASE + "/api/connectors?profile=user-demo";
        String head = "{\"profile\":\"user-demo\",\"connectors\":[{\"plugin\":\"demo-notes\",\"enabled\":true,"
            + "\"configured\":true";
        server.expect(requestTo(url))
            .andRespond(withSuccess(head + ",\"mode\":\"bind\"}]}", MediaType.APPLICATION_JSON));
        for (String mode : List.of("", ",\"mode\":\"isolated\"", ",\"mode\":false")) {
            server.expect(requestTo(url))
                .andRespond(withSuccess(head + mode + "}]}", MediaType.APPLICATION_JSON));
        }
        assertThat(client.readConnector(PROFILE, DEMO).mode()).isEqualTo(HermesConnectorClient.MODE_BIND);
        for (int attempt = 0; attempt < 3; attempt++) {
            assertThatThrownBy(() -> client.readConnector(PROFILE, DEMO)).isInstanceOf(IllegalStateException.class);
        }
        server.verify();
    }


    private static void assertNoDetail(RuntimeException ex) {
        assertThat(ex.getMessage()).isNull();
        assertThat(ex.getCause()).isNull();
        assertThat(ex.toString()).doesNotContain("MY_SECRET_ENV");
    }
}

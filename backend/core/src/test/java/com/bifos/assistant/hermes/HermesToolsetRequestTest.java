package com.bifos.assistant.hermes;

import com.bifos.assistant.hermes.application.port.HermesRequestRejected;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.hermes.infra.client.HttpHermesToolsetClient;
import com.bifos.assistant.hermes.infra.SandboxAttachmentDirectory;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.TestHermesProperties;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

/** Hermes toolset 경로의 메서드, 인증, 본문 모양을 확인한다. */
class HermesToolsetRequestTest {

    private static final String DASHBOARD_TOKEN = "dashboard-token";
    private static final String PROFILE_KEY = "profile-key";
    private final List<Call> calls = new ArrayList<>();
    private HttpServer server;
    private HttpHermesToolsetClient client;
    private int status = 200;
    private String response = "[]";

    @TempDir
    Path attachmentRoot;


    private record Call(String method, String path, String authorization, String body) {
    }


    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            calls.add(new Call(
                exchange.getRequestMethod(),
                exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders().getFirst("Authorization"),
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            byte[] body = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        HermesProperties properties = TestHermesProperties.of(
            "keys",
            baseUrl(),
            DASHBOARD_TOKEN,
            "http://listener.test",
            Duration.ofMillis(10),
            Duration.ofSeconds(1),
            Duration.ofSeconds(1),
            Duration.ofSeconds(1));
        HermesProfileKeyStore keyStore = mock(HermesProfileKeyStore.class);
        when(keyStore.resolve("kid")).thenReturn(PROFILE_KEY);
        client = new HttpHermesToolsetClient(
            keyStore, properties, new SandboxAttachmentDirectory(attachmentRoot.toString()));
    }


    @AfterEach
    void stop() {
        server.stop(0);
    }


    @Test
    @DisplayName("대시보드 목록은 기계용 토큰으로 읽는다")
    void dashboardListIsReadWithMachineToken() {
        response = "[{\"name\":\"web\",\"label\":\"Web\",\"description\":\"Search\"}]";

        assertThat(client.readCatalog()).singleElement().satisfies(entry -> {
            assertThat(entry.name()).isEqualTo("web");
            assertThat(entry.label()).isEqualTo("Web");
        });
        assertThat(calls).singleElement().satisfies(call -> {
            assertThat(call.method()).isEqualTo("GET");
            assertThat(call.path()).isEqualTo("/api/tools/toolsets");
            assertThat(call.authorization()).isEqualTo("Bearer " + DASHBOARD_TOKEN);
        });
    }


    @Test
    @DisplayName("listener 목록은 profile key로 켜진 이름만 읽는다")
    void listenerListReadsOnlyEnabledNamesWithProfileKey() {
        response = "{\"object\":\"list\",\"platform\":\"api_server\",\"data\":["
            + "{\"name\":\"web\",\"enabled\":true},{\"name\":\"terminal\",\"enabled\":false}]}";

        assertThat(client.readEnabled(baseUrl() + "/p/kid", "kid")).containsExactly("web");
        assertThat(calls).singleElement().satisfies(call -> {
            assertThat(call.method()).isEqualTo("GET");
            assertThat(call.path()).isEqualTo("/p/kid/v1/toolsets");
            assertThat(call.authorization()).isEqualTo("Bearer " + PROFILE_KEY);
        });
    }


    @Test
    @DisplayName("API server 목록과 실행 공간 주인을 설정으로 쓴다")
    void usesApiServerListAndSandboxOwnerAsSetting() throws Exception {
        client.writeApiServer("kid", List.of("web", "fos-assistant"), "u7");

        assertThat(calls).singleElement().satisfies(call -> {
            assertThat(call.method()).isEqualTo("PUT");
            assertThat(call.path()).isEqualTo("/api/config");
            assertThat(call.authorization()).isEqualTo("Bearer " + DASHBOARD_TOKEN);
            assertThat(new ObjectMapper().readValue(call.body(), Map.class))
                .isEqualTo(Map.of(
                    "profile",
                    "kid",
                    "config",
                    Map.of("platform_toolsets", Map.of("api_server", List.of("web", "fos-assistant", "fos-product-page"))),
                    "sandbox_owner",
                    "u7"));
        });
    }


    @Test
    @DisplayName("상품 페이지 toolset 은 웹 검색이 있는 목록에만 쓴다")
    void productPageFollowsWeb() throws Exception {
        client.writeApiServer("kid", List.of("fos-assistant", "fos-product-page", "fos-attachments"), "u7");
        client.writeApiServerInSandbox("kid", List.of("fos-product-page", "web", "fos-assistant"), "u7");

        assertThat(calls).extracting(call -> apiServer(call.body()))
            .containsExactly(
                List.of("fos-assistant", "fos-attachments"),
                List.of("web", "fos-assistant", "fos-product-page"));
    }


    @SuppressWarnings("unchecked")
    private static List<String> apiServer(String body) {
        Map<String, Object> config = (Map<String, Object>)new ObjectMapper().readValue(body, Map.class).get("config");
        return ((Map<String, List<String>>)config.get("platform_toolsets")).get("api_server");
    }


    @Test
    @DisplayName("기본 도구 쓰기는 실행 공간이 없으면 local 로 돌리지 말라는 칸을 함께 보낸다")
    void sandboxRequiredWriteSendsRequireSandbox() throws Exception {
        client.writeApiServerInSandbox("kid", List.of("terminal", "fos-assistant"), "u7");

        assertThat(calls)
            .singleElement()
            .satisfies(call -> assertThat(new ObjectMapper().readValue(call.body(), Map.class))
                .isEqualTo(Map.of(
                    "profile",
                    "kid",
                    "config",
                    Map.of("platform_toolsets", Map.of("api_server", List.of("terminal", "fos-assistant"))),
                    "sandbox_owner",
                    "u7",
                    "require_sandbox",
                    true)));
    }


    @Test
    @DisplayName("「그림 만들기」 를 켜는 쓰기는 이미지 서비스를 함께 넣으라는 칸을 보낸다")
    void imageToolsetWriteAsksForTheImageService() throws Exception {
        client.writeApiServer("kid", List.of("image_gen", "fos-assistant"), "u7");

        assertThat(calls)
            .singleElement()
            .satisfies(call -> assertThat(new ObjectMapper().readValue(call.body(), Map.class))
                .isEqualTo(Map.of(
                    "profile",
                    "kid",
                    "config",
                    Map.of("platform_toolsets", Map.of("api_server", List.of("image_gen", "fos-assistant"))),
                    "sandbox_owner",
                    "u7",
                    "ensure_image_service",
                    true)));
    }


    @Test
    @DisplayName("409 의 code 가 sandbox_unavailable 이면 실행 공간이 없다는 오류다")
    void conflictWithSandboxUnavailableCodeIsSandboxUnavailable() {
        status = 409;
        response = "{\"detail\":\"sandbox is not configured\",\"code\":\"sandbox_unavailable\"}";

        assertThatThrownBy(() -> client.writeApiServer("kid", List.of("terminal"), "u7"))
            .isInstanceOfSatisfying(HermesRequestRejected.class, ex -> {
                assertThat(ex.code()).isEqualTo(ErrorCode.AGENT_SANDBOX_UNAVAILABLE);
                assertThat(ex.profileUnlisted()).isFalse();
            });
    }


    @Test
    @DisplayName("409 본문의 reason 이 unlisted 일 때만 정책 밖 profile 의 거절로 표시한다")
    void conflictWithUnlistedReasonMarksTheProfileUnlisted() {
        status = 409;
        response = "{\"detail\":\"x\",\"code\":\"sandbox_unavailable\",\"reason\":\"unlisted\"}";

        assertThatThrownBy(() -> client.writeApiServerInSandbox("kid", List.of("terminal"), "u7"))
            .isInstanceOfSatisfying(HermesRequestRejected.class, ex -> {
                assertThat(ex.code()).isEqualTo(ErrorCode.AGENT_SANDBOX_UNAVAILABLE);
                assertThat(ex.profileUnlisted()).isTrue();
            });

        response = "{\"detail\":\"x\",\"code\":\"sandbox_unavailable\",\"reason\":\"other\"}";
        assertThatThrownBy(() -> client.writeApiServerInSandbox("kid", List.of("terminal"), "u7"))
            .isInstanceOfSatisfying(HermesRequestRejected.class, ex -> assertThat(ex.profileUnlisted()).isFalse());
    }


    @Test
    @DisplayName("400 본문의 code 가 profile_config_conflict 일 때만 profile 설정 때문의 거절로 표시하고 오류 코드는 그대로 둔다")
    void badRequestWithConfigConflictCodeMarksTheProfileConfigConflict() {
        status = 400;
        response = "{\"detail\":\"x\",\"code\":\"profile_config_conflict\"}";

        assertThatThrownBy(() -> client.writeApiServerInSandbox("kid", List.of("code_execution"), "u7"))
            .isInstanceOfSatisfying(HermesRequestRejected.class, ex -> {
                assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE);
                assertThat(ex.profileConfigConflict()).isTrue();
                assertThat(ex.status()).isEqualTo(400);
            });

        // 이 칸을 모르는 옛 plugin 의 400 과 다른 code 의 400 은 다음 차례에 다시 시도할 실패로 남는다.
        for (String other : List.of("{\"detail\":\"profile_config_conflict\"}", "{\"code\":\"other\"}", "not json")) {
            response = other;
            assertThatThrownBy(() -> client.writeApiServerInSandbox("kid", List.of("code_execution"), "u7"))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE);
                    assertThat(ex).isNotInstanceOf(HermesRequestRejected.class);
                });
        }
    }


    @Test
    @DisplayName("첨부를 올린 적 없는 주인도 보내기 전에 첨부 디렉터리를 만들어 도구를 저장한다")
    void createsTheOwnersAttachmentDirectoryBeforeWriting() {
        client.writeApiServer("kid", List.of("vision", "fos-assistant"), "u7");

        assertThat(attachmentRoot.resolve("users").resolve(SandboxAttachmentDirectory.key("u7")))
            .isDirectory();
        assertThat(calls).hasSize(1);
    }


    @Test
    @DisplayName("주인의 첨부 디렉터리가 링크이면 Hermes 에 보내지 않고 실행 공간 거절로 멈춘다")
    void linkedAttachmentDirectoryStopsBeforeWriting() throws IOException {
        Path users = Files.createDirectories(attachmentRoot.resolve("users"));
        Path other = Files.createDirectory(users.resolve(SandboxAttachmentDirectory.key("u8")));
        Files.createSymbolicLink(users.resolve(SandboxAttachmentDirectory.key("u7")), other);

        assertThatThrownBy(() -> client.writeApiServer("kid", List.of("vision"), "u7"))
            .isInstanceOfSatisfying(HermesRequestRejected.class, ex -> {
                assertThat(ex.code()).isEqualTo(ErrorCode.AGENT_SANDBOX_UNAVAILABLE);
                assertThat(ex.status()).isEqualTo(409);
            });
        assertThat(calls).isEmpty();
    }


    @Test
    @DisplayName("다른 409 는 detail 에 같은 낱말이 있어도 Hermes 에 닿지 못한 것과 같다")
    void otherConflictStaysHermesUnavailable() {
        status = 409;
        response = "{\"detail\":\"sandbox_unavailable\",\"code\":\"profile_busy\"}";

        assertThatThrownBy(() -> client.writeApiServer("kid", List.of("terminal"), "u7"))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE));

        response = "not json";
        assertThatThrownBy(() -> client.writeApiServer("kid", List.of("terminal"), "u7"))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_UNAVAILABLE));
    }


    @Test
    @DisplayName("listener 목록은 429 면 붐빔으로, 503 이거나 한도 안에 답이 없으면 닿지 못함으로 끝난다")
    void listenerListSeparatesBusyFromUnreachable() {
        status = 429;
        assertListenerListFailsWith("/p/kid", ErrorCode.HERMES_BUSY);
        status = 503;
        assertListenerListFailsWith("/p/kid", ErrorCode.HERMES_UNAVAILABLE);

        CountDownLatch asserted = new CountDownLatch(1);
        server.createContext("/slow", exchange -> {
            // 읽기 한도가 없으면 정상 목록을 받아 이 테스트가 실패한다.
            awaitUpTo(asserted, Duration.ofSeconds(5));
            byte[] body = "{\"data\":[{\"name\":\"web\",\"enabled\":true}]}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        try {
            assertListenerListFailsWith("/slow", ErrorCode.HERMES_UNAVAILABLE);
        } finally {
            asserted.countDown();
        }
    }


    private void assertListenerListFailsWith(String path, ErrorCode expected) {
        assertThatThrownBy(() -> client.readEnabled(baseUrl() + path, "kid"))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(expected);
    }


    private static void awaitUpTo(CountDownLatch latch, Duration limit) {
        try {
            latch.await(limit.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }


    @Test
    @DisplayName("listener 목록이 data 로 감싸지 않은 배열이면 받지 않는다")
    void rejectsListenerListNotWrappedAsDataArray() {
        response = "[{\"name\":\"web\",\"enabled\":true}]";

        assertThatThrownBy(() -> client.readEnabled(baseUrl() + "/p/kid", "kid"))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.HERMES_UNAVAILABLE);
    }


    @Test
    @DisplayName("listener가 빈 목록을 성공으로 돌려도 도구가 모두 꺼진 것으로 읽지 않는다")
    void doesNotReadAsAllToolsOffWhenListenerReturnsEmptyListAsSuccess() {
        response = "{\"object\":\"list\",\"platform\":\"api_server\",\"data\":[]}";

        assertThatThrownBy(() -> client.readEnabled(baseUrl() + "/p/kid", "kid"))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.HERMES_UNAVAILABLE);
    }


    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }
}

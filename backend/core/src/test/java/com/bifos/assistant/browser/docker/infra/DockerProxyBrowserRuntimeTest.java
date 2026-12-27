package com.bifos.assistant.browser.docker.infra;

import com.bifos.assistant.browser.config.BrowserProperties;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.HostedBrowser;
import com.bifos.assistant.browser.service.application.port.BrowserServiceKeys;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.response.DefaultResponseCreator;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class DockerProxyBrowserRuntimeTest {

    private static final String BASE = "https://browser-proxy.example.test";
    private static final String KEY = "0123456789abcdef".repeat(4);
    private static final BrowserRef ABC = new BrowserRef("abc");
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private MockRestServiceServer server;
    private final DockerServiceRoutes routes = new DockerServiceRoutes(new BrowserServiceKeys() {
        @Override
        public byte[] key(BrowserRef browser) {
            return browser.value().getBytes(StandardCharsets.UTF_8);
        }


        @Override
        public boolean persistent() {
            return true;
        }
    });
    private DockerProxyBrowserRuntime runtime;


    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        runtime = new DockerProxyBrowserRuntime(
            LiveProperties.fixed(
                BrowserProperties.class,
                new BrowserProperties(
                    true,
                    BASE + "/",
                    "example/browser:test",
                    "example-browser",
                    9999,
                    "build/unused",
                    "/example/browser-profiles/",
                    "/example/profile",
                    1024,
                    1.5,
                    256,
                    128,
                    2,
                    Duration.ofMinutes(10),
                    Duration.ofSeconds(30),
                    Duration.ofMinutes(30),
                    Duration.ofMinutes(30),
                    null, Duration.ofSeconds(10), 4, null)),
            routes, builder);
    }


    @Test
    @DisplayName("기능이 켜져 있는데 컨테이너 안 마운트 경로가 비어 있으면 기동을 멈춘다")
    void requiresProfileMountWhenEnabled() {
        assertThatThrownBy(() -> new BrowserProperties(
            true,
            BASE,
            "example/browser:test",
            "example-browser",
            9999,
            "build/unused",
            "/example/browser-profiles",
            " ",
            1024,
            1.5,
            256,
            128,
            2,
            Duration.ofMinutes(10),
            Duration.ofSeconds(30),
            Duration.ofMinutes(30),
            Duration.ofMinutes(30),
            null, Duration.ofSeconds(10), 4, null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("profile-mount");
    }


    @Test
    @DisplayName("만들기 본문은 라벨 둘과 Binds 하나, 자원 상한과 권한 제한만 싣고 Entrypoint 와 Cmd, Env 는 싣지 않는다")
    void createsContainerWithPolicyBody() {
        server.expect(requestTo(BASE + "/containers/create"))
            .andExpect(method(HttpMethod.POST))
            .andExpect(request -> {
                JsonNode body = MAPPER.readTree(((MockClientHttpRequest)request).getBodyAsString());
                assertThat(body.propertyNames()).containsExactlyInAnyOrder("Image", "Labels", "HostConfig");
                assertThat(body.path("Image").asString()).isEqualTo("example/browser:test");
                assertThat(body.path("Labels").propertyNames())
                    .containsExactlyInAnyOrder("fos-browser", "fos-browser-user");
                assertThat(body.path("Labels").path("fos-browser").asString())
                    .isEqualTo("1");
                assertThat(body.path("Labels").path("fos-browser-user").asString())
                    .isEqualTo(KEY);
                JsonNode host = body.path("HostConfig");
                assertThat(host.path("Binds")).hasSize(1);
                assertThat(host.path("Binds").get(0).asString())
                    .isEqualTo("/example/browser-profiles/" + KEY + ":/example/profile:rw");
                assertThat(host.path("NetworkMode").asString()).isEqualTo("example-browser");
                assertThat(host.path("Memory").asLong()).isEqualTo(1024L * 1024 * 1024);
                assertThat(host.path("MemorySwap").asLong())
                    .isEqualTo(host.path("Memory").asLong());
                assertThat(host.path("NanoCpus").asLong()).isEqualTo(1_500_000_000L);
                assertThat(host.path("PidsLimit").asInt()).isEqualTo(256);
                assertThat(host.path("ShmSize").asLong()).isEqualTo(128L * 1024 * 1024);
                assertThat(host.path("CapDrop").get(0).asString()).isEqualTo("ALL");
                assertThat(host.path("SecurityOpt").get(0).asString()).isEqualTo("no-new-privileges");
                assertThat(host.path("Init").asBoolean()).isTrue();
                assertThat(host.path("RestartPolicy").path("Name").asString())
                    .isEqualTo("no");
                assertThat(host.has("PortBindings")).isFalse();
            })
            .andRespond(withSuccess("{\"Id\":\"abc123\",\"Warnings\":[]}", MediaType.APPLICATION_JSON));

        assertThat(runtime.create(KEY)).isEqualTo(new BrowserRef("abc123"));
        server.verify();
    }


    @Test
    @DisplayName("목록은 브라우저 라벨로 거르고 꺼진 것까지 받아 주인 키와 켜짐을 읽는다")
    void listsContainersFilteredByLabel() {
        server.expect(request -> {
            URI uri = request.getURI();
            assertThat(uri.getPath()).isEqualTo("/containers/json");
            String query = URLDecoder.decode(uri.getRawQuery(), StandardCharsets.UTF_8);
            assertThat(query).contains("all=1").contains("filters={\"label\":[\"fos-browser=1\"]}");
        })
            .andExpect(method(HttpMethod.GET))
            .andRespond(withSuccess("""
                        [{"Id":"a1","State":"running","Labels":{"fos-browser":"1","fos-browser-user":"%s"}},
                         {"Id":"a2","State":"exited","Labels":{"fos-browser":"1"}}]
                        """.formatted(KEY), MediaType.APPLICATION_JSON));

        List<HostedBrowser> containers = runtime.list();

        assertThat(containers)
            .containsExactly(new HostedBrowser(new BrowserRef("a1"), KEY, true), new HostedBrowser(new BrowserRef("a2"), null, false));
    }


    @Test
    @DisplayName("켜기, 멈추기, 지우기는 정한 경로로 부르고 없는 컨테이너의 멈추기와 지우기는 성공으로 본다")
    void startsStopsAndRemovesContainer() {
        server.expect(requestTo(BASE + "/containers/abc/start"))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withStatus(HttpStatus.NO_CONTENT));
        server.expect(requestTo(BASE + "/containers/abc/stop?t=10"))
            .andExpect(method(HttpMethod.POST))
            .andRespond(withStatus(HttpStatus.NOT_FOUND));
        server.expect(requestTo(BASE + "/containers/abc?force=1"))
            .andExpect(method(HttpMethod.DELETE))
            .andRespond(withStatus(HttpStatus.NOT_FOUND));

        runtime.start(ABC);
        runtime.stop(ABC);
        runtime.remove(ABC);
        server.verify();
    }


    @Test
    @DisplayName("proxy 가 거절하면 상태 코드만 담은 예외를 던지고 응답 본문은 싣지 않는다")
    void failsWithoutLeakingResponseBody() {
        server.expect(requestTo(BASE + "/containers/create"))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andRespond(withStatus(HttpStatus.FORBIDDEN)
                .body("policy rejected secret-detail")
                .contentType(MediaType.TEXT_PLAIN));

        assertThatThrownBy(() -> runtime.create(KEY))
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("403")
            .hasMessageNotContaining("secret-detail");
    }


    @Test
    @DisplayName("만들기나 켜기를 reason 이 capacity 인 403 으로 거절하면 상한 오류로 알려 기다릴 수 있게 한다")
    void reportsCapacityRefusal() {
        server.expect(requestTo(BASE + "/containers/create")).andRespond(refused(HttpStatus.FORBIDDEN, "{\"reason\":\"capacity\",\"message\":\"x\"}"));
        server.expect(requestTo(BASE + "/containers/abc/start")).andRespond(refused(HttpStatus.FORBIDDEN, "{\"reason\":\"capacity\"}"));

        assertThatThrownBy(() -> runtime.create(KEY))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_CAPACITY));
        assertThatThrownBy(() -> runtime.start(new BrowserRef("abc")))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_CAPACITY));
    }


    @Test
    @DisplayName("reason 이 없거나 다른 403 과, 403 이 아닌 거절은 상한이 아니라 켜기 실패로 다룬다")
    void otherRefusalsAreNotCapacity() {
        server.expect(requestTo(BASE + "/containers/create")).andRespond(refused(HttpStatus.FORBIDDEN, "{\"message\":\"policy\"}"));
        server.expect(requestTo(BASE + "/containers/create")).andRespond(refused(HttpStatus.FORBIDDEN, "{\"reason\":\"policy\"}"));
        server.expect(requestTo(BASE + "/containers/create")).andRespond(refused(HttpStatus.FORBIDDEN, "not json"));
        server.expect(requestTo(BASE + "/containers/create")).andRespond(refused(HttpStatus.CONFLICT, "{\"reason\":\"capacity\"}"));

        for (int call = 0; call < 4; call++) {
            assertThatThrownBy(() -> runtime.create(KEY)).isExactlyInstanceOf(IllegalStateException.class);
        }
    }


    private static DefaultResponseCreator refused(HttpStatus status, String body) {
        return withStatus(status).body(body).contentType(MediaType.APPLICATION_JSON);
    }


    @Test
    @DisplayName("찾은 길은 브라우저 망의 IP 와 기준 포트에서 둘 뒤인 서비스 포트이고 컨테이너가 없으면 비어 있다")
    void locatesServiceOnBrowserNetwork() {
        server.expect(requestTo(BASE + "/containers/abc/json"))
            .andRespond(withSuccess("""
                        {"NetworkSettings":{"Networks":{"other":{"IPAddress":"198.51.100.9"},
                          "example-browser":{"IPAddress":"192.0.2.10"}}}}
                        """, MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/containers/gone/json")).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(routes.route(ABC)).as("찾기 전").isEmpty();
        assertThat(runtime.locate(ABC)).isTrue();
        assertThat(runtime.locate(new BrowserRef("gone"))).isFalse();
        assertThat(routes.route(ABC)).hasValueSatisfying(route -> {
            assertThat(route.http()).isEqualTo(URI.create("http://192.0.2.10:10001"));
            assertThat(route.stream()).isEqualTo(URI.create("ws://192.0.2.10:10001"));
            assertThat(route.key()).asString(StandardCharsets.UTF_8).isEqualTo("abc");
            assertThat(route.toString()).doesNotContain("192.0.2.10", "abc");
        });
        assertThat(routes.route(new BrowserRef("gone"))).isEmpty();
        // 길을 꺼낼 때는 proxy 에 묻지 않는다
        server.verify();
    }


    @Test
    @DisplayName("다시 찾으면 바뀐 주소로 고쳐 쓰고, 컨테이너가 없거나 망에 주소가 없으면 보관한 길을 지운다")
    void keepsLatestRouteAndForgetsLostOnes() {
        String at = "{\"NetworkSettings\":{\"Networks\":{\"example-browser\":{\"IPAddress\":\"%s\"}}}}";
        for (String ip : List.of("192.0.2.10", "192.0.2.11", "", "192.0.2.12")) {
            server.expect(requestTo(BASE + "/containers/abc/json")).andRespond(withSuccess(at.formatted(ip), MediaType.APPLICATION_JSON));
        }
        server.expect(requestTo(BASE + "/containers/abc/json")).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(runtime.locate(ABC)).isTrue();
        assertThat(runtime.locate(ABC)).isTrue();
        assertThat(routes.route(ABC)).hasValueSatisfying(route -> assertThat(route.http().getHost()).isEqualTo("192.0.2.11"));
        assertThat(runtime.locate(ABC)).as("주소 없음").isFalse();
        assertThat(routes.route(ABC)).isEmpty();
        assertThat(runtime.locate(ABC)).isTrue();
        assertThat(runtime.locate(ABC)).as("컨테이너 없음").isFalse();
        assertThat(routes.route(ABC)).isEmpty();
    }


    @Test
    @DisplayName("컨테이너를 지우면 길을 지우고, 지우기나 다시 찾기가 실패하면 보관한 길을 남긴다")
    void forgetsRouteOnlyWhenRemoved() {
        server.expect(requestTo(BASE + "/containers/abc/json")).andRespond(
            withSuccess("{\"NetworkSettings\":{\"Networks\":{\"example-browser\":{\"IPAddress\":\"192.0.2.10\"}}}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/containers/abc/json")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        server.expect(requestTo(BASE + "/containers/abc?force=1")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));
        server.expect(requestTo(BASE + "/containers/abc?force=1")).andRespond(withStatus(HttpStatus.NO_CONTENT));
        runtime.locate(ABC);

        assertThatThrownBy(() -> runtime.locate(ABC)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> runtime.remove(ABC)).isInstanceOf(IllegalStateException.class);
        assertThat(routes.route(ABC)).as("실패").isPresent();
        runtime.remove(ABC);
        assertThat(routes.route(ABC)).as("지움").isEmpty();
    }


    @Test
    @DisplayName("끝난 컨테이너는 종료 코드를 주고 돌고 있거나 없는 컨테이너는 비어 있다")
    void readsExitCodeOnlyForFinishedContainers() {
        server.expect(requestTo(BASE + "/containers/done/json"))
            .andRespond(
                withSuccess("{\"State\":{\"Status\":\"exited\",\"ExitCode\":21}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/containers/live/json"))
            .andRespond(
                withSuccess("{\"State\":{\"Status\":\"running\",\"ExitCode\":0}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(BASE + "/containers/gone/json")).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThat(runtime.exitCode(new BrowserRef("done"))).isEqualTo(OptionalInt.of(21));
        assertThat(runtime.exitCode(new BrowserRef("live"))).isEqualTo(OptionalInt.empty());
        assertThat(runtime.exitCode(new BrowserRef("gone"))).isEqualTo(OptionalInt.empty());
    }
}

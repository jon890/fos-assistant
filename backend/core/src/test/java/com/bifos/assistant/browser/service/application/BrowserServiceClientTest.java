package com.bifos.assistant.browser.service.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.service.FakeServiceEndpoint;
import com.bifos.assistant.browser.service.FakeServiceRoutes;
import com.bifos.assistant.browser.service.application.dto.ServiceReply;
import com.bifos.assistant.browser.service.application.dto.ServiceRequest;
import com.bifos.assistant.browser.service.application.dto.ServiceResponse;
import com.bifos.assistant.browser.service.application.port.BrowserServiceTransport;
import com.bifos.assistant.browser.service.application.support.BrowserActionLog;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceOperation;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.testsupport.CapturedLogs;
import com.bifos.assistant.testsupport.InMemoryServerSecrets;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserLoginLink.Action;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import java.time.Clock;
import com.bifos.assistant.browser.domain.BrowserRemoteScreen;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;

class BrowserServiceClientTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String CONTAINER = "container-a";
    private static final BrowserRef BROWSER = new BrowserRef(CONTAINER);
    private static final Duration DEADLINE = Duration.ofSeconds(5);

    private final MovingClock clock = new MovingClock(Instant.parse("2026-12-09T00:00:00Z"));
    private final InMemoryServerSecrets secrets = new InMemoryServerSecrets();
    private final BrowserServiceSecret secret = new BrowserServiceSecret(secrets);
    private final FakeServiceEndpoint service = new FakeServiceEndpoint(clock, ServiceKeys.containerKey(secret.secret(), CONTAINER));
    private final List<ServiceRequest> sent = new ArrayList<>();
    /** 앞에서부터 이 횟수만큼은 닿지 못한다. */
    private int unreachable;


    @Test
    @DisplayName("ready 를 그 컨테이너의 열쇠로 서명해 서비스 포트로 보내고, 서명이 맞는 응답의 결과를 돌려준다")
    void signsReadyAndReturnsTheResult() {
        ServiceReply reply = client().call(ServiceOperation.READY, BROWSER, DEADLINE, false);

        assertThat(reply).isInstanceOfSatisfying(ServiceReply.Ok.class, ok -> {
            assertThat(ok.result().path("chromium").asBoolean()).isTrue();
            assertThat(ok.result().path("operations").toString()).contains("ready", "startup.trim");
        });
        ServiceRequest request = sent.getFirst();
        assertThat(request.uri()).isEqualTo(URI.create("http://browser-host:9002/v1/ready"));
        assertThat(request.method()).isEqualTo("GET");
        assertThat(request.headers().get(ServiceSignature.CALLER)).isEqualTo("system");
        assertThat(request.headers().get(ServiceSignature.DEADLINE)).isEqualTo("5000");
        assertThat(request.headers().get(ServiceSignature.NONCE)).matches("^[A-Za-z0-9_-]{16,64}$");
    }


    @Test
    @DisplayName("Control Plane 이 다시 떠 클라이언트를 새로 만들어도 같은 컨테이너 번호로 ready 가 통한다")
    void sameContainerKeyAfterRestart() {
        BrowserServiceClient restarted = new BrowserServiceClient(FakeServiceRoutes.of(new BrowserServiceSecret(secrets)), transport(), properties(), clock);

        assertThat(restarted.call(ServiceOperation.READY, BROWSER, DEADLINE, false)).isInstanceOf(ServiceReply.Ok.class);
    }


    @Test
    @DisplayName("서비스가 다른 열쇠를 갖고 있으면 서명 없는 bad_auth 가 오고 닿지 못한 것으로 본다")
    void differentKeyIsUnreachable() {
        service.key(ServiceKeys.containerKey(secret.secret(), "container-b"));

        assertThat(client().call(ServiceOperation.READY, BROWSER, DEADLINE, false)).isInstanceOf(ServiceReply.Unreachable.class);
        assertThat(service.served()).as("동작까지 가지 못한다").isEmpty();
    }


    @Test
    @DisplayName("열쇠 파일을 받지 못한 서비스의 no_key 와 서명이 틀린 응답은 닿지 못한 것으로 본다")
    void unsignedOrForgedRepliesAreUnreachable() {
        service.key(null);
        assertThat(client().call(ServiceOperation.READY, BROWSER, DEADLINE, false)).isInstanceOf(ServiceReply.Unreachable.class);

        BrowserServiceTransport forged = request -> Optional.of(new ServiceResponse(
            200, "0".repeat(64), "{\"ok\":true,\"result\":{\"chromium\":true}}".getBytes()));
        BrowserServiceClient client = new BrowserServiceClient(FakeServiceRoutes.of(secret), forged, properties(), clock);
        assertThat(client.call(ServiceOperation.READY, BROWSER, DEADLINE, false)).isInstanceOf(ServiceReply.Unreachable.class);
    }


    @Test
    @DisplayName("시각이 60초 넘게 어긋나면 서비스가 서명한 stale_request 로 거절하고 그 code 를 돌려준다")
    void staleTimeIsRejectedWithCode() {
        FakeServiceEndpoint late = new FakeServiceEndpoint(
            Clock.offset(clock, Duration.ofSeconds(61)), ServiceKeys.containerKey(secret.secret(), CONTAINER));
        BrowserServiceClient client = new BrowserServiceClient(FakeServiceRoutes.of(secret), request -> Optional.of(late.answer(request)), properties(), clock);

        assertThat(client.call(ServiceOperation.READY, BROWSER, DEADLINE, false))
            .isInstanceOfSatisfying(ServiceReply.Failed.class, failed -> assertThat(failed.code()).isEqualTo("stale_request"));
        assertThat(late.served()).isEmpty();
    }


    @Test
    @DisplayName("서비스가 서명한 실패는 code 를 돌려주고 다시 보내지 않는다")
    void signedFailureIsNotRetried() {
        service.chromium(false);

        assertThat(client().call(ServiceOperation.STARTUP_TRIM, BROWSER, DEADLINE, true))
            .isInstanceOfSatisfying(ServiceReply.Failed.class, failed -> assertThat(failed.code()).isEqualTo("chromium_unreachable"));
        assertThat(sent).hasSize(1);
    }


    @Test
    @DisplayName("닿지 못하면 ready 가 답할 때까지 기다렸다가 새 서명으로 한 번 다시 보낸다")
    void waitsForRestartAndResendsOnce() {
        unreachable = 3;

        ServiceReply reply = client().call(ServiceOperation.STARTUP_TRIM, BROWSER, DEADLINE, true);

        assertThat(reply).isInstanceOfSatisfying(ServiceReply.Ok.class, ok -> assertThat(ok.result().path("closed").asInt()).isEqualTo(2));
        assertThat(sent).extracting(request -> request.uri().getPath())
            .containsExactly("/v1/startup.trim", "/v1/ready", "/v1/ready", "/v1/ready", "/v1/startup.trim");
        assertThat(sent.getFirst().headers().get(ServiceSignature.NONCE))
            .as("다시 보낼 때 nonce 를 새로 만든다").isNotEqualTo(sent.getLast().headers().get(ServiceSignature.NONCE));
        assertThat(service.served()).as("동작은 한 번만 돈다").containsExactly("/v1/ready", "/v1/startup.trim");
    }


    @Test
    @DisplayName("ready 가 닿지 못하다가 답하면 그 답을 돌려주고 한 번 더 보내지 않는다")
    void readyReturnsTheFirstAnswerAfterRestart() {
        unreachable = 2;

        assertThat(client().call(ServiceOperation.READY, BROWSER, DEADLINE, true)).isInstanceOf(ServiceReply.Ok.class);
        assertThat(sent).hasSize(3);
    }


    @Test
    @DisplayName("기다리는 시간이 지나도 닿지 못하면 닿지 못함으로 끝낸다")
    void givesUpAfterRestartWait() {
        unreachable = Integer.MAX_VALUE;

        assertThat(client().call(ServiceOperation.READY, BROWSER, DEADLINE, true)).isInstanceOf(ServiceReply.Unreachable.class);
        assertThat(sent).as("처음 한 번과 10초 동안 0.5초마다").hasSize(21);
    }


    @Test
    @DisplayName("기다리지 말라고 부르면 닿지 못했을 때 한 번만 보낸다")
    void doesNotWaitWhenAskedNotTo() {
        unreachable = Integer.MAX_VALUE;

        assertThat(client().call(ServiceOperation.READY, BROWSER, DEADLINE, false)).isInstanceOf(ServiceReply.Unreachable.class);
        assertThat(sent).hasSize(1);
    }


    @Test
    @DisplayName("지원하지 않는 기존 브라우저에는 파비콘 후보 요청을 보내지 않는다")
    void doesNotRequestDisplayFromOlderImage() {
        ObjectNode oldReady = JsonMapper.builder().build().createObjectNode();
        oldReady.putArray("operations").add("ready").add("login.read");
        service.answerResult("ready", oldReady);
        var logins = new BrowserServiceLogins(client());
        var target = new Target(BROWSER);

        assertThat(logins.call(target, Action.SITE_DISPLAY, Map.of("tabId", "tab-a")).isEmpty()).isTrue();
        assertThat(sent).extracting(request -> request.uri().getPath()).containsExactly("/v1/ready");
    }


    @Test
    @DisplayName("로그인 값과 인증번호가 전송문과 오류에 남지 않고 응답을 잃어도 제출과 쿠키 삭제를 반복하지 않는다")
    void sealsLoginAndNeverResubmits() {
        BrowserServiceLogins logins = new BrowserServiceLogins(client());
        Target target = new Target(BROWSER);
        Map<String, String> values = Map.of("password", "synthetic-password-only", "code", "synthetic-otp-only");
        unreachable = 10;
        for (Action action : List.of(Action.FILL, Action.AUTH)) {
            assertThatThrownBy(() -> logins.call(target, action, Map.of("values", values)))
                .isInstanceOf(IllegalStateException.class).hasMessage("login operation failed");
        }
        assertThatThrownBy(() -> logins.clearCookies(target, List.of("example.com"))).isInstanceOf(IllegalStateException.class);
        assertThat(sent).extracting(request -> request.uri().getPath()).containsExactly("/v1/login.fill", "/v1/login.auth", "/v1/cookies.clear");
        assertThat(sent).extracting(request -> request.headers().get(ServiceSignature.CALLER)).containsExactly("login", "login", "system");
        for (ServiceRequest request : sent) {
            assertThat(new String(request.body(), StandardCharsets.UTF_8)).contains("ciphertext", "tag")
                .doesNotContain("synthetic-password-only", "synthetic-otp-only", "example.com", "values");
        }
    }


    @Test
    @DisplayName("저장한 값을 넣는 요청은 일을 시킨 대화의 번호를 봉인한 본문에 담고, 대화를 모르면 담지 않는다")
    void sealsConversationOfPickedFill() {
        List<JsonNode> bodies = new ArrayList<>();
        BrowserServiceClient recording = mock(BrowserServiceClient.class, call -> {
            // 보낸 뒤 본문을 지우므로 그 자리에서 읽는다
            bodies.add(JsonMapper.builder().build().readTree((byte[])call.getArgument(5)));
            return new ServiceReply.Ok(JsonMapper.builder().build().createObjectNode());
        });
        BrowserServiceLogins logins = new BrowserServiceLogins(recording);
        Target target = new Target(BROWSER);
        for (Target each : List.of(target.of(9_007_199_254_740_993L), target)) {
            logins.fillPicked(each, Map.of("tabId", "A"));
        }

        assertThat(bodies).allMatch(body -> body.path("tabId").asString().equals("A"));
        assertThat(bodies.getFirst().path("conversation").asString()).isEqualTo("9007199254740993");
        assertThat(bodies.getLast().has("conversation")).isFalse();
    }


    @Test
    @DisplayName("간편인증 요청이 마감을 넘겨 서비스가 서명한 504 로 답하면, 누르기 전에 막힌 거절과 나누어 시간 초과로 알리고 다시 보내지 않는다")
    void tellsSignedTimeoutFromRefusal() {
        BrowserServiceLogins logins = new BrowserServiceLogins(client());
        Target target = new Target(BROWSER);
        service.answerWith("login.auth", "timeout");

        assertThatThrownBy(() -> logins.call(target, Action.AUTH, Map.of()))
            .isInstanceOfSatisfying(BrowserLoginLink.Refused.class, refused -> assertThat(refused.code()).isEqualTo("timeout"));
        service.answerWith("login.auth", "unknown_operation");
        assertThatThrownBy(() -> logins.call(target, Action.AUTH, Map.of()))
            .isInstanceOfSatisfying(BrowserLoginLink.Refused.class, refused -> assertThat(refused.code()).isEqualTo("login_failed"));
        assertThat(sent).hasSize(2);
    }


    @Test
    @DisplayName("로그인 화면 읽기가 끊기면 준비 확인 뒤 새 서명과 다른 암호문으로 한 번만 다시 읽는다")
    void retriesReadWithFreshSeal() {
        BrowserServiceClient client = new BrowserServiceClient(FakeServiceRoutes.of(secret), request -> {
            sent.add(request);
            return request.uri().getPath().equals("/v1/ready") ? Optional.of(service.answer(request)) : Optional.empty();
        }, properties(), clock);
        client.pause = clock::advance;
        assertThatThrownBy(() -> new BrowserServiceLogins(client).call(new Target(BROWSER), Action.READ, Map.of("tabId", "A")))
            .isInstanceOf(IllegalStateException.class);
        assertThat(sent).extracting(request -> request.uri().getPath()).containsExactly("/v1/login.read", "/v1/ready", "/v1/login.read");
        assertThat(sent.getFirst().body()).isNotEqualTo(sent.getLast().body());
        assertThat(sent.getFirst().headers().get(ServiceSignature.NONCE)).isNotEqualTo(sent.getLast().headers().get(ServiceSignature.NONCE));
    }


    @Test
    @DisplayName("로그인 감지는 탭과 구독 번호가 맞는 수락을 기다리고 닫은 뒤의 사건은 버린다")
    void acceptsWatchForBoundTabOnly() {
        List<Consumer<JsonNode>> incoming = new ArrayList<>();
        List<JsonNode> events = new ArrayList<>();
        List<String> closed = new ArrayList<>();
        BrowserServiceTransport stream = new BrowserServiceTransport() {
            @Override
            public Optional<ServiceResponse> send(ServiceRequest request) {
                throw new AssertionError();
            }


            @Override
            public BrowserRemoteScreen.Connection connect(ServiceRequest request, byte[] key, Consumer<JsonNode> receive, Runnable lost) {
                assertThat(request.uri().getScheme()).isEqualTo("ws");
                assertThat(request.uri().getPath()).isEqualTo("/v1/login.watch");
                assertThat(request.headers().get(ServiceSignature.CALLER)).isEqualTo("login");
                return new BrowserRemoteScreen.Connected(new BrowserRemoteScreen.Channel() {
                    @Override
                    public void send(Map<String, ?> message) {
                        var accepted = JsonMapper.builder().build().createObjectNode().put("tabId", "A")
                            .put("subscription", message.get("subscription").toString()).put("type", "accepted");
                        receive.accept(accepted);
                        incoming.add(receive);
                        receive.accept(accepted.deepCopy().put("type", "alert"));
                    }


                    @Override
                    public void close(String reason) {
                        closed.add(reason);
                    }
                });
            }
        };
        var serviceLink = new BrowserServiceLogins(new BrowserServiceClient(FakeServiceRoutes.of(secret), stream, properties(), clock));
        Runnable stop = serviceLink.watch(new Target(BROWSER), "A", "card", null, events::add, () -> {
        });
        assertThat(events).hasSize(1);
        var event = events.getFirst();
        assertThatThrownBy(() -> incoming.getFirst().accept(((ObjectNode)event).deepCopy().put("tabId", "B")))
            .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> incoming.getFirst().accept(((ObjectNode)event).deepCopy().put("subscription", "other")))
            .isInstanceOf(IllegalStateException.class);
        stop.run();
        stop.run();
        incoming.getFirst().accept(event);
        assertThat(events).hasSize(1);
        assertThat(closed).hasSize(1);
    }


    @Test
    @DisplayName("찾아 둔 길이 없는 브라우저면 보내지도 기다리지도 않고 닿지 못한 것으로 답한다")
    void unknownRouteIsUnreachableWithoutSending() {
        BrowserServiceClient client = new BrowserServiceClient(browser -> Optional.empty(), transport(), properties(), clock);
        client.pause = duration -> {
            throw new AssertionError("기다렸다");
        };

        assertThat(client.call(ServiceOperation.READY, BROWSER, DEADLINE, true)).isInstanceOf(ServiceReply.Unreachable.class);
        assertThat(client.connect(new Target(BROWSER), event -> {
        }, () -> {
        })).isEqualTo(new BrowserRemoteScreen.Unreachable("NoRoute"));
        assertThatThrownBy(() -> new BrowserServiceLogins(client).watch(new Target(BROWSER), "A", "card", null, event -> {
        }, () -> {
        })).satisfies(ex -> assertThat(FailureCause.trace(ex)).as("로그인 감지의 경고에 쓰는 글").contains("kind=NoRoute"));
        assertThat(sent).isEmpty();
    }


    @Test
    @DisplayName("스트림을 잇지 못하는 전송이면 원격 화면은 닿지 못함이 아니라 지원하지 않음이고, 로그인 감지는 실패한다")
    void transportWithoutStreamIsUnsupported() {
        assertThat(client().connect(new Target(BROWSER), event -> {
        }, () -> {
        })).isInstanceOf(BrowserRemoteScreen.Unsupported.class);
        assertThatThrownBy(() -> new BrowserServiceLogins(client()).watch(new Target(BROWSER), "A", "card", null, event -> {
        }, () -> {
        })).isInstanceOf(IllegalStateException.class);
    }


    @Test
    @DisplayName("찾아 둔 길이 없거나 스트림을 잇지 못하면 원인의 종류를 담아 실패 한 줄을 남긴다")
    void logsRefusedConnections() {
        BrowserServiceClient noRoute = new BrowserServiceClient(browser -> Optional.empty(), transport(), properties(), clock);
        try (CapturedLogs logs = CapturedLogs.of(BrowserActionLog.class)) {
            noRoute.call(ServiceOperation.SCREEN_ACT, BROWSER, DEADLINE, false);
            noRoute.connect(new Target(BROWSER), event -> {
            }, () -> {
            });
            client().connect(new Target(BROWSER), event -> {
            }, () -> {
            });

            assertThat(logs.messages(Level.INFO)).extracting(line -> line.replaceAll(".* op=(\\S+) .* result=(\\w+) code=(\\w+) .* kind=(\\w+) .*", "$1 $2 $3 $4"))
                .containsExactly("screen.act failed unreachable null", "screen.stream failed unreachable NoRoute", "screen.stream failed unreachable Unsupported");
        }
    }


    @Test
    @DisplayName("동작마다 정한 칸을 로그 한 줄로 남기고, 주소와 화면 글, 넣은 글, 비밀번호는 남기지 않는다")
    void logsOneLinePerActionWithoutPrivateContent() {
        ObjectNode acted = JSON.createObjectNode().put("tabId", "tab-private").put("done", 2).put("url", "https://private-site.example/?q=private-query");
        acted.putObject("page").put("text", "private-screen");
        service.answerResult("screen.act", acted);
        BrowserServiceLogins logins = new BrowserServiceLogins(client());
        try (CapturedLogs logs = CapturedLogs.of(BrowserActionLog.class)) {
            MDC.put("execution_id", "42");
            client().call(ServiceOperation.SCREEN_ACT, BROWSER, DEADLINE, false, "tool",
                "{\"url\":\"https://private-site.example/\",\"steps\":[{\"text\":\"private-typed\"}]}".getBytes(StandardCharsets.UTF_8));
            MDC.remove("execution_id");
            service.answerWith("login.fill", "unknown_operation");
            assertThatThrownBy(() -> logins.call(new Target(BROWSER), Action.FILL, Map.of("password", "private-password")))
                .isInstanceOf(BrowserLoginLink.Refused.class);

            assertThat(logs.events()).hasSize(2);
            assertThat(logs.messages(Level.INFO).getFirst())
                .matches("browser action op=screen\\.act caller=tool ms=\\d+ result=ok code=null steps=2 kind=null executionId=42");
            assertThat(logs.messages(Level.INFO).getLast()).as("부른 쪽에 알리지 않는 원인도 로그에는 남는다")
                .matches("browser action op=login\\.fill caller=login ms=\\d+ result=failed code=unknown_operation steps=null kind=null executionId=null");
            for (ILoggingEvent event : logs.events()) {
                assertThat(event.getKeyValuePairs()).extracting(pair -> pair.key)
                    .containsExactly("op", "caller", "ms", "result", "code", "steps", "kind");
                assertThat(event.getFormattedMessage() + event.getKeyValuePairs()).doesNotContain("private");
            }
        } finally {
            MDC.remove("execution_id");
        }
    }


    @Test
    @DisplayName("닿지 못한 동작은 unreachable 로 남기고, 서비스가 보낸 원인과 종류가 낱말 모양이 아니면 원문을 남기지 않는다")
    void logsUnreachableAndHidesUnreadableCause() {
        try (CapturedLogs logs = CapturedLogs.of(BrowserActionLog.class)) {
            unreachable = 1;
            client().call(ServiceOperation.SCREEN_ACT, BROWSER, DEADLINE, false);
            BrowserActionLog.replied(ServiceOperation.SCREEN_READ, "tool", System.nanoTime(), new ServiceReply.Failed(
                "https://private-site.example/", JSON.createObjectNode().put("kind", "private screen text")));

            assertThat(logs.messages(Level.INFO)).hasSize(2);
            assertThat(logs.messages(Level.INFO).getFirst()).contains("op=screen.act", "result=failed code=unreachable");
            assertThat(logs.messages(Level.INFO).getLast()).contains("result=failed code=? steps=null kind=?").doesNotContain("private");
        }
    }


    @Test
    @DisplayName("이어 둔 화면 연결은 열기와 닫기만 한 줄씩 남기고 사람의 입력과 겹친 끊김은 남기지 않는다")
    void logsOnlyOpenAndCloseOfTheRemoteScreen() {
        List<Runnable> losses = new ArrayList<>();
        List<Consumer<JsonNode>> events = new ArrayList<>();
        BrowserServiceClient client = new BrowserServiceClient(FakeServiceRoutes.of(secret), streaming(events, losses), properties(), clock);
        Target target = new Target(BROWSER);
        try (CapturedLogs logs = CapturedLogs.of(BrowserActionLog.class)) {
            BrowserRemoteScreen.Channel closed = opened(client.connect(target, event -> {
            }, () -> {
            }));
            events.getFirst().accept(JSON.createObjectNode().put("type", "attached"));
            closed.send(Map.of("type", "input", "text", "private-typed"));
            closed.close("replaced");
            losses.getFirst().run();
            client.connect(target, event -> {
            }, () -> {
            });
            losses.getLast().run();

            assertThat(logs.messages(Level.INFO)).hasSize(4).allMatch(line -> line.startsWith("browser action op=screen.stream caller=screen "))
                .noneMatch(line -> line.contains("private"));
            assertThat(logs.messages(Level.INFO)).extracting(line -> line.replaceAll(".* result=(\\w+) code=(\\w+) .* kind=(\\w+) .*", "$1 $2 $3"))
                .containsExactly("ok null open", "ok null replaced", "ok null open", "failed connection_lost null");
        }
    }


    @Test
    @DisplayName("원격 화면이 탭에 붙지 못하고 닫히면 성공이 아니라 실패로 남기고, 붙은 뒤의 중지는 성공으로 남긴다")
    void logsUnattachedScreenAsFailed() {
        assertThat(closing(ServiceOperation.SCREEN_STREAM, "accepted")).isEqualTo("failed not_connected stopped");
        assertThat(closing(ServiceOperation.SCREEN_STREAM, "attached")).isEqualTo("ok null stopped");
    }


    @Test
    @DisplayName("로그인 감지가 수락되지 못하고 닫히면 성공이 아니라 실패로 남기고, 수락된 뒤의 중지는 성공으로 남긴다")
    void logsUnacceptedLoginWatchAsFailed() {
        assertThat(closing(ServiceOperation.LOGIN_WATCH, "alert")).isEqualTo("failed not_connected stopped");
        assertThat(closing(ServiceOperation.LOGIN_WATCH, "accepted")).isEqualTo("ok null stopped");
    }


    /** 그 사건 하나를 받은 뒤 까닭 없이 닫은 연결의 마지막 줄에서 결과, 원인, 종류만 고른다. */
    private String closing(ServiceOperation operation, String event) {
        List<Consumer<JsonNode>> events = new ArrayList<>();
        BrowserServiceClient client = new BrowserServiceClient(FakeServiceRoutes.of(secret), streaming(events, new ArrayList<>()), properties(), clock);
        try (CapturedLogs logs = CapturedLogs.of(BrowserActionLog.class)) {
            BrowserRemoteScreen.Channel channel = opened(client.connect(operation, "test", new Target(BROWSER), message -> {
            }, () -> {
            }));
            events.getFirst().accept(JSON.createObjectNode().put("type", event));
            channel.close(null);
            return logs.messages(Level.INFO).getLast().replaceAll(".* result=(\\w+) code=(\\w+) .* kind=(\\w+) .*", "$1 $2 $3");
        }
    }


    private static BrowserRemoteScreen.Channel opened(BrowserRemoteScreen.Connection connection) {
        return ((BrowserRemoteScreen.Connected) connection).channel();
    }


    /** 보낸 입력을 버리고, 받는 사건과 끊김을 테스트가 일으키는 연결이다. */
    private static BrowserServiceTransport streaming(List<Consumer<JsonNode>> events, List<Runnable> losses) {
        return new BrowserServiceTransport() {
            @Override
            public Optional<ServiceResponse> send(ServiceRequest request) {
                throw new AssertionError();
            }


            @Override
            public BrowserRemoteScreen.Connection connect(ServiceRequest request, byte[] key, Consumer<JsonNode> receive, Runnable lost) {
                events.add(receive);
                losses.add(lost);
                return new BrowserRemoteScreen.Connected(mock(BrowserRemoteScreen.Channel.class));
            }
        };
    }


    private BrowserServiceClient client() {
        BrowserServiceClient client = new BrowserServiceClient(FakeServiceRoutes.of(secret), transport(), properties(), clock);
        client.pause = clock::advance;
        return client;
    }


    private BrowserServiceTransport transport() {
        return request -> {
            sent.add(request);
            if (unreachable > 0) {
                unreachable--;
                return Optional.empty();
            }
            return Optional.of(service.answer(request));
        };
    }


    private static LiveProperties<BrowserProperties> properties() {
        return LiveProperties.fixed(BrowserProperties.class, new BrowserProperties(
            false, null, null, null, null, null, null, null, 1024, null, null, null, 2,
            Duration.ofMinutes(10), Duration.ofSeconds(30), Duration.ofMinutes(30), Duration.ofMinutes(30),
            null, Duration.ofSeconds(10), 4, null));
    }


    /** 쉬는 만큼 앞으로 가는 시계다. */
    private static final class MovingClock extends Clock {

        private Instant now;


        private MovingClock(Instant start) {
            this.now = start;
        }


        void advance(Duration duration) {
            now = now.plus(duration);
        }


        @Override
        public Instant instant() {
            return now;
        }


        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }


        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }
}

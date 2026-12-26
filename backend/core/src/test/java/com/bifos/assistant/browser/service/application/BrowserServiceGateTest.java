package com.bifos.assistant.browser.service.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.ServiceState;
import com.bifos.assistant.browser.domain.ServiceVersion;
import com.bifos.assistant.browser.service.FakeServiceEndpoint;
import com.bifos.assistant.browser.service.application.dto.ServiceResponse;
import com.bifos.assistant.browser.service.application.port.BrowserServiceTransport;
import com.bifos.assistant.browser.service.domain.ServiceKeys;
import com.bifos.assistant.browser.service.domain.ServiceSignature;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.InMemoryServerSecrets;
import com.bifos.assistant.testsupport.NoopBrowserProfileStore;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BrowserServiceGateTest {

    private static final String CONTAINER = "container-a";
    private static final String PROFILE = "a".repeat(64);
    private static final URI CDP = URI.create("http://browser-host:9000");

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-09T00:00:00Z"), ZoneOffset.UTC);
    private final BrowserServiceSecret secret = new BrowserServiceSecret(new InMemoryServerSecrets());
    private final byte[] containerKey = ServiceKeys.containerKey(secret.secret(), CONTAINER);
    private final FakeServiceEndpoint service = new FakeServiceEndpoint(clock, containerKey);
    private final List<String> written = new ArrayList<>();
    private final List<String> deleted = new ArrayList<>();
    private final List<String> pruned = new ArrayList<>();
    private static final String COMMIT = "c".repeat(40);
    private static final String OPERATIONS = "[\"ready\",\"startup.trim\",\"screen.tabs\",\"screen.windows\",\"screen.blank\",\"screen.frame\",\"screen.close\",\"screen.read\",\"screen.screenshot\","
        + "\"document.read\",\"screen.trim\",\"screen.recover\",\"screen.navigate\","
        + "\"screen.act\",\"screen.stop\",\"screen.entry\",\"login.open\",\"login.reopen\",\"login.read\",\"login.picture\",\"login.press\",\"login.keep\",\"login.fill\",\"login.auth\",\"login.watch\",\"login.tabs\",\"login.resume\",\"login.clear\",\"login.close\",\"login.marked\",\"cookies.clear\"]";
    private BrowserServiceTransport transport = request -> Optional.of(service.answer(request));
    private boolean deleteFails;
    /** 설정의 기대 commit 이다. 비어 있으면 비교하지 않는다. */
    private String expectedCommit;


    @Test
    @DisplayName("서명이 확인된 준비 응답에 쓰려는 동작이 모두 있고 Chromium 이 답하면 준비됐다")
    void readyWhenOperationsCompleteAndChromiumAnswers() {
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).isEqualTo(ServiceState.READY);
    }


    @Test
    @DisplayName("이전 이미지가 임시 탭 열기와 로그인 끝 확인을 함께 제공해도 자동 조작을 허용한다")
    void acceptsLegacyOperations() {
        transport = readyAnswering("null", true, OPERATIONS.replace("]", ",\"screen.temporary.open\",\"login.check\"]"));

        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).isEqualTo(ServiceState.READY);
    }


    @Test
    @DisplayName("파비콘 읽기와 받은 파일 동작이 없는 기존 브라우저 이미지도 자동 조작을 시작할 수 있다")
    void displayIsOptionalForAutomation() {
        transport = readyAnswering("null", true, OPERATIONS);

        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).isEqualTo(ServiceState.READY);
    }


    @Test
    @DisplayName("끝난 인증 탭을 일반 탭으로 바꾸는 동작이 없는 옛 이미지도 도는 브라우저를 끄지 않고 자동 조작과 새 기동에 쓴다")
    void readyWithoutTabRelease() {
        assertThat(OPERATIONS).doesNotContain("login.release");
        transport = readyAnswering("null", true, OPERATIONS.replace("]", ",\"screen.dialog\",\"screen.stream\"]"));

        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).isEqualTo(ServiceState.READY);
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.STARTUP, false)).isEqualTo(ServiceState.READY);
    }


    @Test
    @DisplayName("동작은 모두 있는데 Chromium 이 답하지 않으면 Chromium 이 죽은 것으로 본다")
    void chromiumDownWhenServiceSaysSo() {
        service.chromium(false);

        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).isEqualTo(ServiceState.CHROMIUM_DOWN);
    }


    @Test
    @DisplayName("서비스가 서명해 준 준비 응답의 시간 초과와 Chromium 닿지 못함은 닿지 못함이 아니라 Chromium 이 죽은 것으로 본다")
    void chromiumDownWhenSignedReadyTimesOut() {
        for (String code : List.of("timeout", "chromium_unreachable")) {
            transport = request -> {
                String nonce = request.headers().get(ServiceSignature.NONCE);
                byte[] body = ("{\"ok\":false,\"code\":\"" + code + "\"}").getBytes(StandardCharsets.UTF_8);
                return Optional.of(new ServiceResponse(504, ServiceSignature.response(ServiceKeys.authKey(containerKey), nonce, 504, body), body));
            };

            assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).as(code).isEqualTo(ServiceState.CHROMIUM_DOWN);
        }
    }


    @Test
    @DisplayName("준비 응답의 attached 가 참일 때만 서비스가 Chromium 에 붙은 것이고, 닿지 못하면 붙지 않은 것이다")
    void attachedComesFromReady() {
        assertThat(gate().attached(CONTAINER, CDP)).isTrue();

        service.chromium(false);
        assertThat(gate().attached(CONTAINER, CDP)).isFalse();

        transport = request -> Optional.empty();
        assertThat(gate().attached(CONTAINER, CDP)).isFalse();
    }


    @Test
    @DisplayName("서명이 확인된 준비 응답의 동작 목록이 모자라면 맞지 않는 브라우저다")
    void mismatchWhenOperationsAreMissing() {
        transport = request -> {
            String nonce = request.headers().get(ServiceSignature.NONCE);
            byte[] body = "{\"ok\":true,\"result\":{\"service\":\"fos-browser-service\",\"operations\":[\"ready\"],\"chromium\":true}}"
                .getBytes(StandardCharsets.UTF_8);
            return Optional.of(new ServiceResponse(200, ServiceSignature.response(ServiceKeys.authKey(containerKey), nonce, 200, body), body));
        };

        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).isEqualTo(ServiceState.MISMATCH);
    }


    @Test
    @DisplayName("기대 commit 이 설정됐고 준비 응답의 commit 이 같으면 준비됐다")
    void readyWhenCommitMatches() {
        expectedCommit = COMMIT;
        transport = readyAnswering("\"" + COMMIT + "\"", true);

        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).isEqualTo(ServiceState.READY);
    }


    @Test
    @DisplayName("기대 commit 이 설정됐는데 준비 응답의 commit 이 다르거나 null 이거나 칸이 없으면 옛 버전으로 본다")
    void staleWhenCommitDiffersOrMissing() {
        expectedCommit = COMMIT;
        for (String commit : List.of("\"" + "d".repeat(40) + "\"", "null", "\"" + "C".repeat(40) + "\"")) {
            transport = readyAnswering(commit, true);
            assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).as(commit).isEqualTo(ServiceState.STALE);
        }
        transport = request -> Optional.of(service.answer(request));
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).as("칸 없음").isEqualTo(ServiceState.STALE);
    }


    @Test
    @DisplayName("기대 commit 이 비어 있으면 준비 응답의 commit 을 보지 않는다")
    void commitIgnoredWithoutExpectation() {
        transport = readyAnswering("\"" + "d".repeat(40) + "\"", true);

        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).isEqualTo(ServiceState.READY);
    }


    @Test
    @DisplayName("Chromium 이 답하지 않으면 commit 이 달라도 Chromium 이 죽은 것으로 먼저 본다")
    void chromiumDownBeforeStale() {
        expectedCommit = COMMIT;
        transport = readyAnswering("null", false);

        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).isEqualTo(ServiceState.CHROMIUM_DOWN);
    }


    @Test
    @DisplayName("버전 조회는 서명된 준비 응답의 commit 을 돌려주고, 모양이 틀리면 null, 닿지 못하면 닿지 못함이다")
    void versionReadsCommit() {
        transport = readyAnswering("\"" + COMMIT + "\"", true);
        assertThat(gate().version(CONTAINER, CDP)).isEqualTo(new ServiceVersion(true, COMMIT));

        transport = readyAnswering("\"abc\"", true);
        assertThat(gate().version(CONTAINER, CDP)).isEqualTo(new ServiceVersion(true, null));

        transport = request -> Optional.empty();
        assertThat(gate().version(CONTAINER, CDP)).isEqualTo(ServiceVersion.UNREACHABLE);
    }


    @Test
    @DisplayName("열쇠가 없는 서비스의 서명 없는 거절과 닿지 못함, 서명한 시각 거절은 모두 닿지 못함이고 맞지 않음이 아니다")
    void unreachableIsNotMismatch() {
        service.key(null);
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).as("no_key").isEqualTo(ServiceState.UNREACHABLE);

        transport = request -> Optional.empty();
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).as("연결 실패").isEqualTo(ServiceState.UNREACHABLE);

        FakeServiceEndpoint late = new FakeServiceEndpoint(Clock.offset(clock, Duration.ofSeconds(61)), containerKey);
        transport = request -> Optional.of(late.answer(request));
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).as("stale_request").isEqualTo(ServiceState.UNREACHABLE);
    }


    @Test
    @DisplayName("로그인 동작이 빠진 이미지는 자동 조작과 기동에 쓰지 않고 원격 화면만 연다")
    void requiresLoginBeforeAutomation() {
        transport = readyAnswering("null", true, OPERATIONS.replace("\"login.fill\"", "\"screen.stream\""));
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).isEqualTo(ServiceState.MISMATCH);
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.STARTUP, false)).isEqualTo(ServiceState.MISMATCH);
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.HUMAN_SCREEN, false)).isEqualTo(ServiceState.READY);
    }


    @Test
    @DisplayName("옛 이미지의 자동 조작은 허용하고 화면 열기와 새 기동에는 화면 연결을 요구한다")
    void matchesByUse() {
        assertThat(gate().uses(BrowserUse.HUMAN_SCREEN)).isTrue();
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.STARTUP, false)).isEqualTo(ServiceState.READY);
        transport = readyAnswering("null", true);
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.AUTOMATION, false)).isEqualTo(ServiceState.READY);
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.HUMAN_SCREEN, false)).isEqualTo(ServiceState.MISMATCH);
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.STARTUP, false)).isEqualTo(ServiceState.MISMATCH);
    }


    @Test
    @DisplayName("합성 평가 동작 없이 자동 조작과 화면 연결만 있는 이미지도 새로 켤 수 있다")
    void startsWithoutEvaluation() {
        transport = readyAnswering("null", true, OPERATIONS.replace("]", ",\"screen.stream\"]"));
        assertThat(gate().state(CONTAINER, CDP, BrowserUse.STARTUP, false)).isEqualTo(ServiceState.READY);
    }


    @Test
    @DisplayName("넘기는 열쇠 파일의 내용은 그 컨테이너 열쇠의 base64 한 줄이고, 그 열쇠로 서비스가 요청을 받아들인다")
    void handsTheContainerKeyLine() {
        gate().handKey(PROFILE, CONTAINER);

        assertThat(written).containsExactly(PROFILE + ":" + ServiceKeys.keyLine(containerKey));
    }


    @Test
    @DisplayName("탭 정리는 startup.trim 을 한 번 부르고, 실패하거나 닿지 못해도 던지지 않는다")
    void trimsAndSwallowsFailures() {
        gate().trim(1L, CONTAINER, CDP);
        assertThat(service.served()).containsExactly("/v1/startup.trim");

        service.chromium(false);
        assertThatCode(() -> gate().trim(1L, CONTAINER, CDP)).doesNotThrowAnyException();
        transport = request -> Optional.empty();
        assertThatCode(() -> gate().trim(1L, CONTAINER, CDP)).doesNotThrowAnyException();
        transport = request -> {
            throw new IllegalStateException("boom");
        };
        assertThatCode(() -> gate().trim(1L, CONTAINER, CDP)).doesNotThrowAnyException();
    }


    @Test
    @DisplayName("열쇠 파일 지우기는 실패해도 던지지 않는다")
    void dropKeyNeverThrows() {
        gate().dropKey(PROFILE);
        deleteFails = true;

        assertThatCode(() -> gate().dropKey(PROFILE)).doesNotThrowAnyException();
        assertThat(deleted).containsExactly(PROFILE);
    }


    @Test
    @DisplayName("이번 기동에서 서버 비밀값을 새로 만들었으면 앞 열쇠를 다시 만들지 못한다고 답하고, 저장된 값을 읽은 기동은 만들 수 있다고 답한다")
    void keysPersistOnlyWhenSecretWasStoredBefore() {
        InMemoryServerSecrets stored = new InMemoryServerSecrets();
        BrowserServiceGate firstBoot = new BrowserServiceGate(null, new BrowserServiceSecret(stored), new NoopBrowserProfileStore(), null);
        BrowserServiceGate nextBoot = new BrowserServiceGate(null, new BrowserServiceSecret(stored), new NoopBrowserProfileStore(), null);

        assertThat(firstBoot.keysPersist()).isFalse();
        assertThat(nextBoot.keysPersist()).isTrue();
    }


    @Test
    @DisplayName("기록 파일 정리는 그 프로필 키와 오늘 날짜로 프로필 저장소를 부른다")
    void pruneLogsAsksProfileStore() {
        gate().pruneLogs(PROFILE, LocalDate.parse("2026-12-17"));

        assertThat(pruned).containsExactly(PROFILE + "@2026-12-17");
    }


    private BrowserServiceGate gate() {
        BrowserServiceClient client = new BrowserServiceClient(
            secret, request -> transport.send(request),
            LiveProperties.fixed(BrowserProperties.class, new BrowserProperties(
                false, null, null, null, null, null, null, null, 1024, null, null, null, 2,
                Duration.ofMinutes(10), Duration.ofSeconds(30), Duration.ofMinutes(30), Duration.ofMinutes(30), null, Duration.ofSeconds(10), 4, null)),
            clock);
        BrowserProperties settings = new BrowserProperties(
            false, null, null, null, null, null, null, null, 1024, null, null, null, 2,
            Duration.ofMinutes(10), Duration.ofSeconds(30), Duration.ofMinutes(30), Duration.ofMinutes(30), null, Duration.ofSeconds(10), 4, null)
                .withImageCommit(expectedCommit);
        return new BrowserServiceGate(client, secret, new NoopBrowserProfileStore() {
            @Override
            public void writeServiceKey(String profileKey, String keyLine) {
                written.add(profileKey + ":" + keyLine);
            }


            @Override
            public int pruneServiceLogs(String profileKey, LocalDate todayUtc) {
                pruned.add(profileKey + "@" + todayUtc);
                return 0;
            }


            @Override
            public void deleteServiceKey(String profileKey) {
                if (deleteFails) {
                    throw new IllegalStateException("cannot delete");
                }
                deleted.add(profileKey);
            }
        }, LiveProperties.fixed(BrowserProperties.class, settings));
    }


    /** 자동 조작에 필요한 동작을 갖고 commit 칸을 그 JSON 글로 답하는 서명된 준비 응답이다. */
    private BrowserServiceTransport readyAnswering(String commitJson, boolean chromium) {
        return readyAnswering(commitJson, chromium, OPERATIONS);
    }


    private BrowserServiceTransport readyAnswering(String commitJson, boolean chromium, String operations) {
        return request -> {
            String nonce = request.headers().get(ServiceSignature.NONCE);
            byte[] body = ("{\"ok\":true,\"result\":{\"service\":\"fos-browser-service\",\"operations\":" + operations
                + ",\"chromium\":" + chromium + ",\"attached\":true,\"commit\":" + commitJson + "}}").getBytes(StandardCharsets.UTF_8);
            return Optional.of(new ServiceResponse(200, ServiceSignature.response(ServiceKeys.authKey(containerKey), nonce, 200, body), body));
        };
    }
}

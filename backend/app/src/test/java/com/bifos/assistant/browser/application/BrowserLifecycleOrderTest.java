package com.bifos.assistant.browser.application;

import static com.bifos.assistant.browser.application.BrowserHostServers.KEY_GONE;
import static com.bifos.assistant.browser.application.BrowserHostServers.KEY_MADE;
import static com.bifos.assistant.browser.application.BrowserHostServers.PROFILE_GONE;
import static com.bifos.assistant.browser.application.BrowserHostServers.PROFILE_MADE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.BrowserFailureCode;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 브라우저를 켜고 끄고 되살리고 점검할 때 Docker 프록시와 브라우저 서비스로 나가는 요청의 차례를 고정한다. 줄의 상태와 나눠 던지는 오류는
 * {@code UserBrowserServiceTest}, {@code UserBrowserRevivalTest}, {@code UserBrowserVersionMatchTest}, {@code UserBrowserSweeperTest} 가 본다.
 */
@BackendIntegrationTest
@Timeout(20)
class BrowserLifecycleOrderTest {

    private static final long USER = 101L;
    private static final String COMMIT = "a".repeat(40);

    @Autowired
    UserBrowserRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    @TempDir
    Path root;

    private BrowserHostServers servers;
    private BrowserHostAssembly host;


    @BeforeEach
    void setUp() {
        servers = new BrowserHostServers(root, UserBrowserService.profileKey(USER));
        host = new BrowserHostAssembly(servers, root, repository, null);
    }


    @AfterEach
    void tearDown() {
        servers.close();
    }


    @Test
    @DisplayName("켜기는 열쇠를 쓴 뒤 컨테이너를 켜고, 준비와 탭 정리와 붙기를 확인한 뒤 열쇠를 지운다")
    void startsInOrder() {
        host.browsers.create(USER);
        host.browsers.start(USER);

        assertThat(servers.events()).isEqualTo(flow(List.of(PROFILE_MADE), started("c1")));
        assertThat(row().status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("켜기는 같은 프로필의 남은 컨테이너를 먼저 지우고, 서비스가 붙을 때까지 다시 묻는다")
    void removesLeftoverAndAwaitsAttach() {
        host.browsers.create(USER);
        plant("old", UserBrowserService.profileKey(USER));
        plant("other", "f".repeat(64));
        servers.forget();
        servers.when("start c1", () -> servers.container("c1").detached = 3);

        host.browsers.start(USER);

        // 준비 확인 한 번도 붙지 않았다고 답하므로 붙기 확인은 셋이다
        assertThat(servers.events()).containsExactly(PROFILE_MADE, "list", "remove old", "create", KEY_MADE, "start c1", "inspect c1", "c1 ready", "c1 startup.trim",
            "c1 ready", "c1 ready", "c1 ready", KEY_GONE);
    }


    @Test
    @DisplayName("이미 켜진 브라우저를 쓸 때는 주소만 한 번 묻고, 쿠키 삭제가 밀렸으면 껐다 켜며 열쇠를 지운 뒤 쿠키를 지운다")
    void restartsForPendingCookies() {
        start();
        host.browsers.ensureRunning(BrowserKeys.browser(USER));
        assertThat(servers.events()).containsExactly("inspect c1");
        servers.forget();
        servers.answer("cookies.clear", ignored -> "{\"cleared\":true}");
        host.pendingCookies.set(true);

        host.browsers.ensureRunning(BrowserKeys.browser(USER));

        assertThat(servers.events()).isEqualTo(flow(stopped("c1"), started("c2"), List.of("c2 cookies.clear", "inspect c2")));
    }


    @Test
    @DisplayName("끄기는 멈춘 뒤 지우고, 남은 열쇠 파일은 컨테이너를 지운 뒤에 지운다")
    void stopsThenDeletesLeftKey() throws IOException {
        start();
        leaveKey();

        host.browsers.stop(USER);

        assertThat(servers.events()).isEqualTo(flow(stopped("c1"), List.of(KEY_GONE)));
        servers.forget();
        host.browsers.stop(USER);
        assertThat(servers.events()).as("이미 꺼진 브라우저").isEmpty();
    }


    @Test
    @DisplayName("지우기에 실패한 끄기는 열쇠 파일을 남기고, 다음 켜기가 그 컨테이너를 먼저 지운다")
    void keepsKeyWhenStopFails() throws IOException {
        start();
        leaveKey();
        servers.refuse("remove c1");

        assertThatThrownBy(() -> host.browsers.stop(USER)).isInstanceOf(ApiException.class);

        assertThat(servers.events()).isEqualTo(stopped("c1"));
        assertThat(row().lastError()).isEqualTo(BrowserFailureCode.STOP_FAILED);
        servers.forget();
        servers.accept("remove c1");
        host.browsers.start(USER);
        // 앞 열쇠 파일이 남아 있어 덮어쓴 것은 생김으로 보이지 않는다
        assertThat(servers.events()).containsExactly("remove c1", "list", "create", "start c2", "inspect c2", "c2 ready", "c2 startup.trim", "c2 ready",
            KEY_GONE);
    }


    @Test
    @DisplayName("브라우저 지우기는 끈 뒤에 프로필 폴더를 지운다")
    void deletesProfileLast() {
        start();

        host.browsers.delete(USER);

        assertThat(servers.events()).isEqualTo(flow(stopped("c1"), List.of(PROFILE_GONE)));
    }


    @Test
    @DisplayName("켜다 컨테이너가 끝나면 종료 코드를 한 번 더 묻고 바로 지운 뒤 열쇠를 지운다")
    void cleansUpExitedStart() {
        host.browsers.create(USER);
        servers.forget();
        servers.when("start c1", () -> servers.container("c1").exit = 1);

        assertThatThrownBy(() -> host.browsers.start(USER)).isInstanceOf(ApiException.class);

        assertThat(servers.events()).containsExactly(PROFILE_MADE, "list", "create", KEY_MADE, "start c1", "inspect c1", "inspect c1", "remove c1", KEY_GONE);
        assertThat(row().lastError()).isEqualTo(BrowserFailureCode.START_EXITED);
    }


    @Test
    @DisplayName("켜는 동안 서비스가 끝내 답하지 않으면 컨테이너를 지운 뒤 열쇠를 지운다")
    void cleansUpUnansweredStart() {
        host.browsers.create(USER);
        servers.forget();
        servers.when("c1 ready", () -> {
            servers.container("c1").mute = 1;
            host.clock.advance(BrowserHostAssembly.START_TIMEOUT);
        });

        assertThatThrownBy(() -> host.browsers.start(USER)).isInstanceOf(ApiException.class);

        assertThat(servers.events()).containsExactly(PROFILE_MADE, "list", "create", KEY_MADE, "start c1", "inspect c1", "c1 ready", "remove c1", KEY_GONE);
        assertThat(row().lastError()).isEqualTo(BrowserFailureCode.SERVICE_UNREADY);
    }


    @Test
    @DisplayName("만들기가 거절되면 아무것도 지우지 않고, 컨테이너 켜기가 거절되면 만든 컨테이너와 열쇠를 지운다")
    void cleansUpRefusedStart() {
        host.browsers.create(USER);
        servers.forget();
        servers.refuse("create");
        servers.refuse("start c1");

        assertThatThrownBy(() -> host.browsers.start(USER)).isInstanceOf(ApiException.class);
        assertThat(servers.events()).containsExactly(PROFILE_MADE, "list", "create");
        servers.forget();
        servers.accept("create");
        assertThatThrownBy(() -> host.browsers.start(USER)).isInstanceOf(ApiException.class);

        assertThat(servers.events()).containsExactly("list", "create", KEY_MADE, "start c1", "remove c1", KEY_GONE);
    }


    @Test
    @DisplayName("켜는 도중 프록시가 답하지 않으면 열쇠만 지우고, 남은 컨테이너는 프록시가 돌아온 뒤의 점검이 지운다")
    void leavesContainerWhenProxyStopsDuringStart() throws IOException {
        host.browsers.create(USER);
        servers.forget();
        servers.when("c1 ready", () -> {
            servers.container("c1").mute = 1;
            servers.proxyDown();
            host.clock.advance(BrowserHostAssembly.START_TIMEOUT);
        });

        assertThatThrownBy(() -> host.browsers.start(USER)).isInstanceOf(ApiException.class);

        assertThat(servers.events()).containsExactly(PROFILE_MADE, "list", "create", KEY_MADE, "start c1", "inspect c1", "c1 ready", KEY_GONE);
        assertThat(servers.containerIds()).containsExactly("c1");
        servers.forget();
        servers.proxyUp();
        host.sweeper.sweep();
        assertThat(servers.events()).containsExactly("list", "remove c1");
    }


    @Test
    @DisplayName("열쇠를 넘기지 않은 브라우저는 서비스에 묻지 않고, 동작이 모자란 브라우저는 준비 확인 뒤에 껐다 켠다")
    void restartsForMissingKeyOrOperations() {
        start();
        jdbc.update("UPDATE user_browser SET service_container_id = NULL WHERE user_id = ?", USER);

        assertThat(host.revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();
        assertThat(servers.events()).isEqualTo(flow(List.of("inspect c1"), restarted("c1", "c2")));
        servers.forget();
        servers.container("c2").lacking = true;
        assertThat(host.revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();

        assertThat(servers.events()).isEqualTo(flow(List.of("inspect c2", "c2 ready"), restarted("c2", "c3")));
    }


    @Test
    @DisplayName("이미지 태그가 다르면 태그만 묻고, commit 이 다르면 준비 확인 뒤에 껐다 켠다")
    void restartsForOtherImage() {
        host = new BrowserHostAssembly(servers, root, repository, COMMIT);
        List.of("c1", "c2", "c3").forEach(id -> servers.when("start " + id, () -> servers.container(id).commit = COMMIT));
        start();
        servers.container("c1").image = "example/browser:old";

        assertThat(host.revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();
        assertThat(servers.events()).isEqualTo(flow(List.of("inspect c1", "inspect c1"), restarted("c1", "c2")));
        servers.forget();
        servers.container("c2").commit = "b".repeat(40);
        assertThat(host.revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();

        assertThat(servers.events()).isEqualTo(flow(List.of("inspect c2", "inspect c2", "c2 ready"), restarted("c2", "c3")));
    }


    @Test
    @DisplayName("Chromium 이 답하지 않으면 종료 코드를 보고 한 번 더 확인한 뒤 껐다 켠다")
    void revivesSilentChromium() {
        start();
        servers.container("c1").chromium = false;

        assertThat(host.revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();

        assertThat(servers.events()).isEqualTo(flow(List.of("inspect c1", "c1 ready", "inspect c1", "inspect c1", "c1 ready"), restarted("c1", "c2")));
    }


    @Test
    @DisplayName("다시 확인할 때 Chromium 이 답하면 끄지 않는다")
    void keepsRecoveredChromium() {
        start();
        servers.container("c1").chromium = false;
        servers.when("inspect c1", () -> servers.container("c1").chromium = servers.events().size() == 4);

        assertThat(host.revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isFalse();

        assertThat(servers.events()).containsExactly("inspect c1", "c1 ready", "inspect c1", "inspect c1", "c1 ready");
    }


    @Test
    @DisplayName("컨테이너가 도는데 주소가 없으면 서비스에 묻지 않고 세 번 물은 뒤 껐다 켠다")
    void revivesContainerWithoutAddress() {
        start();
        servers.container("c1").address = false;

        assertThat(host.revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();

        assertThat(servers.events()).isEqualTo(flow(Collections.nCopies(3, "inspect c1"), restarted("c1", "c2")));
    }


    @Test
    @DisplayName("컨테이너가 없어도 같은 차례로 묻고 끄기와 지우기를 보낸 뒤 켠다")
    void revivesMissingContainer() {
        start();
        servers.lose("c1");

        assertThat(host.revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();

        assertThat(servers.events()).isEqualTo(flow(Collections.nCopies(3, "inspect c1"), restarted("c1", "c2")));
    }


    @Test
    @DisplayName("서비스가 거듭 죽어 끝난 컨테이너는 멈추지 않고 바로 지운 뒤 켠다")
    void restartsAfterServiceDied() {
        start();
        exit("c1", BrowserFailureCode.SERVICE_FAILED_EXIT);

        assertThat(host.revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();

        assertThat(servers.events()).isEqualTo(flow(List.of("inspect c1", "inspect c1", "remove c1"), started("c2"), List.of("inspect c2")));
    }


    @Test
    @DisplayName("서비스가 닿지 않으면 다시 뜰 때까지 준비만 되묻고, 끝내 뜨지 않으면 종료 코드만 보고 끄지 않는다")
    void awaitsServiceWithoutStopping() {
        start();
        servers.container("c1").mute = 2;

        assertThat(host.revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isFalse();
        assertThat(servers.events()).containsExactly("inspect c1", "c1 ready", "c1 ready", "c1 ready");
        servers.forget();
        servers.container("c1").mute = 1_000;
        assertThat(host.revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isFalse();

        // 처음 한 번 뒤에 10초 동안 0.5초마다 다시 묻는다
        assertThat(servers.events()).isEqualTo(flow(List.of("inspect c1"), Collections.nCopies(21, "c1 ready"), List.of("inspect c1")));
    }


    @ParameterizedTest(name = "주소만 사라짐={0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("준비를 묻는 사이 컨테이너가 끝나거나 주소가 사라지면 비서 도구는 되살리고, 나머지 진입점은 끄지 않고 켜기 실패로 끝난다")
    void answersWhenContainerIsLostWhileAsking(boolean onlyAddress) {
        start();
        servers.container("c1").mute = 1_000;
        for (BrowserUse use : List.of(BrowserUse.AUTOMATION, BrowserUse.HUMAN_SCREEN)) {
            loseWhileAsking(onlyAddress);

            assertCode(() -> host.revival.ensureUsable(BrowserKeys.browser(USER), use), ErrorCode.BROWSER_START_FAILED);

            assertThat(row().browserRef().value()).as("%s 는 브라우저를 그대로 둔다", use).isEqualTo("c1");
            assertThat(row().status()).isEqualTo(UserBrowserStatus.RUNNING);
            servers.container("c1").running = true;
            servers.container("c1").exit = null;
            servers.container("c1").address = true;
        }
        loseWhileAsking(onlyAddress);

        assertThat(host.revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();
        assertThat(row().browserRef().value()).isEqualTo("c2");
    }


    /** 길을 찾은 뒤 준비를 묻는 요청이 왔을 때 컨테이너를 끝내거나 주소를 없앤다. */
    private void loseWhileAsking(boolean onlyAddress) {
        servers.when("c1 ready", () -> {
            if (onlyAddress) {
                servers.container("c1").address = false;
            } else {
                exit("c1", 1);
            }
        });
    }


    @Test
    @DisplayName("준비를 묻는 사이 서비스와 프록시가 함께 답하지 않으면 모든 진입점이 쓸 수 없음으로 끝나고 브라우저를 끄지 않는다")
    void answersUnavailableWhenProxyIsLostWhileAsking() throws IOException {
        start();
        servers.container("c1").mute = 1_000;
        List<ThrowingCallable> entries = List.of(() -> host.revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION),
            () -> host.revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.HUMAN_SCREEN), () -> host.revival.ensureReachable(BrowserKeys.browser(USER)));
        for (ThrowingCallable entry : entries) {
            AtomicBoolean down = new AtomicBoolean();
            servers.when("c1 ready", () -> {
                if (down.compareAndSet(false, true)) {
                    servers.proxyDown();
                }
            });

            assertCode(entry, ErrorCode.BROWSER_UNAVAILABLE);

            assertThat(down).as("길을 찾은 뒤에 프록시가 끊겼다").isTrue();
            assertThat(row().browserRef().value()).isEqualTo("c1");
            assertThat(row().status()).isEqualTo(UserBrowserStatus.RUNNING);
            servers.proxyUp();
        }
        assertThat(servers.events()).doesNotContain("stop c1", "remove c1");
    }


    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("켤 때의 탭 정리 로그에 어느 브라우저 줄인지 남는다")
    void logsRowOfTrimmedBrowser(CapturedOutput output) {
        servers.answer("startup.trim", ignored -> "{\"closed\":2}");

        start();

        assertThat(output.getAll()).contains("restored tabs closed id=" + row().id() + " count=2");
    }


    @Test
    @DisplayName("점검은 켜진 브라우저가 멀쩡하면 목록만 읽고, 주인 없는 컨테이너는 지운다")
    void sweepsOrphans() {
        start();
        plant("stranger", "f".repeat(64));
        host.clock.advance(Duration.ofMinutes(1));

        host.sweeper.sweep();

        assertThat(servers.events()).containsExactly("list", "remove stranger");
    }


    @Test
    @DisplayName("점검은 오래 쓰지 않은 브라우저를 끈 뒤에 목록을 읽는다")
    void sweepsIdleBrowser() {
        start();
        host.clock.advance(BrowserHostAssembly.IDLE_TIMEOUT.plusSeconds(1));

        host.sweeper.sweep();

        assertThat(servers.events()).isEqualTo(flow(stopped("c1"), List.of("list")));
    }


    @Test
    @DisplayName("점검은 사라진 컨테이너의 종료 코드만 묻고 줄을 끈 것으로 돌린다")
    void sweepsLostContainer() {
        start();
        servers.lose("c1");
        host.clock.advance(Duration.ofMinutes(1));

        host.sweeper.sweep();

        assertThat(servers.events()).containsExactly("list", "inspect c1");
        assertThat(row().status()).isEqualTo(UserBrowserStatus.STOPPED);
    }


    @Test
    @DisplayName("점검은 끝난 컨테이너의 종료 코드를 본 뒤 지우고, 줄을 끈 것으로 돌린 뒤 한 번 더 지운다")
    void sweepsExitedContainer() {
        start();
        exit("c1", 1);
        host.clock.advance(Duration.ofMinutes(1));

        host.sweeper.sweep();

        assertThat(servers.events()).containsExactly("list", "inspect c1", "remove c1", "remove c1");
    }


    @Test
    @DisplayName("점검은 서비스가 거듭 죽어 끝난 컨테이너도 같은 차례로 두 번 지우고 줄을 실패로 둔다")
    void sweepsServiceFailure() {
        start();
        exit("c1", BrowserFailureCode.SERVICE_FAILED_EXIT);
        host.clock.advance(Duration.ofMinutes(1));

        host.sweeper.sweep();

        assertThat(servers.events()).containsExactly("list", "inspect c1", "remove c1", "remove c1");
        assertThat(row().lastError()).isEqualTo(BrowserFailureCode.SERVICE_FAILED);
    }


    @Test
    @DisplayName("점검은 끄다 실패한 브라우저를 목록보다 먼저 다시 끄고 남은 열쇠를 지운다")
    void sweepsFailedStop() throws IOException {
        start();
        leaveKey();
        servers.refuse("remove c1");
        assertThatThrownBy(() -> host.browsers.stop(USER)).isInstanceOf(ApiException.class);
        servers.accept("remove c1");
        servers.forget();

        host.sweeper.sweep();

        assertThat(servers.events()).isEqualTo(flow(stopped("c1"), List.of(KEY_GONE, "list")));
    }


    private void start() {
        host.browsers.create(USER);
        host.browsers.start(USER);
        servers.forget();
    }


    /** 열쇠 파일을 지우지 못하고 남긴 옛 이미지처럼 만든다. */
    private void leaveKey() throws IOException {
        Files.writeString(profile().resolve(".fos-service").resolve("key"), "example");
        servers.forget();
    }


    private void plant(String id, String profileKey) {
        BrowserHostServers.Container container = servers.container(id);
        container.profileKey = profileKey;
        container.running = true;
    }


    private void exit(String id, int code) {
        servers.container(id).running = false;
        servers.container(id).exit = code;
    }


    private static void assertCode(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }


    private Path profile() {
        return root.resolve(UserBrowserService.profileKey(USER));
    }


    private UserBrowser row() {
        return repository.findByUserIdAndSeatNo(USER, 1).orElseThrow();
    }


    private static List<String> started(String id) {
        return List.of("list", "create", KEY_MADE, "start " + id, "inspect " + id, id + " ready", id + " startup.trim", id + " ready", KEY_GONE);
    }


    private static List<String> stopped(String id) {
        return List.of("stop " + id, "remove " + id);
    }


    /** 끄고 다시 켠 뒤 쓸 주소를 한 번 더 묻는다. */
    private static List<String> restarted(String old, String next) {
        return flow(stopped(old), started(next), List.of("inspect " + next));
    }


    @SafeVarargs
    private static List<String> flow(List<String>... parts) {
        return Stream.of(parts).flatMap(List::stream).toList();
    }
}

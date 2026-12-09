package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.shared.auth.UserAccessPolicy;
import com.bifos.assistant.shared.auth.UserAccessRevoked;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeBrowserRuntime;
import com.bifos.assistant.testsupport.NoopBrowserProfileStore;
import com.bifos.assistant.testsupport.FakeBrowserService;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** 자동 중지와 상태 맞추기, 꺼진 사용자의 브라우저 멈춤을 실제 DB 와 대역 proxy 로 본다. */
@BackendIntegrationTest
class UserBrowserSweeperTest {

    @Autowired
    UserBrowserRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    private FakeBrowserRuntime runtime;
    private BrowserUsage usage;
    private UserBrowserService service;
    private UserBrowserSweeper sweeper;
    private final Set<Long> revoked = new HashSet<>();
    private final Set<Long> waiting = new HashSet<>();
    private boolean waitFails;


    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM user_browser");
        runtime = new FakeBrowserRuntime();
        usage = new BrowserUsage();
        service = service(true);
        revoked.clear();
        waiting.clear();
        waitFails = false;
        sweeper = new UserBrowserSweeper(
            service, screens(), repository, runtime, usage, userId -> !revoked.contains(userId), this::waiting, mock(BrowserHumanHold.class),
            LiveProperties.fixed(BrowserProperties.class, properties(true)), Clock.systemUTC(), FakeBrowserService.ready(), mock(PlatformTransactionManager.class));
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM user_browser");
    }


    @Test
    @DisplayName("유휴 시간이 지난 켜진 브라우저를 멈추고 최근에 쓴 브라우저는 그대로 둔다")
    void stopsIdleBrowser() {
        Long idle = running(201L);
        running(202L);
        ageActivity(idle, Duration.ofMinutes(11));

        sweeper.sweep();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(status(202L)).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("화면이나 중계가 열린 핸들을 쥐고 있으면 유휴 시간이 지나도 멈추지 않고 닫으면 멈춘다")
    void keepsBrowserWithOpenHandle() {
        Long id = running(201L);
        ageActivity(id, Duration.ofMinutes(11));
        BrowserUsageHandle handle = usage.open(id);

        sweeper.sweep();
        assertThat(status(201L)).isEqualTo(UserBrowserStatus.RUNNING);

        handle.close();
        handle.close();
        sweeper.sweep();
        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STOPPED);
    }


    @Test
    @DisplayName("RUNNING 인데 컨테이너가 사라졌으면 STOPPED 로 맞춘다")
    void resetsRunningWithoutContainer() {
        Long id = running(201L);
        runtime.containers().clear();
        ageUpdate(id, Duration.ofSeconds(5));

        sweeper.sweep();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(repository.findByUserId(201L).orElseThrow().containerId()).isNull();
    }


    @Test
    @DisplayName("2분 넘게 STARTING 으로 남은 줄은 컨테이너를 지우고 STOPPED 로 맞춘다")
    void resetsStuckStarting() {
        Long id = service.create(201L).id();
        UserBrowser browser = repository.findById(id).orElseThrow();
        browser.beginStart(Instant.now());
        repository.saveAndFlush(browser);
        runtime.plant("left", UserBrowserService.profileKey(201L), false);
        ageUpdate(id, Duration.ofMinutes(3));

        sweeper.sweep();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(runtime.removed()).contains("left");
    }


    @Test
    @DisplayName("막 STARTING 이 된 줄의 컨테이너는 지우지 않는다")
    void keepsFreshStartingContainer() {
        Long id = service.create(201L).id();
        UserBrowser browser = repository.findById(id).orElseThrow();
        browser.beginStart(Instant.now());
        repository.saveAndFlush(browser);
        runtime.plant("booting", UserBrowserService.profileKey(201L), false);

        sweeper.sweep();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STARTING);
        assertThat(runtime.removed()).doesNotContain("booting");
    }


    @Test
    @DisplayName("표에 없는 키와 멈춘 줄의 키, 키가 없는 컨테이너를 지운다")
    void removesOrphanContainers() {
        service.create(201L);
        runtime.plant("stranger", "f".repeat(64), true);
        runtime.plant("stale", UserBrowserService.profileKey(201L), false);
        runtime.plant("unlabeled", null, true);

        sweeper.sweep();

        assertThat(runtime.removed()).containsExactlyInAnyOrder("stranger", "stale", "unlabeled");
    }


    @Test
    @DisplayName("끄다 실패해 컨테이너가 남은 FAILED 는 다음 점검이 다시 끈다")
    void retriesStopOfFailedBrowserWithContainer() {
        Long id = running(201L);
        String container = repository.findById(id).orElseThrow().containerId();
        runtime.failingStops().add(container);
        ageActivity(id, Duration.ofMinutes(11));
        sweeper.sweep();
        assertThat(status(201L)).isEqualTo(UserBrowserStatus.FAILED);

        runtime.failingStops().clear();
        sweeper.sweep();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(runtime.containers()).doesNotContainKey(container);
    }


    @Test
    @DisplayName("한 줄을 멈추다 실패해도 다음 줄은 멈춘다")
    void continuesAfterOneFailure() {
        Long first = running(201L);
        Long second = running(202L);
        ageActivity(first, Duration.ofMinutes(11));
        ageActivity(second, Duration.ofMinutes(11));
        runtime.failingStops().add(repository.findById(first).orElseThrow().containerId());

        sweeper.sweep();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.FAILED);
        assertThat(status(202L)).isEqualTo(UserBrowserStatus.STOPPED);
    }


    @Test
    @DisplayName("사람을 기다리면 10분이 지나도 끄지 않고 30분이 지나면 끈다")
    void holdsBrowserWhileWaitingForPerson() {
        Long held = running(201L);
        Long expired = running(202L);
        waiting.add(201L);
        waiting.add(202L);
        ageActivity(held, Duration.ofMinutes(15));
        ageActivity(expired, Duration.ofMinutes(31));

        sweeper.sweep();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(status(202L)).isEqualTo(UserBrowserStatus.STOPPED);
    }


    @Test
    @DisplayName("기다림을 묻다 실패하면 그 브라우저를 끄지 않는다")
    void keepsBrowserWhenWaitLookupFails() {
        Long id = running(201L);
        ageActivity(id, Duration.ofMinutes(11));
        waitFails = true;

        sweeper.sweep();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("사용자를 끄면 그 사용자의 브라우저를 멈추고 프로필과 줄은 남긴다")
    void stopsBrowserOfRevokedUser() {
        running(201L);

        sweeper.onAccessRevoked(new UserAccessRevoked(201L));

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(runtime.containers()).isEmpty();
    }


    @Test
    @DisplayName("후보를 읽은 뒤 활동이 기록됐으면 자동 중지가 멈추지 않는다")
    void skipsIdleStopWhenTouchedAfterListing() {
        Long id = running(201L);
        Instant cutoff = Instant.now().minus(Duration.ofMinutes(10));
        ageActivity(id, Duration.ofMinutes(11));
        assertThat(repository.findByStatusAndLastActiveAtBefore(UserBrowserStatus.RUNNING, cutoff))
            .hasSize(1);
        ageActivity(id, Duration.ofSeconds(1));

        assertThat(service.stopIfIdle(id, cutoff)).isFalse();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(runtime.containers()).hasSize(1);
    }


    @Test
    @DisplayName("사용자 끄기 때 켜는 중이라 멈추지 못한 브라우저를 다음 점검이 멈추고 허용된 사용자는 그대로 둔다")
    void stopsRevokedUserBrowserOnNextSweep() {
        Long id = service.create(201L).id();
        UserBrowser browser = repository.findById(id).orElseThrow();
        browser.beginStart(Instant.now());
        repository.saveAndFlush(browser);
        running(202L);
        revoked.add(201L);

        sweeper.onAccessRevoked(new UserAccessRevoked(201L));
        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STARTING);

        UserBrowser starting = repository.findById(id).orElseThrow();
        starting.markRunning("c-late", Instant.now());
        repository.saveAndFlush(starting);
        runtime.plant("c-late", UserBrowserService.profileKey(201L), true);
        sweeper.sweep();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(status(202L)).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(runtime.removed()).contains("c-late");
    }


    @Test
    @DisplayName("로그인은 막혀도 자격을 잃지 않은 평가 전용 사용자의 브라우저는 점검이 멈추지 않는다(1분마다 켜고 끄기 되풀이 방지)")
    void keepsEvaluationUserBrowser() {
        running(203L);
        UserAccessPolicy evaluation = new UserAccessPolicy() {
            @Override
            public boolean allowed(Long userId) {
                return false;
            }


            @Override
            public boolean revoked(Long userId) {
                return false;
            }
        };
        UserBrowserSweeper evaluating = new UserBrowserSweeper(
            service, screens(), repository, runtime, usage, evaluation, this::waiting, mock(BrowserHumanHold.class),
            LiveProperties.fixed(BrowserProperties.class, properties(true)), Clock.systemUTC(), FakeBrowserService.ready(), mock(PlatformTransactionManager.class));

        evaluating.sweep();

        assertThat(status(203L)).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("점검 중 DB 예외가 나도 밖으로 던지지 않는다")
    void swallowsDatabaseErrorDuringSweep() {
        UserBrowserRepository broken = mock(UserBrowserRepository.class);
        when(broken.findByStatusAndLastActiveAtBefore(any(), any()))
            .thenThrow(new DataAccessResourceFailureException("db down"));
        UserBrowserSweeper failing = new UserBrowserSweeper(service, screens(), broken, runtime, usage, userId -> true, this::waiting, mock(BrowserHumanHold.class),
            LiveProperties.fixed(BrowserProperties.class, properties(true)), Clock.systemUTC(), FakeBrowserService.ready(), mock(PlatformTransactionManager.class));

        failing.onReady();
        failing.sweep();

        assertThat(runtime.removed()).isEmpty();
    }


    @Test
    @DisplayName("서버 비밀값을 저장하지 못하는 설치는 뜰 때 모든 줄에서 열쇠를 넘긴 표시를 비우고, 기능이 꺼져 있어도 비운다")
    void forgetsHandedKeysOnStartWithoutStoredSecret() {
        service.create(201L);
        service.start(201L);
        assertThat(repository.findByUserId(201L).orElseThrow().keyHanded()).isTrue();
        UserBrowserSweeper withoutKek = new UserBrowserSweeper(
            service(false), screens(), repository, runtime, usage, userId -> true, this::waiting, mock(BrowserHumanHold.class),
            LiveProperties.fixed(BrowserProperties.class, properties(false)), Clock.systemUTC(), FakeBrowserService.ready().persistent(false),
            transactions);

        withoutKek.onReady();

        UserBrowser row = repository.findByUserId(201L).orElseThrow();
        assertThat(row.status()).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(row.containerId()).isEqualTo("c1");
        assertThat(row.serviceContainerId()).isNull();
    }


    @Test
    @DisplayName("서버 비밀값을 저장하는 설치는 뜰 때 열쇠를 넘긴 표시를 그대로 둔다")
    void keepsHandedKeysOnStartWithStoredSecret() {
        service.create(201L);
        service.start(201L);
        UserBrowserSweeper withKek = new UserBrowserSweeper(
            service, screens(), repository, runtime, usage, userId -> true, this::waiting, mock(BrowserHumanHold.class),
            LiveProperties.fixed(BrowserProperties.class, properties(true)), Clock.systemUTC(), FakeBrowserService.ready(), transactions);

        withKek.onReady();

        assertThat(repository.findByUserId(201L).orElseThrow().keyHanded()).isTrue();
    }


    @Test
    @DisplayName("기능이 꺼져 있으면 아무것도 하지 않는다")
    void doesNothingWhenDisabled() {
        runtime.plant("stranger", "f".repeat(64), true);
        UserBrowserSweeper disabled = new UserBrowserSweeper(
            service(false), screens(), repository, runtime, usage, userId -> false, this::waiting, mock(BrowserHumanHold.class),
            LiveProperties.fixed(BrowserProperties.class, properties(false)), Clock.systemUTC(), FakeBrowserService.ready(), mock(PlatformTransactionManager.class));

        disabled.sweep();
        disabled.onAccessRevoked(new UserAccessRevoked(201L));

        assertThat(runtime.removed()).isEmpty();
    }


    private boolean waiting(long userId, Instant since) {
        if (waitFails) {
            throw new IllegalStateException("wait lookup failed");
        }
        return waiting.contains(userId);
    }


    private Long running(Long userId) {
        Long id = service.create(userId).id();
        service.start(userId);
        return id;
    }


    private UserBrowserStatus status(Long userId) {
        return repository.findByUserId(userId).orElseThrow().status();
    }


    private void ageActivity(Long id, Duration age) {
        jdbc.update(
            "UPDATE user_browser SET last_active_at = ? WHERE id = ?",
            Timestamp.from(Instant.now().minus(age)),
            id);
    }


    private void ageUpdate(Long id, Duration age) {
        jdbc.update(
            "UPDATE user_browser SET updated_at = ? WHERE id = ?",
            Timestamp.from(Instant.now().minus(age)),
            id);
    }


    private BrowserScreens screens() {
        return new BrowserScreens(
            new FakeCdp(), new FakeCdp(), usage, new BrowserAgentTabs(new FakeCdp(), Clock.systemUTC()), mock(BrowserHumanHold.class), () -> Duration.ofMinutes(30), Duration.ofSeconds(2));
    }


    private UserBrowserService service(boolean enabled) {
        return UserBrowserServiceTestFactory.create(
            repository,
            runtime,
            profiles(),
            address -> true,
            LiveProperties.fixed(BrowserProperties.class, properties(enabled)),
            Clock.systemUTC(),
            new BrowserScreens(
                new FakeCdp(), new FakeCdp(), usage, new BrowserAgentTabs(new FakeCdp(), Clock.systemUTC()), mock(BrowserHumanHold.class), () -> Duration.ofMinutes(30), Duration.ofSeconds(2)));
    }


    private static BrowserProperties properties(boolean enabled) {
        return new BrowserProperties(
            enabled,
            "https://browser-proxy.example.test",
            "example/browser:test",
            "example-browser",
            9999,
            "build/unused",
            "/example/browser-profiles",
            "/example/profile",
            512,
            1.0,
            256,
            128,
            5,
            Duration.ofMinutes(10),
            Duration.ofMillis(100),
            Duration.ofMinutes(30),
            Duration.ofMinutes(30),
            null,
            null, null);
    }


    private static BrowserProfileStore profiles() {
        return new NoopBrowserProfileStore() {
            @Override
            public void ensure(String profileKey) {
                // 검사는 디렉터리를 만들지 않는다
            }


            @Override
            public void delete(String profileKey) {
                // 검사는 디렉터리를 만들지 않는다
            }
        };
    }
}

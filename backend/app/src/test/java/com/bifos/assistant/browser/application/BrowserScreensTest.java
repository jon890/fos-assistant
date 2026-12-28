package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput.Kind;
import com.bifos.assistant.browser.docker.infra.FileBrowserProfileStore;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeBrowserRuntime;
import com.bifos.assistant.testsupport.NoopBrowserProfileStore;
import com.bifos.assistant.testsupport.FakeBrowserService;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.AdditionalAnswers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** 브라우저마다 화면 하나, 끄기와 화면 닫기, 자동 중지와 화면의 관계를 실제 DB 와 대역 proxy, 대역 화면 서비스 로 본다. */
@BackendIntegrationTest
class BrowserScreensTest {

    private static final UUID CARD = UUID.fromString("0190f5b4-0000-7000-8000-0000000000ab");

    @Autowired
    UserBrowserRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    private final FakeRemoteScreen remote = new FakeRemoteScreen();
    private BrowserUsage usage;
    private BrowserScreens screens;
    private UserBrowserService service;
    private UserBrowserSweeper sweeper;
    private FakeBrowserRuntime runtime;


    @BeforeEach
    void setUp() {
        usage = new BrowserUsage();
        screens = new BrowserScreens(remote, new VirtualThreadBackgroundTasks(), usage, new BrowserAgentTabs(), TestBrowserOwners.human(), () -> Duration.ofMinutes(30), Duration.ofHours(1));
        runtime = new FakeBrowserRuntime();
        service = service(repository);
        sweeper = new UserBrowserSweeper(service, screens, repository, UserBrowserServiceTestFactory.host(runtime, FakeBrowserService.ready()), usage, userId -> true, (userId, since) -> false, event -> {
        },
            LiveProperties.fixed(BrowserProperties.class, properties()), Clock.systemUTC(), mock(PlatformTransactionManager.class), revivalOf(service));
    }


    @AfterEach
    void tearDown() {
        screens.close();
    }


    @Test
    @DisplayName("같은 브라우저에 두 번째 화면을 열면 첫 화면에 replaced 를 보내고 닫는다")
    void replacesPreviousScreen() {
        RecordingScreenSink first = new RecordingScreenSink();
        RecordingScreenSink second = new RecordingScreenSink();

        screens.open(1L, new BrowserSeat(201L, 1), CARD, new Target(new BrowserRef("container")), first);
        screens.open(1L, new BrowserSeat(201L, 1), CARD, new Target(new BrowserRef("container")), second);

        assertThat(first.completed).isTrue();
        assertThat(first.data("closed")).containsExactly(Map.of("reason", "replaced"));
        assertThat(second.completed).isFalse();
        assertThat(screens.isOpen(1L)).isTrue();
        assertThat(usage.inUse(1L)).isTrue();
    }


    @Test
    @DisplayName("열린 화면의 사용자나 자리가 다르면 입력은 BROWSER_SCREEN_CLOSED 다")
    void rejectsInputWithoutOwnScreen() {
        screens.open(1L, new BrowserSeat(201L, 1), CARD, new Target(new BrowserRef("container")), new RecordingScreenSink());
        BrowserScreenInput reload = new BrowserScreenInput(Kind.RELOAD, null, 0, 0, 0, null, null, null, 0, 0);

        assertThatThrownBy(() -> screens.input(1L, 202L, CARD, reload))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_SCREEN_CLOSED));
        assertThatThrownBy(() -> screens.input(2L, 201L, CARD, reload))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_SCREEN_CLOSED));
        assertThat(remote.inputs("reload")).isEmpty();

        screens.input(1L, 201L, CARD, reload);
        assertThat(remote.inputs("reload")).hasSize(1);
    }


    @Test
    @DisplayName("탭에 붙지 못하면 BROWSER_START_FAILED 이고 사용 핸들을 남기지 않는다")
    void failsWhenAttachFails() {
        remote.failConnect = true;

        assertThatThrownBy(() -> screens.open(1L, new BrowserSeat(201L, 1), CARD, new Target(new BrowserRef("container")), new RecordingScreenSink()))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_START_FAILED));
        assertThat(screens.isOpen(1L)).isFalse();
        assertThat(usage.inUse(1L)).isFalse();
    }


    @Test
    @DisplayName("화면을 열면 브라우저를 켜고, 끄면 화면에 stopped 를 보내고 닫는다")
    void stopClosesScreen() {
        Long id = service.create(201L).id();
        RecordingScreenSink sink = new RecordingScreenSink();

        service.openScreen(BrowserKeys.browser(201L), CARD, service.ensureRunning(BrowserKeys.browser(201L)), sink);
        assertThat(status(201L)).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(screens.isOpen(id)).isTrue();

        service.stop(201L);

        assertThat(sink.completed).isTrue();
        assertThat(sink.data("closed")).containsExactly(Map.of("reason", "stopped"));
        assertThat(screens.isOpen(id)).isFalse();
        assertThat(usage.inUse(id)).isFalse();
    }


    @Test
    @DisplayName("화면이 열려 있으면 유휴 시간이 지나도 자동 중지하지 않고 화면이 닫히면 멈춘다")
    void keepsBrowserWhileScreenIsOpen() {
        Long id = service.create(201L).id();
        RecordingScreenSink sink = new RecordingScreenSink();
        service.openScreen(BrowserKeys.browser(201L), CARD, service.ensureRunning(BrowserKeys.browser(201L)), sink);
        ageActivity(id, Duration.ofMinutes(11));

        sweeper.sweep();
        assertThat(status(201L)).isEqualTo(UserBrowserStatus.RUNNING);

        sink.disconnect();
        sweeper.sweep();
        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STOPPED);
    }


    @Test
    @DisplayName("화면을 열 때 활동 기록이 실패하면 화면을 열지 않고 사용 핸들도 남기지 않는다")
    void opensNoScreenWhenTouchFails() {
        Long id = service.create(201L).id();
        service.start(201L);
        ageActivity(id, Duration.ofMinutes(2));
        UserBrowserRepository failing = mock(UserBrowserRepository.class, AdditionalAnswers.delegatesTo(repository));
        doThrow(new DataAccessResourceFailureException("database is down"))
            .when(failing)
            .save(any());

        BrowserEndpoint endpoint = service.ensureRunning(BrowserKeys.browser(201L));

        assertThatThrownBy(() -> service(failing).openScreen(BrowserKeys.browser(201L), CARD, endpoint, new RecordingScreenSink()))
            .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(screens.isOpen(id)).isFalse();
        assertThat(usage.inUse(id)).isFalse();
        assertThat(remote.sent).isEmpty();
    }


    @Test
    @DisplayName("상태 맞추기가 컨테이너가 사라진 RUNNING 을 STOPPED 로 되돌리면 그 화면에 stopped 를 보내고 닫는다")
    void reconcileClosesScreenOfVanishedContainer() {
        Long id = service.create(201L).id();
        RecordingScreenSink sink = new RecordingScreenSink();
        service.openScreen(BrowserKeys.browser(201L), CARD, service.ensureRunning(BrowserKeys.browser(201L)), sink);
        jdbc.update(
            "UPDATE user_browser SET updated_at = ? WHERE id = ?",
            Timestamp.from(Instant.now().minus(Duration.ofMinutes(1))),
            id);
        runtime.containers().clear();

        sweeper.reconcile();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(sink.data("closed")).containsExactly(Map.of("reason", "stopped"));
        assertThat(screens.isOpen(id)).isFalse();
        assertThat(usage.inUse(id)).isFalse();
    }


    @Test
    @DisplayName("다른 요청자와 같은 주소를 재사용한 옛 컨테이너에는 화면을 열지 않는다")
    void validatesOwnerAndContainer() {
        BrowserEndpoint endpoint = service.ensureRunning(BrowserKeys.browser(201L));
        BrowserEndpoint stale = new BrowserEndpoint(endpoint.browserId(), new BrowserRef("previous"));
        assertThatThrownBy(() -> service.openScreen(BrowserKeys.browser(202L), CARD, endpoint, new RecordingScreenSink()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_START_FAILED));
        assertThatThrownBy(() -> service.openScreen(BrowserKeys.browser(201L), CARD, stale, new RecordingScreenSink()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_START_FAILED));
        assertThat(remote.connected).isNull();
        assertThat(usage.inUse(endpoint.browserId())).isFalse();
    }


    private UserBrowserService service(UserBrowserRepository browsers) {
        return UserBrowserServiceTestFactory.create(
            browsers,
            runtime,
            profiles(),
            address -> true,
            LiveProperties.fixed(BrowserProperties.class, properties()),
            Clock.systemUTC(),
            screens);
    }


    private UserBrowserStatus status(Long userId) {
        return repository.findByUserIdAndSeatNo(userId, 1).orElseThrow().status();
    }


    private void ageActivity(Long id, Duration age) {
        jdbc.update(
            "UPDATE user_browser SET last_active_at = ? WHERE id = ?",
            Timestamp.from(Instant.now().minus(age)),
            id);
    }


    private static BrowserProperties properties() {
        return new BrowserProperties(
            true,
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
            null, Duration.ofSeconds(10), 4, null);
    }


    private static FileBrowserProfileStore profiles() {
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


    /** 상태 맞추기가 서비스가 거듭 죽어 끝난 컨테이너를 넘길 진입점이다. */
    private UserBrowserRevival revivalOf(UserBrowserService browsers) {
        return UserBrowserServiceTestFactory.revival(browsers, repository, runtime);
    }
}

package com.bifos.assistant.browser.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import java.util.UUID;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput.Kind;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeBrowserRuntime;
import com.bifos.assistant.testsupport.NoopBrowserProfileStore;
import com.bifos.assistant.testsupport.FakeBrowserService;
import java.net.URI;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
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

    private static final UUID CARD = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");
    private static final URI CDP = URI.create("http://192.0.2.10:9999");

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
        jdbc.update("DELETE FROM user_browser");
        usage = new BrowserUsage();
        screens = new BrowserScreens(remote, new VirtualThreadBackgroundTasks(), usage, new BrowserAgentTabs(), TestBrowserOwners.human(), () -> Duration.ofMinutes(30), Duration.ofHours(1));
        runtime = new FakeBrowserRuntime();
        service = service(repository);
        sweeper = new UserBrowserSweeper(service, screens, repository, runtime, usage, userId -> true, (browserKey, since) -> false,
            LiveProperties.fixed(BrowserProperties.class, properties()), Clock.systemUTC(), FakeBrowserService.ready(), mock(BrowserProfileStore.class), mock(PlatformTransactionManager.class), revivalOf(service));
    }


    @AfterEach
    void tearDown() {
        screens.close();
        jdbc.update("DELETE FROM user_browser");
    }


    @Test
    @DisplayName("같은 브라우저에 두 번째 화면을 열면 첫 화면에 replaced 를 보내고 닫는다")
    void replacesPreviousScreen() {
        RecordingScreenSink first = new RecordingScreenSink();
        RecordingScreenSink second = new RecordingScreenSink();

        screens.open(1L, browser(201L), CARD, new Target("container", CDP), first);
        screens.open(1L, browser(201L), CARD, new Target("container", CDP), second);

        assertThat(first.completed).isTrue();
        assertThat(first.data("closed")).containsExactly(Map.of("reason", "replaced"));
        assertThat(second.completed).isFalse();
        assertThat(screens.isOpen(1L)).isTrue();
        assertThat(usage.inUse(1L)).isTrue();
    }


    @Test
    @DisplayName("남의 화면이거나 다른 카드로 연 화면이면 입력은 BROWSER_SCREEN_CLOSED 다")
    void rejectsInputWithoutOwnScreen() {
        screens.open(1L, browser(201L), CARD, new Target("container", CDP), new RecordingScreenSink());
        BrowserScreenInput reload = new BrowserScreenInput(Kind.RELOAD, null, 0, 0, 0, null, null, null, 0, 0);

        assertThatThrownBy(() -> screens.input(202L, CARD, reload))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_SCREEN_CLOSED));
        assertThat(remote.inputs("reload")).isEmpty();

        assertThatThrownBy(() -> screens.input(201L, UUID.randomUUID(), reload)).as("같은 사람의 다른 카드")
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_SCREEN_CLOSED));
        assertThat(remote.inputs("reload")).isEmpty();

        screens.input(201L, CARD, reload);
        assertThat(remote.inputs("reload")).hasSize(1);
    }


    @Test
    @DisplayName("탭에 붙지 못하면 BROWSER_START_FAILED 이고 사용 핸들을 남기지 않는다")
    void failsWhenAttachFails() {
        remote.failConnect = true;

        assertThatThrownBy(() -> screens.open(1L, browser(201L), CARD, new Target("container", CDP), new RecordingScreenSink()))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_START_FAILED));
        assertThat(screens.isOpen(1L)).isFalse();
        assertThat(usage.inUse(1L)).isFalse();
    }


    @Test
    @DisplayName("켜진 브라우저의 화면을 열었다가 브라우저를 끄면 화면에 stopped 를 보내고 닫는다")
    void stopClosesScreen() {
        Long id = seat(201L);
        RecordingScreenSink sink = new RecordingScreenSink();

        service.openScreen(browser(201L), CARD, service.ensureRunning(browser(201L)), sink);
        assertThat(status(201L)).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(screens.isOpen(id)).isTrue();

        service.stopById(id);

        assertThat(sink.completed).isTrue();
        assertThat(sink.data("closed")).containsExactly(Map.of("reason", "stopped"));
        assertThat(screens.isOpen(id)).isFalse();
        assertThat(usage.inUse(id)).isFalse();
    }


    @Test
    @DisplayName("화면이 열려 있으면 유휴 시간이 지나도 자동 중지하지 않고 화면이 닫히면 멈춘다")
    void keepsBrowserWhileScreenIsOpen() {
        Long id = seat(201L);
        RecordingScreenSink sink = new RecordingScreenSink();
        service.openScreen(browser(201L), CARD, service.ensureRunning(browser(201L)), sink);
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
        Long id = seat(201L);
        service.start(browser(201L));
        ageActivity(id, Duration.ofMinutes(2));
        UserBrowserRepository failing = mock(UserBrowserRepository.class, AdditionalAnswers.delegatesTo(repository));
        doThrow(new DataAccessResourceFailureException("database is down"))
            .when(failing)
            .save(any());

        BrowserEndpoint endpoint = service.ensureRunning(browser(201L));

        assertThatThrownBy(() -> service(failing).openScreen(browser(201L), CARD, endpoint, new RecordingScreenSink()))
            .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(screens.isOpen(id)).isFalse();
        assertThat(usage.inUse(id)).isFalse();
        assertThat(remote.sent).isEmpty();
    }


    @Test
    @DisplayName("상태 맞추기가 컨테이너가 사라진 RUNNING 을 STOPPED 로 되돌리면 그 화면에 stopped 를 보내고 닫는다")
    void reconcileClosesScreenOfVanishedContainer() {
        Long id = seat(201L);
        RecordingScreenSink sink = new RecordingScreenSink();
        service.openScreen(browser(201L), CARD, service.ensureRunning(browser(201L)), sink);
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
        seat(201L);
        BrowserEndpoint endpoint = service.ensureRunning(browser(201L));
        BrowserEndpoint stale = new BrowserEndpoint(endpoint.browserId(), endpoint.cdp(), "previous");
        assertThatThrownBy(() -> service.openScreen(browser(202L), CARD, endpoint, new RecordingScreenSink()))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_START_FAILED));
        assertThatThrownBy(() -> service.openScreen(browser(201L), CARD, stale, new RecordingScreenSink()))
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
        return repository.find(browser(userId)).orElseThrow().status();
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


    /** 상태 맞추기가 서비스가 거듭 죽어 끝난 컨테이너를 넘길 진입점이다. */
    private UserBrowserRevival revivalOf(UserBrowserService browsers) {
        return UserBrowserServiceTestFactory.revival(browsers, repository, runtime);
    }


    /** 그 사용자의 일에 자리를 배정하고 그 번호를 돌려준다. */
    private Long seat(Long userId) {
        return UserBrowserServiceTestFactory.seat(repository, userId);
    }
}

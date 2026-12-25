package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import java.time.ZoneOffset;
import com.bifos.assistant.browser.domain.BrowserFailureCode;
import com.bifos.assistant.browser.domain.BrowserStrainedException;
import com.bifos.assistant.browser.application.dto.ReachableBrowser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.application.port.BrowserWaitDemand;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.connector.offer.domain.ProductOffer;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.DelegatedSubtaskRepository;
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
import java.util.List;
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

    /** 사람을 기다리는 상한은 실제 설정의 기본값으로 본다. */
    @Autowired
    LiveProperties<BrowserProperties> configured;

    @Autowired
    BrowserWaitDemand waits;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ProductOfferRepository offers;

    @Autowired
    DelegatedSubtaskRepository subtasks;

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
            service, screens(), repository, runtime, usage, userId -> !revoked.contains(userId), this::waiting, event -> {
            },
            LiveProperties.fixed(BrowserProperties.class, properties(true)), Clock.systemUTC(), FakeBrowserService.ready(), mock(BrowserProfileStore.class), mock(PlatformTransactionManager.class), revivalOf(service));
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
        assertThat(repository.find(browser(201L)).orElseThrow().containerId()).isNull();
    }


    @Test
    @DisplayName("2분 넘게 STARTING 으로 남은 줄은 컨테이너를 지우고 STOPPED 로 맞춘다")
    void resetsStuckStarting() {
        Long id = seat(201L);
        UserBrowser browser = repository.findById(id).orElseThrow();
        browser.beginStart(Instant.now());
        repository.saveAndFlush(browser);
        runtime.plant("left", profileKey(201L), false);
        ageUpdate(id, Duration.ofMinutes(3));

        sweeper.sweep();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(runtime.removed()).contains("left");
    }


    @Test
    @DisplayName("막 STARTING 이 된 줄의 컨테이너는 지우지 않는다")
    void keepsFreshStartingContainer() {
        Long id = seat(201L);
        UserBrowser browser = repository.findById(id).orElseThrow();
        browser.beginStart(Instant.now());
        repository.saveAndFlush(browser);
        runtime.plant("booting", profileKey(201L), false);

        sweeper.sweep();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STARTING);
        assertThat(runtime.removed()).doesNotContain("booting");
    }


    @Test
    @DisplayName("표에 없는 키와 멈춘 줄의 키, 키가 없는 컨테이너를 지운다")
    void removesOrphanContainers() {
        seat(201L);
        runtime.plant("stranger", "f".repeat(64), true);
        runtime.plant("stale", profileKey(201L), false);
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
    @DisplayName("사람을 기다리면 50분을 쓰지 않아도 그대로 두고, 1시간이 지나면 끄고 프로필을 지운 뒤 자리를 비운다(2026-12-24 결제 창이 사라진 일)")
    void holdsBrowserWhileWaitingForPerson() {
        Long held = running(201L);
        Long expired = running(202L);
        waiting.add(201L);
        waiting.add(202L);
        ageActivity(held, Duration.ofMinutes(50));
        ageActivity(expired, Duration.ofMinutes(61));

        sweeper.sweep();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(repository.find(browser(202L))).as("다른 일이 쓸 빈 자리").isEmpty();
        assertThat(repository.findById(expired).orElseThrow().status()).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(runtime.containers()).hasSize(1);
    }


    @Test
    @DisplayName("답하지 않은 질문 카드나 구매 선택 카드가 있으면 10분 넘게 쓰지 않아도 끄지 않고, 기다릴 것이 없으면 끈다(2026-12-24 실측 재현)")
    void holdsBrowserForQuestionAndPurchaseCards() {
        Long asked = running(201L);
        Long choosing = running(202L);
        Long nothing = running(203L);
        List.of(asked, choosing, nothing).forEach(id -> ageActivity(id, Duration.ofMinutes(15)));
        jdbc.update("UPDATE user_browser SET started_at = ?", Timestamp.from(Instant.now().minus(Duration.ofHours(1))));
        var chooser = McpCallSigner.save(executions, 202L, null, "sweeper-wait", "sweeper-choice-root", ExecutionStatus.SUCCEEDED);
        jdbc.update("UPDATE user_browser SET work_key = ? WHERE id = ?", BrowserTurnKeys.of(chooser), choosing);
        Long run = McpCallSigner.save(executions, 201L, null, "sweeper-wait", "sweeper-wait-root", ExecutionStatus.SUCCEEDED).id();
        Instant askedAt = Instant.now().minus(Duration.ofMinutes(15));
        var line = subtasks.save(DelegatedSubtask.waiting(null, 0, "sweeper-wait", 201L, 1L, null, null, 1L, "예매", "예매해 줘", List.of(),
            "sweeper-wait-root", null, askedAt));
        jdbc.update("UPDATE delegated_subtask SET work_id = id, status = 'PAUSED' WHERE id = ?", line.id());
        jdbc.update("UPDATE user_browser SET work_key = ? WHERE id = ?", BrowserTurnKeys.subtask(line.id()), asked);
        jdbc.update("UPDATE agent_execution SET subtask_id = ?, asked_at = ?, ask_text = '{}' WHERE id = ?", line.id(), Timestamp.from(askedAt), run);
        var offer = offers.save(ProductOffer.forChoice(202L, 1L, chooser.id(), "browser", null, "sweeper-wait", Instant.now().plus(Duration.ofMinutes(15))));
        var real = new UserBrowserSweeper(
            service, screens(), repository, runtime, usage, userId -> true, waits, event -> {
            },
            LiveProperties.fixed(BrowserProperties.class, properties(true)), Clock.systemUTC(), FakeBrowserService.ready(), mock(BrowserProfileStore.class), mock(PlatformTransactionManager.class), revivalOf(service));

        try {
            real.sweep();

            assertThat(repository.findById(asked).orElseThrow().status()).as("질문 카드").isEqualTo(UserBrowserStatus.RUNNING);
            assertThat(repository.findById(choosing).orElseThrow().status()).as("구매 선택 카드").isEqualTo(UserBrowserStatus.RUNNING);
            assertThat(status(203L)).as("기다릴 것 없음").isEqualTo(UserBrowserStatus.STOPPED);
        } finally {
            offers.deleteById(offer.id());
            McpCallSigner.clearRuns(jdbc, List.of("sweeper-wait"));
            subtasks.deleteById(line.id());
        }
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
        Long id = seat(201L);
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
        runtime.plant("c-late", profileKey(201L), true);
        sweeper.sweep();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(status(202L)).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(runtime.removed()).contains("c-late");
    }


    @Test
    @DisplayName("구글 로그인은 막혀도 자격을 잃지 않은 평가 전용 사용자의 브라우저는 점검이 멈추지 않는다(1분마다 켜고 끄기 되풀이 방지)")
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
            service, screens(), repository, runtime, usage, evaluation, this::waiting, event -> {
            },
            LiveProperties.fixed(BrowserProperties.class, properties(true)), Clock.systemUTC(), FakeBrowserService.ready(), mock(BrowserProfileStore.class), mock(PlatformTransactionManager.class), revivalOf(service));

        evaluating.sweep();

        assertThat(status(203L)).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("점검 중 DB 예외가 나도 밖으로 던지지 않는다")
    void swallowsDatabaseErrorDuringSweep() {
        UserBrowserRepository broken = mock(UserBrowserRepository.class);
        when(broken.findByWorkKeyIsNotNullOrderByAssignedAtAsc())
            .thenThrow(new DataAccessResourceFailureException("db down"));
        UserBrowserSweeper failing = new UserBrowserSweeper(service, screens(), broken, runtime, usage, userId -> true, this::waiting, event -> {
        },
            LiveProperties.fixed(BrowserProperties.class, properties(true)), Clock.systemUTC(), FakeBrowserService.ready(), mock(BrowserProfileStore.class), mock(PlatformTransactionManager.class), revivalOf(service));

        failing.onReady();
        failing.sweep();

        assertThat(runtime.removed()).isEmpty();
    }


    @Test
    @DisplayName("서버 비밀값을 저장하지 못하는 설치는 뜰 때 모든 줄에서 열쇠를 넘긴 표시를 비우고, 기능이 꺼져 있어도 비운다")
    void forgetsHandedKeysOnStartWithoutStoredSecret() {
        seat(201L);
        service.start(browser(201L));
        assertThat(repository.find(browser(201L)).orElseThrow().keyHanded()).isTrue();
        UserBrowserSweeper withoutKek = new UserBrowserSweeper(
            service(false), screens(), repository, runtime, usage, userId -> true, this::waiting, event -> {
            },
            LiveProperties.fixed(BrowserProperties.class, properties(false)), Clock.systemUTC(), FakeBrowserService.ready().persistent(false),
            mock(BrowserProfileStore.class), transactions, revivalOf(service(false)));

        withoutKek.onReady();

        UserBrowser row = repository.find(browser(201L)).orElseThrow();
        assertThat(row.status()).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(row.containerId()).isEqualTo("c1");
        assertThat(row.serviceContainerId()).isNull();
    }


    @Test
    @DisplayName("서버 비밀값을 저장하는 설치는 뜰 때 열쇠를 넘긴 표시를 그대로 둔다")
    void keepsHandedKeysOnStartWithStoredSecret() {
        seat(201L);
        service.start(browser(201L));
        UserBrowserSweeper withKek = new UserBrowserSweeper(
            service, screens(), repository, runtime, usage, userId -> true, this::waiting, event -> {
            },
            LiveProperties.fixed(BrowserProperties.class, properties(true)), Clock.systemUTC(), FakeBrowserService.ready(), mock(BrowserProfileStore.class), transactions, revivalOf(service));

        withKek.onReady();

        assertThat(repository.find(browser(201L)).orElseThrow().keyHanded()).isTrue();
    }


    @Test
    @DisplayName("기능이 꺼져 있으면 아무것도 하지 않는다")
    void doesNothingWhenDisabled() {
        runtime.plant("stranger", "f".repeat(64), true);
        UserBrowserSweeper disabled = new UserBrowserSweeper(
            service(false), screens(), repository, runtime, usage, userId -> false, this::waiting, event -> {
            },
            LiveProperties.fixed(BrowserProperties.class, properties(false)), Clock.systemUTC(), FakeBrowserService.ready(), mock(BrowserProfileStore.class), mock(PlatformTransactionManager.class), revivalOf(service(false)));

        disabled.sweep();
        disabled.onAccessRevoked(new UserAccessRevoked(201L));

        assertThat(runtime.removed()).isEmpty();
    }


    @Test
    @DisplayName("서비스가 거듭 죽어 종료 코드 76 으로 끝난 컨테이너는 지우기 전에 종료 코드를 읽고 줄을 FAILED, service_failed 로 둔다")
    void marksServiceFailedBeforeRemovingContainer() {
        Long id = running(201L);
        runtime.exit("c1", 76);
        ageUpdate(id, Duration.ofMinutes(1));

        sweeper.reconcile();

        UserBrowser failed = repository.find(browser(201L)).orElseThrow();
        assertThat(failed.status()).isEqualTo(UserBrowserStatus.FAILED);
        assertThat(failed.lastError()).isEqualTo(BrowserFailureCode.SERVICE_FAILED);
        assertThat(failed.containerId()).isNull();
        assertThat(runtime.calls()).as("종료 코드를 읽은 뒤에 지운다").containsSubsequence("exitCode:c1", "remove:c1");
        assertThat(runtime.calls().indexOf("remove:c1")).isGreaterThan(runtime.calls().indexOf("exitCode:c1"));
        assertThat(runtime.containers()).isEmpty();
    }


    @Test
    @DisplayName("다른 종료 코드로 끝난 컨테이너는 지금처럼 지우고 줄을 STOPPED 로 되돌린다")
    void resetsBrowserExitedWithOtherCode() {
        Long id = running(201L);
        runtime.exit("c1", 1);
        ageUpdate(id, Duration.ofMinutes(1));

        sweeper.reconcile();

        assertThat(status(201L)).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(runtime.removed()).contains("c1");
    }


    @Test
    @DisplayName("상태 맞추기와 비서 도구가 같은 끝난 컨테이너를 차례로 봐도 되살리기는 한 번만 세어 다음 호출이 다시 켠다")
    void countsServiceFailureOnce() {
        UserBrowserRevival revival = revivalOf(service);
        UserBrowserSweeper shared = sweeperWith(service, FakeBrowserService.ready(), Clock.systemUTC(), revival);
        Long id = running(201L);
        runtime.exit("c1", 76);
        ageUpdate(id, Duration.ofMinutes(1));

        shared.reconcile();
        // 두 번 셌다면 상한(10분 안 두 번)에 걸려 여기서 거절된다
        ReachableBrowser reached = revival.ensureReachable(browser(201L));

        assertThat(reached.restarted()).as("앞 브라우저의 탭이 사라졌으므로 다시 켰다고 알린다").isTrue();
        assertThat(status(201L)).isEqualTo(UserBrowserStatus.RUNNING);
        runtime.exit("c2", 76);
        assertThatThrownBy(() -> revival.ensureReachable(browser(201L))).as("두 번째로 끝나면 상한이다").isInstanceOf(BrowserStrainedException.class);
    }


    @Test
    @DisplayName("끝난 컨테이너의 줄 저장이 다른 갱신과 겹치면 컨테이너를 지우지 않고 다음 점검으로 넘긴다")
    void keepsContainerWhenServiceFailureConflicts() {
        UserBrowserRevival real = revivalOf(service);
        UserBrowserRevival conflicting = mock(UserBrowserRevival.class);
        // 점검이 줄을 읽은 뒤 다른 갱신이 버전을 올린 것으로 둔다. 판정은 실제 진입점이 한다
        when(conflicting.serviceFailed(any())).thenAnswer(call -> {
            jdbc.update("UPDATE user_browser SET version = version + 1 WHERE user_id = ?", 201L);
            return real.serviceFailed(call.getArgument(0));
        });
        Long id = running(201L);
        runtime.exit("c1", 76);
        ageUpdate(id, Duration.ofMinutes(1));

        sweeperWith(service, FakeBrowserService.ready(), Clock.systemUTC(), conflicting).reconcile();

        assertThat(runtime.removed()).as("지우면 종료 코드를 다시 읽지 못한다").isEmpty();
        assertThat(status(201L)).isEqualTo(UserBrowserStatus.RUNNING);

        sweeperWith(service, FakeBrowserService.ready(), Clock.systemUTC(), real).reconcile();

        assertThat(status(201L)).as("다음 점검이 종료 코드를 읽어 처리한다").isEqualTo(UserBrowserStatus.FAILED);
        assertThat(repository.find(browser(201L)).orElseThrow().lastError()).isEqualTo(BrowserFailureCode.SERVICE_FAILED);
        assertThat(runtime.removed()).contains("c1");
    }


    @Test
    @DisplayName("기록 파일 점검은 꺼진 브라우저까지 모든 프로필을 오늘 날짜로 정리하고, 기능이 꺼져 있어도 돌며 한 프로필이 실패해도 다음으로 넘어간다")
    void prunesServiceLogsOfEveryProfile() {
        running(201L);
        seat(202L);
        FakeBrowserService link = FakeBrowserService.ready().failPruningWith(new IllegalStateException("cannot list"));
        Clock later = Clock.fixed(Instant.parse("2026-12-17T00:30:00Z"), ZoneOffset.UTC);
        UserBrowserSweeper disabled = sweeperWith(service(false), link, later, revivalOf(service));

        disabled.pruneServiceLogs();

        assertThat(link.pruned()).containsExactly(
            profileKey(201L) + "@2026-12-17", profileKey(202L) + "@2026-12-17");
    }


    private UserBrowserSweeper sweeperWith(UserBrowserService browsers, FakeBrowserService link, Clock clock, UserBrowserRevival revival) {
        return new UserBrowserSweeper(
            browsers, screens(), repository, runtime, usage, userId -> true, this::waiting, event -> {
            },
            LiveProperties.fixed(BrowserProperties.class, properties(true)), clock, link, mock(BrowserProfileStore.class), mock(PlatformTransactionManager.class), revival);
    }


    private boolean waiting(BrowserKey browserKey, Instant since) {
        if (waitFails) {
            throw new IllegalStateException("wait lookup failed");
        }
        return waiting.contains(browserKey.userId());
    }


    private Long running(Long userId) {
        Long id = seat(userId);
        service.start(browser(userId));
        return id;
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


    private void ageUpdate(Long id, Duration age) {
        jdbc.update(
            "UPDATE user_browser SET updated_at = ? WHERE id = ?",
            Timestamp.from(Instant.now().minus(age)),
            id);
    }


    private BrowserScreens screens() {
        return new BrowserScreens(new FakeRemoteScreen(), new VirtualThreadBackgroundTasks(), usage, new BrowserAgentTabs(), TestBrowserOwners.nobody(), () -> Duration.ofMinutes(30), Duration.ofSeconds(2));
    }


    private UserBrowserService service(boolean enabled) {
        return UserBrowserServiceTestFactory.create(
            repository,
            runtime,
            profiles(),
            address -> true,
            LiveProperties.fixed(BrowserProperties.class, properties(enabled)),
            Clock.systemUTC(),
            new BrowserScreens(new FakeRemoteScreen(), new VirtualThreadBackgroundTasks(), usage, new BrowserAgentTabs(), TestBrowserOwners.nobody(), () -> Duration.ofMinutes(30), Duration.ofSeconds(2)));
    }


    private BrowserProperties properties(boolean enabled) {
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
            configured.current().waitHoldTimeout(),
            null, Duration.ofSeconds(10), 4, null);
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


    @Test
    @DisplayName("일마다 나누기 전에 쓰던 0번 자리의 켜진 컨테이너는 끄고 줄은 남기며, 일에 배정한 자리는 그대로 둔다")
    void stopsRunningSeatWithoutWork() {
        running(202L);
        UserBrowser old = UserBrowser.seat(201L, 0, "a".repeat(64), Instant.now());
        old.beginStart(Instant.now());
        old.markRunning("old", Instant.now());
        Long id = repository.saveAndFlush(old).id();
        runtime.plant("old", "a".repeat(64), true);

        sweeper.sweep();

        assertThat(repository.findById(id).orElseThrow().status()).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(runtime.removed()).containsExactly("old");
        assertThat(status(202L)).isEqualTo(UserBrowserStatus.RUNNING);
    }


    /** 그 사용자의 일에 자리를 배정하고 그 번호를 돌려준다. */
    private Long seat(Long userId) {
        return UserBrowserServiceTestFactory.seat(repository, userId);
    }


    private String profileKey(Long userId) {
        return repository.find(browser(userId)).orElseThrow().profileKey();
    }
}

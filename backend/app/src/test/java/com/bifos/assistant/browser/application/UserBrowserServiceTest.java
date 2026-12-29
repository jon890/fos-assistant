package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserHolds;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.BrowserSeatMap;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.domain.BrowserKey;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import java.util.UUID;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.user.domain.AppUser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.browser.domain.BrowserFailureCode;
import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.UserBrowserSnapshot;
import com.bifos.assistant.browser.docker.infra.DockerBrowserHost;
import com.bifos.assistant.browser.docker.infra.FileBrowserProfileStore;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.domain.ServiceState;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeBrowserRuntime;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.NoopBrowserProfileStore;
import com.bifos.assistant.testsupport.FakeBrowserService;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.dao.OptimisticLockingFailureException;

/**
 * 켜기, 끄기, 지우기의 순서와 동시 수, 실패 처리를 실제 DB 와 대역 proxy 로 본다. 규칙은 {@code docs/features/browser/user-browser/flow.md} 의
 * 「상태 전이」 다.
 */
@BackendIntegrationTest
class UserBrowserServiceTest {

    /** 평가 몫 검사의 가족 사용자 번호다. 검사가 만드는 평가 전용 사용자의 번호와 겹치지 않게 크게 둔다. */
    private static final Long FAMILY_A = 910_001L;
    private static final Long FAMILY_B = 910_002L;

    @Autowired
    UserBrowserRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    UserBrowserService injectedService;

    @Autowired
    BrowserActivityTracker injectedActivity;

    @Autowired
    TestClock injectedClock;

    @Autowired
    ApplicationContext context;

    @Autowired
    AppUserRepository users;

    private FakeBrowserRuntime runtime;
    private final Set<String> profileDirs = ConcurrentHashMap.newKeySet();
    private final List<String> profileCalls = Collections.synchronizedList(new ArrayList<>());
    private final AtomicBoolean cdpReady = new AtomicBoolean(true);
    /** 대역 프로필 저장소가 디렉터리를 만들기 전에 부른다. 시험이 바꿔 끼워 만들기 도중에 멈춘다. */
    private volatile Runnable beforeEnsure = () -> {
    };

    /** 브라우저 서비스 대역이다. 기본은 서비스가 살아 있고 {@link #cdpReady} 가 Chromium 이 답하는지를 정한다. */
    private FakeBrowserService link;

    /** 마지막으로 만든 서비스가 쓰는 곳이다. */
    private DockerBrowserHost host;

    /** 켠 직후 탭 정리가 불렸을 때 그 줄의 상태다. */
    private final List<UserBrowserStatus> trimmed = new CopyOnWriteArrayList<>();


    @BeforeEach
    void setUp() {
        trimmed.clear();
        link = FakeBrowserService.chromium(address -> cdpReady.get());
        runtime = new FakeBrowserRuntime();
        profileDirs.clear();
        profileCalls.clear();
        cdpReady.set(true);
        beforeEnsure = () -> {
        };
    }


    @Test
    @DisplayName("같은 사람의 두 일이 자리를 하나씩 받으면 저마다 다른 프로필의 브라우저를 만들어 켠다")
    void eachSeatHasItsOwnBrowser() {
        BrowserKey first = new BrowserKey(101L, "turn:1");
        BrowserKey second = new BrowserKey(101L, "turn:2");
        BrowserSeatMap seats = key -> new BrowserSeat(key.userId(), key.equals(second) ? 2 : 1);
        UserBrowserRepository bySeat = mock(UserBrowserRepository.class, delegatesTo(repository));
        doAnswer(call -> repository.findByUserIdAndSeatNo(101L, seats.seat(call.getArgument(0)).no())).when(bySeat).find(any());
        UserBrowserService service = service(true, 2, bySeat);
        ReflectionTestUtils.setField(service, "seatMap", seats);

        BrowserEndpoint one = service.ensureRunning(first);
        BrowserEndpoint two = service.ensureRunning(second);

        assertThat(two.browser()).isNotEqualTo(one.browser());
        assertThat(service.ensureRunning(first)).as("앞 일은 쓰던 브라우저 그대로").isEqualTo(one);
        assertThat(repository.findByUserIdOrderBySeatNoAsc(101L)).extracting(UserBrowser::seatNo).containsExactly(1, 2);
        assertThat(profileDirs).hasSize(2).contains(UserBrowserService.profileKey(101L));
    }


    @Test
    @DisplayName("두 사람이 같은 때 마지막 한 자리를 켜도 하나만 켜지고 다른 쪽은 자리가 찼다는 답을 받는다")
    void lastRoomIsGivenOnce() throws Exception {
        UserBrowserRepository counted = mock(UserBrowserRepository.class, delegatesTo(repository));
        CountDownLatch bothCounting = new CountDownLatch(2);
        // 세기와 켜기 시작의 저장을 잠금으로 묶지 않으면 둘이 여기서 만나 둘 다 자리가 남았다고 본다. 묶었으면 먼저 센 쪽이 혼자 기다리다 지나간다
        doAnswer(call -> {
            long running = repository.countRunningOfFamily(call.getArgument(0), call.getArgument(1));
            bothCounting.countDown();
            bothCounting.await(300, TimeUnit.MILLISECONDS);
            return running;
        }).when(counted).countRunningOfFamily(any(), any());
        UserBrowserService service = service(true, 1, counted);
        service.create(101L);
        service.create(102L);

        List<Future<Optional<ErrorCode>>> starts;
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            starts = Stream.of(101L, 102L).map(userId -> pool.submit(() -> {
                try {
                    service.start(userId);
                    return Optional.<ErrorCode>empty();
                } catch (ApiException ex) {
                    return Optional.of(ex.code());
                }
            })).toList();
        }

        assertThat(starts).extracting(Future::get).containsExactlyInAnyOrder(Optional.empty(), Optional.of(ErrorCode.BROWSER_CAPACITY));
        assertThat(runtime.containers()).hasSize(1);
    }


    @Test
    @DisplayName("만들면 프로필 디렉터리 없이 STOPPED 로 저장되며 두 번 만들면 BROWSER_EXISTS 다")
    void createsStoppedBrowserOnce() {
        UserBrowserService service = service(true, 2);

        UserBrowserSnapshot created = service.create(101L);

        assertThat(created.status()).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(profileDirs).as("프로필은 켤 때 만든다").isEmpty();
        assertThat(UserBrowserService.profileKey(101L)).matches("[0-9a-f]{64}");
        assertCode(() -> service.create(101L), ErrorCode.BROWSER_EXISTS);
    }


    @Test
    @DisplayName("켜면 컨테이너를 만들고 켜서 CDP 가 답한 뒤 RUNNING 이 된다")
    void startsBrowserUntilCdpAnswers() {
        UserBrowserService service = service(true, 2);
        service.create(101L);

        UserBrowserSnapshot started = service.start(101L);

        assertThat(started.status()).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(started.startedAt()).isNotNull();
        assertThat(runtime.containers()).hasSize(1);
        assertThat(runtime.containers().values().iterator().next().running()).isTrue();
        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().browserRef().value()).isEqualTo("c1");
    }


    @Test
    @DisplayName("이미 켜진 브라우저를 켜면 컨테이너를 더 만들지 않고 그대로 돌려준다")
    void returnsRunningBrowserWithoutNewContainer() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        service.start(101L);

        UserBrowserSnapshot again = service.start(101L);

        assertThat(again.status()).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(runtime.containers()).hasSize(1);
    }


    @Test
    @DisplayName("동시 수가 차면 BROWSER_CAPACITY 로 거절하고 켜진 브라우저를 멈추지 않는다")
    void rejectsStartBeyondCapacity() {
        UserBrowserService service = service(true, 1);
        service.create(101L);
        service.create(102L);
        service.start(101L);

        assertCode(() -> service.start(102L), ErrorCode.BROWSER_CAPACITY);

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(repository.findByUserIdAndSeatNo(102L, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.STOPPED);
    }


    @Test
    @DisplayName("CDP 가 정한 시간 안에 답하지 않으면 컨테이너를 지우고 FAILED 로 둔다")
    void failsAndRemovesContainerWhenCdpTimesOut() {
        UserBrowserService service = service(true, 2, repository, new ExpiringClock());
        service.create(101L);
        cdpReady.set(false);

        assertCode(() -> service.start(101L), ErrorCode.BROWSER_START_FAILED);

        var saved = repository.findByUserIdAndSeatNo(101L, 1).orElseThrow();
        assertThat(saved.status()).isEqualTo(UserBrowserStatus.FAILED);
        assertThat(saved.lastError()).isEqualTo(BrowserFailureCode.START_TIMEOUT);
        assertThat(runtime.removed()).containsExactly("c1");
        assertThat(runtime.containers()).isEmpty();
    }


    @Test
    @DisplayName("켜는 도중 컨테이너가 끝나면 시간을 기다리지 않고 start_exited 로 두며 컨테이너를 지운다")
    void failsFastWhenContainerExits() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        runtime.exitOnStart(21);

        assertCode(() -> service.start(101L), ErrorCode.BROWSER_START_FAILED);

        var saved = repository.findByUserIdAndSeatNo(101L, 1).orElseThrow();
        assertThat(saved.status()).isEqualTo(UserBrowserStatus.FAILED);
        assertThat(saved.lastError()).isEqualTo(BrowserFailureCode.START_EXITED);
        assertThat(runtime.removed()).containsExactly("c1");

        runtime.exitOnStart(null);
        assertThat(service.start(101L).status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("켜기 전에 같은 프로필 키의 남은 컨테이너를 지우고 다른 키의 컨테이너는 둔다")
    void removesLeftoverContainersOfSameProfileBeforeStart() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        runtime.plant("leftover", UserBrowserService.profileKey(101L), true);
        runtime.plant("other", UserBrowserService.profileKey(102L), true);

        assertThat(service.start(101L).status()).isEqualTo(UserBrowserStatus.RUNNING);

        assertThat(runtime.removed()).containsExactly("leftover");
        assertThat(runtime.containers()).containsOnlyKeys("other", "c1");
    }


    @Test
    @ExtendWith(OutputCaptureExtension.class)
    @DisplayName("상한이 차서 만들기나 켜기를 거절당하면 켜기 실패로 남기거나 경고하지 않고 꺼진 채로 두며, 자리가 나면 다시 켜진다")
    void capacityRefusalLeavesBrowserStopped(CapturedOutput output) {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        for (String refused : List.of("create", "start")) {
            runtime.fullActions().add(refused);

            assertCode(() -> service.start(101L), ErrorCode.BROWSER_CAPACITY);

            assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().status()).as(refused).isEqualTo(UserBrowserStatus.STOPPED);
            assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastError()).as(refused).isNull();
            assertThat(runtime.containers()).as(refused).isEmpty();
            runtime.fullActions().clear();
        }
        assertThat(output.getAll()).doesNotContain("start failed");

        service.start(101L);

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("남은 컨테이너를 확인하지 못하면 새 컨테이너를 만들지 않고 start_failed 로 둔다")
    void doesNotCreateWhenLeftoversCannotBeChecked() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        runtime.failingActions().add("list");

        assertCode(() -> service.start(101L), ErrorCode.BROWSER_START_FAILED);

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastError()).isEqualTo(BrowserFailureCode.START_FAILED);
        assertThat(runtime.containers()).isEmpty();
    }


    @Test
    @DisplayName("남은 컨테이너를 지우지 못하면 새 컨테이너를 만들지 않고 start_failed 로 둔다")
    void doesNotCreateWhenLeftoverCannotBeRemoved() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        runtime.plant("leftover", UserBrowserService.profileKey(101L), true);
        runtime.failingActions().add("remove");

        assertCode(() -> service.start(101L), ErrorCode.BROWSER_START_FAILED);

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastError()).isEqualTo(BrowserFailureCode.START_FAILED);
        assertThat(runtime.containers()).containsOnlyKeys("leftover");
    }


    @Test
    @DisplayName("켜진 브라우저를 다시 켜면 남은 컨테이너 정리가 돌지 않아 켜진 컨테이너를 지우지 않는다")
    void startingRunningBrowserDoesNotRemoveItsContainer() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        service.start(101L);

        service.start(101L);

        assertThat(runtime.removed()).isEmpty();
        assertThat(runtime.containers()).containsOnlyKeys("c1");
    }


    @Test
    @DisplayName("proxy 가 켜기를 거절하면 만든 컨테이너를 지우고 start_failed 로 둔 뒤 다시 켤 수 있다")
    void failsOnProxyErrorAndAllowsRetry() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        runtime.failingActions().add("start");

        assertCode(() -> service.start(101L), ErrorCode.BROWSER_START_FAILED);
        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastError()).isEqualTo(BrowserFailureCode.START_FAILED);
        assertThat(runtime.containers()).isEmpty();

        runtime.failingActions().clear();
        assertThat(service.start(101L).status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("끄면 컨테이너를 멈추고 지운 뒤 STOPPED 가 되고 멈춘 브라우저를 다시 꺼도 그대로다")
    void stopsAndRemovesContainer() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        service.start(101L);

        UserBrowserSnapshot stopped = service.stop(101L);

        assertThat(stopped.status()).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(runtime.containers()).isEmpty();
        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().browserRef()).isNull();
        assertThat(service.stop(101L).status()).isEqualTo(UserBrowserStatus.STOPPED);
    }


    @Test
    @DisplayName("proxy 가 끄기를 거절하면 stop_failed 로 두고 BROWSER_STOP_FAILED 이며 다시 끌 수 있다")
    void failsStopOnProxyErrorAndAllowsRetry() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        service.start(101L);
        runtime.failingActions().add("stop");

        assertCode(() -> service.stop(101L), ErrorCode.BROWSER_STOP_FAILED);
        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastError()).isEqualTo(BrowserFailureCode.STOP_FAILED);

        runtime.failingActions().clear();
        assertThat(service.stop(101L).status()).isEqualTo(UserBrowserStatus.STOPPED);
    }


    @Test
    @DisplayName("평가 전용 사용자 브라우저는 가족 상한에 세지 않아 가족이 상한까지 켤 수 있고, 다른 그룹의 평가 전용 사용자가 둘째로 켜면 BROWSER_CAPACITY 다")
    void countsEvaluationBrowsersApartFromFamily() {
        UserBrowserService service = service(true, 1);
        Long first = evaluationUser(901L);
        Long second = evaluationUser(902L);
        for (Long userId : List.of(first, second, FAMILY_A, FAMILY_B)) {
            service.create(userId);
        }

        assertThat(service.start(first).status()).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(service.start(FAMILY_A).status()).isEqualTo(UserBrowserStatus.RUNNING);

        assertCode(() -> service.start(FAMILY_B), ErrorCode.BROWSER_CAPACITY);
        assertCode(() -> service.start(second), ErrorCode.BROWSER_CAPACITY);
        assertThat(repository.findByUserIdAndSeatNo(first, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("가족 브라우저가 상한까지 켜져 있어도 평가 전용 사용자 브라우저는 켜진다")
    void startsEvaluationBrowserWhileFamilyIsFull() {
        UserBrowserService service = service(true, 1);
        Long evaluation = evaluationUser(901L);
        service.create(FAMILY_A);
        service.create(evaluation);
        service.start(FAMILY_A);

        assertThat(service.start(evaluation).status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("끄다 실패해 컨테이너가 남은 평가 전용 사용자 브라우저는 평가 몫에만 세어 가족은 켜고 다른 평가 전용 사용자는 막힌다")
    void countsFailedEvaluationBrowserInEvaluationShare() {
        UserBrowserService service = service(true, 1);
        Long first = evaluationUser(901L);
        Long second = evaluationUser(902L);
        for (Long userId : List.of(first, second, FAMILY_A)) {
            service.create(userId);
        }
        service.start(first);
        runtime.failingActions().add("stop");
        assertCode(() -> service.stop(first), ErrorCode.BROWSER_STOP_FAILED);
        runtime.failingActions().clear();

        assertThat(service.start(FAMILY_A).status()).isEqualTo(UserBrowserStatus.RUNNING);
        assertCode(() -> service.start(second), ErrorCode.BROWSER_CAPACITY);
    }


    @Test
    @DisplayName("끄다 실패해 컨테이너가 남은 브라우저도 동시 수에 든다")
    void countsFailedBrowserWithContainerTowardCapacity() {
        UserBrowserService service = service(true, 1);
        service.create(101L);
        service.create(102L);
        service.start(101L);
        runtime.failingActions().add("stop");
        assertCode(() -> service.stop(101L), ErrorCode.BROWSER_STOP_FAILED);
        runtime.failingActions().clear();

        assertCode(() -> service.start(102L), ErrorCode.BROWSER_CAPACITY);
    }


    @Test
    @DisplayName("끄다 실패해 남은 컨테이너를 켜기가 지우면 동시 수 1 에서도 다시 켤 수 있다")
    void restartsAfterLeftoverRemovalWithSingleSlot() {
        UserBrowserService service = service(true, 1);
        service.create(101L);
        service.start(101L);
        runtime.failingActions().add("stop");
        assertCode(() -> service.stop(101L), ErrorCode.BROWSER_STOP_FAILED);
        runtime.failingActions().clear();

        assertThat(service.start(101L).status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("만들 때 지우다 만 프로필 디렉터리를 먼저 비운다")
    void clearsLeftoverProfileOnCreate() {
        UserBrowserService service = service(true, 2);

        service.create(101L);

        assertThat(profileCalls).containsExactly("delete");
    }


    @Test
    @DisplayName("지우면 끈 뒤 프로필 디렉터리와 줄을 지운다")
    void deletesBrowserWithProfile() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        service.start(101L);

        service.delete(101L);

        assertThat(repository.findByUserIdAndSeatNo(101L, 1)).isEmpty();
        assertThat(profileDirs).isEmpty();
        assertThat(runtime.containers()).isEmpty();
    }


    @Test
    @DisplayName("끄다 실패해 컨테이너가 남은 줄을 켜면 남은 컨테이너를 먼저 지우고 새로 띄운다")
    void removesLeftoverContainerBeforeRestart() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        service.start(101L);
        runtime.failingActions().add("stop");
        assertCode(() -> service.stop(101L), ErrorCode.BROWSER_STOP_FAILED);
        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().browserRef().value()).isEqualTo("c1");
        runtime.failingActions().clear();

        assertThat(service.start(101L).status()).isEqualTo(UserBrowserStatus.RUNNING);

        assertThat(runtime.removed()).containsExactly("c1");
        assertThat(runtime.containers()).containsOnlyKeys("c2");
    }


    @Test
    @DisplayName("남은 컨테이너를 지우지 못하면 BROWSER_STOP_FAILED 로 거절하고 번호를 남긴다")
    void rejectsRestartWhenLeftoverRemovalFails() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        service.start(101L);
        runtime.failingActions().add("stop");
        assertCode(() -> service.stop(101L), ErrorCode.BROWSER_STOP_FAILED);
        runtime.failingActions().clear();
        runtime.failingActions().add("remove");

        assertCode(() -> service.start(101L), ErrorCode.BROWSER_STOP_FAILED);

        var saved = repository.findByUserIdAndSeatNo(101L, 1).orElseThrow();
        assertThat(saved.status()).isEqualTo(UserBrowserStatus.FAILED);
        assertThat(saved.browserRef().value()).isEqualTo("c1");
        assertThat(runtime.containers()).containsOnlyKeys("c1");
    }


    @Test
    @DisplayName("지우는 사이에 다른 전이가 줄을 바꾸면 BROWSER_BUSY 이고 줄과 프로필이 남는다")
    void keepsRowAndProfileWhenChangedDuringDelete() {
        UserBrowserRepository racing = mock(UserBrowserRepository.class, delegatesTo(repository));
        doAnswer(call -> {
            jdbc.update(
                "UPDATE user_browser SET status = 'STARTING', version = version + 1 WHERE user_id = 101");
            repository.delete(call.getArgument(0));
            return null;
        })
            .when(racing)
            .delete(any());
        UserBrowserService service = service(true, 2, racing);
        service.create(101L);
        profileDirs.add(UserBrowserService.profileKey(101L));

        assertCode(() -> service.delete(101L), ErrorCode.BROWSER_BUSY);

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.STARTING);
        assertThat(profileDirs).containsExactly(UserBrowserService.profileKey(101L));
    }


    @Test
    @DisplayName("관리자는 번호로 끄고 지운다")
    void stopsAndDeletesById() {
        UserBrowserService service = service(true, 2);
        Long id = service.create(101L).id();
        service.start(101L);

        assertThat(service.stopById(id).status()).isEqualTo(UserBrowserStatus.STOPPED);
        service.deleteById(id);

        assertThat(repository.findById(id)).isEmpty();
        assertCode(() -> service.stopById(id), ErrorCode.BROWSER_NOT_FOUND);
    }


    @Test
    @DisplayName("없는 브라우저를 켜면 BROWSER_NOT_FOUND 다")
    void rejectsStartWithoutBrowser() {
        assertCode(() -> service(true, 2).start(999L), ErrorCode.BROWSER_NOT_FOUND);
    }


    @Test
    @DisplayName("기능이 꺼져 있으면 모든 쓰기가 BROWSER_DISABLED 이고 조회만 된다")
    void rejectsWritesWhenDisabled() {
        UserBrowserService service = service(false, 2);

        assertCode(() -> service.create(101L), ErrorCode.BROWSER_DISABLED);
        assertCode(() -> service.start(101L), ErrorCode.BROWSER_DISABLED);
        assertCode(() -> service.stop(101L), ErrorCode.BROWSER_DISABLED);
        assertCode(() -> service.delete(101L), ErrorCode.BROWSER_DISABLED);
        assertCode(() -> service.stopById(1L), ErrorCode.BROWSER_DISABLED);
        assertCode(() -> service.deleteById(1L), ErrorCode.BROWSER_DISABLED);
        assertThat(service.get(101L)).isEmpty();
        assertThat(runtime.containers()).isEmpty();
    }


    @Test
    @DisplayName("켜진 브라우저의 활동 시각은 1분에 한 번까지만 바뀐다")
    void touchesRunningBrowserOncePerMinute() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        service.start(101L);
        // DB 는 나노초를 마이크로초로 반올림해 남기므로 메모리의 시각 대신 저장된 값끼리 견준다
        var stored = repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastActiveAt();

        service.touch(BrowserKeys.browser(101L));

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastActiveAt()).isEqualTo(stored);
    }


    @Test
    @DisplayName("마지막 기록에서 1분이 지나지 않은 활동은 DB 를 읽지 않고 거른다")
    void skipsDatabaseWithinTouchInterval() {
        service(true, 2).create(101L);
        Long id = service(true, 2).start(101L).id();
        jdbc.update(
            "UPDATE user_browser SET last_active_at = ? WHERE id = ?",
            Timestamp.from(Instant.now().minus(Duration.ofMinutes(2))),
            id);
        UserBrowserRepository counting = mock(UserBrowserRepository.class, delegatesTo(repository));
        UserBrowserService service = service(true, 2, counting);

        service.touch(BrowserKeys.browser(101L));
        service.touch(BrowserKeys.browser(101L));
        service.touch(BrowserKeys.browser(101L));

        verify(counting, times(1)).find(any());
        verify(counting, times(1)).save(any());
    }


    @Test
    @DisplayName("실제 Spring 서비스는 같은 저장소와 시계를 쓴 기록기 하나의 활동 캐시를 재사용한다")
    void usesOneActivityTrackerInSpringContext() {
        Long userId = 909101L;
        Instant started = Instant.parse("2026-10-11T00:00:00Z");
        injectedClock.set(started);
        UserBrowserService fixture = service(true, 2, repository, injectedClock);
        fixture.create(userId);
        fixture.start(userId);
        assertThat(context.getBeansOfType(BrowserActivityTracker.class).values()).containsExactly(injectedActivity);
        try {
            injectedClock.set(started.plusSeconds(60));
            injectedService.touch(BrowserKeys.browser(userId));
            assertThat(repository.findByUserIdAndSeatNo(userId, 1).orElseThrow().lastActiveAt()).isEqualTo(injectedClock.instant());

            jdbc.update("UPDATE user_browser SET last_active_at = ? WHERE user_id = ?", Timestamp.from(started), userId);
            injectedClock.set(started.plusSeconds(61));
            injectedService.touch(BrowserKeys.browser(userId));
            assertThat(repository.findByUserIdAndSeatNo(userId, 1).orElseThrow().lastActiveAt()).isEqualTo(started);

            injectedClock.set(started.plusSeconds(120));
            injectedService.touch(BrowserKeys.browser(userId));
            assertThat(repository.findByUserIdAndSeatNo(userId, 1).orElseThrow().lastActiveAt()).isEqualTo(injectedClock.instant());
        } finally {
            injectedActivity.clear(userId);
        }
    }


    @Test
    @DisplayName("1분 전에는 저장하지 않고 정확히 1분이 되면 DB 활동 시각을 갱신한다")
    void touchesAtExactMinuteBoundary() {
        TestClock clock = new TestClock();
        Instant started = Instant.parse("2026-10-11T00:00:00Z");
        clock.set(started);
        UserBrowserRepository counting = mock(UserBrowserRepository.class, delegatesTo(repository));
        UserBrowserService service = service(true, 2, counting, clock);
        service.create(101L);
        service.start(101L);
        clearInvocations(counting);

        service.touch(BrowserKeys.browser(101L));
        clock.set(started.plusSeconds(59));
        service.touch(BrowserKeys.browser(101L));

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastActiveAt()).isEqualTo(started);
        verify(counting, times(1)).find(any());
        clock.set(started.plusSeconds(60));
        service.touch(BrowserKeys.browser(101L));

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastActiveAt()).isEqualTo(clock.instant());
        verify(counting, times(2)).find(any());
        verify(counting, times(1)).save(any());
    }


    @Test
    @DisplayName("시계가 역행하면 DB를 다시 읽고 저장된 시각을 기억해 다음 1분 경계를 지킨다")
    void rereadsAfterClockReversalAndKeepsStoredTimestamp() {
        TestClock clock = new TestClock();
        Instant started = Instant.parse("2026-10-11T00:00:00Z");
        clock.set(started);
        UserBrowserRepository counting = mock(UserBrowserRepository.class, delegatesTo(repository));
        UserBrowserService service = service(true, 2, counting, clock);
        service.create(101L);
        service.start(101L);
        clearInvocations(counting);
        service.touch(BrowserKeys.browser(101L));

        clock.set(started.minusSeconds(120));
        service.touch(BrowserKeys.browser(101L));

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastActiveAt()).isEqualTo(started);
        verify(counting, times(2)).find(any());
        clock.set(started.plusSeconds(59));
        service.touch(BrowserKeys.browser(101L));
        verify(counting, times(2)).find(any());
        clock.set(started.plusSeconds(60));
        service.touch(BrowserKeys.browser(101L));

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastActiveAt()).isEqualTo(clock.instant());
        verify(counting, times(3)).find(any());
    }


    @Test
    @DisplayName("같은 사용자를 끈 뒤 시계가 역행한 채 다시 켜도 이전 활동 캐시가 새 기록을 막지 않는다")
    void clearsActivityCacheWhenStoppingBeforeRestart() {
        TestClock clock = new TestClock();
        Instant started = Instant.parse("2026-10-11T00:00:00Z");
        clock.set(started);
        UserBrowserService service = service(true, 2, repository, clock);
        service.create(101L);
        service.start(101L);
        clock.set(started.plusSeconds(60));
        service.touch(BrowserKeys.browser(101L));
        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastActiveAt()).isEqualTo(clock.instant());

        clock.set(started.plusSeconds(10));
        service.stop(101L);
        service.start(101L);
        clock.set(started.plusSeconds(70));
        service.touch(BrowserKeys.browser(101L));

        var saved = repository.findByUserIdAndSeatNo(101L, 1).orElseThrow();
        assertThat(saved.status()).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(saved.lastActiveAt()).isEqualTo(clock.instant());
    }


    @Test
    @DisplayName("활동 저장이 낙관적 잠금으로 실패하면 캐시를 갱신하지 않아 같은 시각의 다음 활동이 재시도한다")
    void retriesActivityAfterOptimisticFailure() {
        TestClock clock = new TestClock();
        Instant started = Instant.parse("2026-10-11T00:00:00Z");
        clock.set(started);
        UserBrowserRepository racing = mock(UserBrowserRepository.class, delegatesTo(repository));
        AtomicBoolean failFirst = new AtomicBoolean(true);
        doAnswer(call -> {
            if (failFirst.compareAndSet(true, false)) {
                throw new OptimisticLockingFailureException("concurrent activity");
            }
            return repository.save(call.getArgument(0));
        })
            .when(racing)
            .save(any());
        UserBrowserService service = service(true, 2, racing, clock);
        service.create(101L);
        service.start(101L);
        clock.set(started.plusSeconds(60));

        service.touch(BrowserKeys.browser(101L));

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastActiveAt()).isEqualTo(started);
        service.touch(BrowserKeys.browser(101L));
        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastActiveAt()).isEqualTo(clock.instant());
        verify(racing, times(2)).save(any());
    }


    @Test
    @DisplayName("멈춰 있거나 존재하지 않는 브라우저의 활동은 저장하지 않는다")
    void ignoresActivityForStoppedAndMissingBrowsers() {
        UserBrowserRepository counting = mock(UserBrowserRepository.class, delegatesTo(repository));
        UserBrowserService service = service(true, 2, counting);
        service.create(101L);
        var stored = repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastActiveAt();

        service.touch(BrowserKeys.browser(101L));
        service.touch(BrowserKeys.browser(102L));

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().lastActiveAt()).isEqualTo(stored);
        assertThat(repository.findByUserIdAndSeatNo(102L, 1)).isEmpty();
        verify(counting, never()).save(any());
    }


    @Test
    @DisplayName("중계가 켜 둘 때 브라우저가 없으면 만들고 켠 뒤 그 번호들을 준다")
    void ensureRunningCreatesAndStartsMissingBrowser() {
        UserBrowserService service = service(true, 2);

        BrowserEndpoint endpoint = service.ensureRunning(BrowserKeys.browser(101L));

        var saved = repository.findByUserIdAndSeatNo(101L, 1).orElseThrow();
        assertThat(saved.status()).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(endpoint).isEqualTo(new BrowserEndpoint(saved.id(), saved.browserRef()));
        assertThat(profileDirs).containsExactly(UserBrowserService.profileKey(101L));
    }


    @Test
    @DisplayName("다른 전이가 켜는 중이면 기다렸다가 RUNNING 이 되면 그 컨테이너의 주소를 준다")
    void ensureRunningWaitsForConcurrentStart() {
        UserBrowserService service = service(true, 2, repository, fixedClock());
        Long id = service.create(101L).id();
        markStatus(101L, "STARTING", null);
        service.sleeper = pause -> {
            runtime.plant("other-start", UserBrowserService.profileKey(101L), true);
            markStatus(101L, "RUNNING", "other-start");
        };

        BrowserEndpoint endpoint = service.ensureRunning(BrowserKeys.browser(101L));

        assertThat(endpoint).isEqualTo(new BrowserEndpoint(id, new BrowserRef("other-start")));
        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().browserRef().value()).isEqualTo("other-start");
        assertThat(runtime.containers()).containsOnlyKeys("other-start");
    }


    @Test
    @DisplayName("기다리는 사이 다른 전이가 STOPPED 로 끝나면 다시 켠다")
    void ensureRunningStartsAgainAfterConcurrentStop() {
        UserBrowserService service = service(true, 2, repository, fixedClock());
        service.create(101L);
        markStatus(101L, "STOPPING", null);
        service.sleeper = pause -> markStatus(101L, "STOPPED", null);

        BrowserEndpoint endpoint = service.ensureRunning(BrowserKeys.browser(101L));

        assertThat(endpoint.browser()).isEqualTo(new BrowserRef("c1"));
        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().browserRef().value()).isEqualTo("c1");
    }


    @Test
    @DisplayName("중지가 끝날 때까지 기다린 뒤 기능이 꺼져 있으면 브라우저를 다시 켜지 않고 BROWSER_DISABLED 로 거절한다")
    void awaitEndpointRejectsStartWhenDisabledAfterStop() {
        service(true, 2).create(101L);
        markStatus(101L, "STOPPING", null);
        profileCalls.clear();
        UserBrowserService service = service(false, 2, repository, fixedClock());
        service.sleeper = pause -> markStatus(101L, "STOPPED", null);

        assertCode(() -> service.awaitEndpoint(BrowserKeys.browser(101L)), ErrorCode.BROWSER_DISABLED);

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(profileCalls).isEmpty();
        assertThat(runtime.containers()).isEmpty();
    }


    @Test
    @DisplayName("자기 줄이 켜는 중인 채로 시간이 지나면 동시 수가 차 있어도 BROWSER_CAPACITY 가 아니라 BROWSER_BUSY 다")
    void ensureRunningReportsBusyWhenOwnStartNeverFinishes() {
        TestClock clock = fixedClock();
        UserBrowserService service = service(true, 1, repository, clock);
        service.create(101L);
        markStatus(101L, "STARTING", null);
        service.sleeper = clock::advance;

        assertCode(() -> service.ensureRunning(BrowserKeys.browser(101L)), ErrorCode.BROWSER_BUSY);

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.STARTING);
        assertThat(runtime.containers()).isEmpty();
    }


    @Test
    @DisplayName("켜기는 서비스가 Chromium 에 붙을 때까지 기다린 뒤 켜짐으로 두고, 켜기 시간 안에 끝내 붙지 않아도 켜짐으로 둔다")
    @Timeout(30)
    void startWaitsForServiceToAttach() {
        TestClock clock = fixedClock();
        UserBrowserService service = service(true, 2, repository, clock);
        Consumer<Duration> skip = clock::advance;
        ReflectionTestUtils.setField(host, "pause", skip);
        AtomicInteger asked = new AtomicInteger();
        link.attached(address -> asked.incrementAndGet() >= 2);
        service.create(101L);

        service.start(101L);

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(asked.get()).isEqualTo(2);

        link.attached(address -> false);
        service.create(102L);

        service.start(102L);

        assertThat(repository.findByUserIdAndSeatNo(102L, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("다른 브라우저로 동시 수가 차면 BROWSER_CAPACITY 를 그대로 던지고 켜진 브라우저를 멈추지 않는다")
    void ensureRunningPropagatesCapacity() {
        UserBrowserService service = service(true, 1);
        service.create(101L);
        service.start(101L);

        assertCode(() -> service.ensureRunning(BrowserKeys.browser(102L)), ErrorCode.BROWSER_CAPACITY);

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.RUNNING);
        assertThat(repository.findByUserIdAndSeatNo(102L, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.STOPPED);
    }


    @Test
    @DisplayName("자기 줄이 켜는 중이면 동시 수가 차 있어도 켜기는 BROWSER_CAPACITY 가 아니라 BROWSER_BUSY 다")
    void startReportsBusyBeforeCountingWhenOwnRowIsChanging() {
        UserBrowserService service = service(true, 1);
        service.create(101L);
        markStatus(101L, "STARTING", null);

        assertCode(() -> service.start(101L), ErrorCode.BROWSER_BUSY);

        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.STARTING);
        assertThat(runtime.containers()).isEmpty();
    }


    @Test
    @DisplayName("STOPPED 를 읽은 뒤 같은 사용자의 다른 요청이 먼저 켜기 시작하면 진 쪽은 BROWSER_CAPACITY 없이 기다려 그 주소를 받는다")
    void ensureRunningWaitsWhenAnotherRequestStartsAfterRead() {
        UserBrowserRepository racing = mock(UserBrowserRepository.class, delegatesTo(repository));
        AtomicBoolean raced = new AtomicBoolean(false);
        // 처음 STOPPED 를 읽은 직후 다른 요청이 잠금을 먼저 잡아 STARTING 으로 저장한 것처럼 바꾼다. 돌려주는 줄은 읽은 그대로다.
        // 줄이 없는 채로 시작해 그 첫 읽기가 기다리기의 읽기가 되게 한다
        doAnswer(call -> {
            Optional<UserBrowser> read = repository.find(call.getArgument(0));
            boolean stopped = read.map(browser -> browser.status() == UserBrowserStatus.STOPPED)
                .orElse(false);
            if (stopped && raced.compareAndSet(false, true)) {
                markStatus(101L, "STARTING", null);
            }
            return read;
        })
            .when(racing)
            .find(any());
        UserBrowserService service = service(true, 1, racing, fixedClock());
        service.sleeper = pause -> {
            runtime.plant("other-start", UserBrowserService.profileKey(101L), true);
            markStatus(101L, "RUNNING", "other-start");
        };

        BrowserEndpoint endpoint = service.ensureRunning(BrowserKeys.browser(101L));

        var saved = repository.findByUserIdAndSeatNo(101L, 1).orElseThrow();
        assertThat(raced).as("다른 요청이 끼어든 시점을 지났는지").isTrue();
        assertThat(endpoint).isEqualTo(new BrowserEndpoint(saved.id(), saved.browserRef()));
        assertThat(saved.browserRef().value()).isEqualTo("other-start");
        assertThat(runtime.containers()).containsOnlyKeys("other-start");
    }


    @Test
    @DisplayName("켜려던 브라우저가 잠금 안에서 사라지면 같은 자리의 새 브라우저를 켜 그 주소를 준다")
    void ensureRunningStartsReplacementAfterRead() {
        UserBrowserService replacing = service(true, 1);
        Long removed = replacing.create(101L).id();
        UserBrowserRepository racing = mock(UserBrowserRepository.class, delegatesTo(repository));
        AtomicBoolean raced = new AtomicBoolean(false);
        doAnswer(call -> {
            if (raced.compareAndSet(false, true)) {
                replacing.deleteById(removed);
                replacing.create(101L);
            }
            return repository.findById(call.getArgument(0));
        }).when(racing).findById(removed);
        UserBrowserService service = service(true, 1, racing, fixedClock());

        BrowserEndpoint endpoint = service.ensureRunning(BrowserKeys.browser(101L));

        var saved = repository.findByUserIdAndSeatNo(101L, 1).orElseThrow();
        assertThat(saved.id()).isNotEqualTo(removed);
        assertThat(endpoint).isEqualTo(new BrowserEndpoint(saved.id(), saved.browserRef()));
        assertThat(saved.status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("STARTING 저장이 마감까지 걸려 BROWSER_BUSY 가 나도 다시 읽어 RUNNING 이면 그 주소를 준다")
    void ensureRunningReadsAgainAfterBusySave() {
        TestClock clock = fixedClock();
        UserBrowserRepository racing = mock(UserBrowserRepository.class, delegatesTo(repository));
        AtomicBoolean raced = new AtomicBoolean(false);
        doAnswer(call -> {
            UserBrowser browser = call.getArgument(0);
            if (browser.status() == UserBrowserStatus.STARTING && raced.compareAndSet(false, true)) {
                runtime.plant("other-start", UserBrowserService.profileKey(101L), true);
                markStatus(101L, "RUNNING", "other-start");
                // 저장이 시작 제한 시간까지 걸린 뒤에도 다시 읽어야 한다. 실제 시계로는 부하에 따라 이 구간이 흔들린다
                clock.advance(Duration.ofMillis(100));
            }
            return repository.saveAndFlush(browser);
        })
            .when(racing)
            .saveAndFlush(any());
        UserBrowserService service = service(true, 2, racing, clock);
        Long id = service.create(101L).id();
        service.sleeper = pause -> {
        };

        BrowserEndpoint endpoint = service.ensureRunning(BrowserKeys.browser(101L));

        assertThat(raced).as("STARTING 저장이 겹쳤는지").isTrue();
        assertThat(endpoint).isEqualTo(new BrowserEndpoint(id, new BrowserRef("other-start")));
        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().browserRef().value()).isEqualTo("other-start");
        assertThat(runtime.containers()).containsOnlyKeys("other-start");
    }


    @Test
    @DisplayName("브라우저가 없는 사용자의 중계 요청 둘이 함께 와도 한 번만 만들어 이긴 쪽의 프로필 디렉터리를 지우지 않는다")
    void ensureRunningCreatesOnceForConcurrentRequests() throws Exception {
        UserBrowserService service = service(true, 2, repository, fixedClock());
        service.sleeper = pause -> awaitUntil(() -> repository
            .findByUserIdAndSeatNo(101L, 1)
            .map(browser -> browser.status() == UserBrowserStatus.RUNNING)
            .orElse(false));
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean firstEnsure = new AtomicBoolean(true);
        // 먼저 온 요청을 만들기 도중(프로필 디렉터리를 만들기 직전)에 세운다
        beforeEnsure = () -> {
            if (firstEnsure.compareAndSet(true, false)) {
                try {
                    release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                }
            }
        };
        FutureTask<BrowserEndpoint> first = new FutureTask<>(() -> service.ensureRunning(BrowserKeys.browser(101L)));
        FutureTask<BrowserEndpoint> second = new FutureTask<>(() -> service.ensureRunning(BrowserKeys.browser(101L)));
        new Thread(first).start();
        awaitUntil(() -> !firstEnsure.get());
        Thread secondThread = new Thread(second);
        secondThread.start();
        // 고친 뒤에는 두 번째 요청이 잠금에서 기다린다. 고치기 전에는 기다리지 않고 지우기까지 간다
        awaitUntil(() -> secondThread.getState() == Thread.State.WAITING || profileCalls.size() > 1);
        release.countDown();

        BrowserEndpoint firstEndpoint = first.get(10, TimeUnit.SECONDS);
        BrowserEndpoint secondEndpoint = second.get(10, TimeUnit.SECONDS);

        assertThat(secondEndpoint).isEqualTo(firstEndpoint);
        assertThat(profileCalls).as("프로필 저장소 호출 %s", profileCalls).containsOnlyOnce("delete");
        assertThat(profileDirs).containsExactly(UserBrowserService.profileKey(101L));
        assertThat(runtime.containers()).hasSize(1);
    }


    @Test
    @DisplayName("기능이 꺼져 있으면 중계가 켜 둘 수 없어 BROWSER_DISABLED 다")
    void ensureRunningRejectsWhenDisabled() {
        assertCode(() -> service(false, 2).ensureRunning(BrowserKeys.browser(101L)), ErrorCode.BROWSER_DISABLED);
        assertThat(repository.findByUserIdAndSeatNo(101L, 1)).isEmpty();
    }


    /** 조건이 참이 될 때까지 5초까지 기다린다. 넘으면 그대로 돌아가 뒤의 단언이 실패를 알린다. */
    private static void awaitUntil(BooleanSupplier condition) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            try {
                Thread.sleep(5);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }


    /** 다른 요청의 전이를 흉내 낸다. 버전을 올려 이 서비스가 쥔 줄이 낡게 한다. */
    private void markStatus(Long userId, String status, String containerId) {
        jdbc.update(
            "UPDATE user_browser SET status = ?, container_id = ?, version = version + 1 WHERE user_id = ?",
            status,
            containerId,
            userId);
    }


    @Test
    @DisplayName("켤 때 CDP 가 답하면 줄을 RUNNING 으로 열어 주기 전에 복원된 탭 정리를 한 번 부른다")
    void trimsRestoredTabsBeforeRunning() {
        UserBrowserService browsers = service(true, 2);
        browsers.create(101L);

        browsers.start(101L);

        assertThat(trimmed).containsExactly(UserBrowserStatus.STARTING);
        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("컨테이너를 켜기 전에 그 컨테이너의 열쇠를 넘기고, 준비가 확인되면 남은 열쇠 파일을 지운다")
    void handsKeyBeforeStartingContainer() {
        UserBrowserService service = service(true, 2);
        List<Boolean> runningWhenHanded = new ArrayList<>();
        link.onHand(containerId -> runningWhenHanded.add(runtime.containers().get(containerId).running()));
        service.create(101L);

        service.start(101L);

        UserBrowser row = repository.findByUserIdAndSeatNo(101L, 1).orElseThrow();
        assertThat(link.handed()).containsExactly(row.browserRef().value());
        assertThat(runningWhenHanded).as("열쇠를 넘길 때 컨테이너는 아직 켜지지 않았다").containsExactly(false);
        assertThat(link.trimmed()).containsExactly(row.browserRef().value());
        assertThat(link.dropped()).containsExactly(UserBrowserService.profileKey(101L));
        assertThat(row.controlledRef()).isEqualTo(row.browserRef());
    }


    @Test
    @DisplayName("열쇠 파일을 쓰지 못하면 컨테이너를 켜지 않고 지운 뒤 start_failed 로 둔다")
    void failsStartWhenKeyCannotBeHanded() {
        UserBrowserService service = service(true, 2);
        link.failHandingWith(new IllegalStateException("browser service directory is a link"));
        service.create(101L);

        assertCode(() -> service.start(101L), ErrorCode.BROWSER_START_FAILED);

        UserBrowser row = repository.findByUserIdAndSeatNo(101L, 1).orElseThrow();
        assertThat(row.status()).isEqualTo(UserBrowserStatus.FAILED);
        assertThat(row.lastError()).isEqualTo(BrowserFailureCode.START_FAILED);
        assertThat(runtime.containers()).isEmpty();
        assertThat(runtime.removed()).containsExactly("c1");
    }


    @Test
    @DisplayName("서비스의 동작이 모자라거나 닿지 못한 채 시간이 지나면 컨테이너와 열쇠 파일을 지우고 service_unready 로 둔다")
    void failsStartWithServiceUnreadyWhenServiceDoesNotMatch() {
        for (ServiceState state : List.of(ServiceState.MISMATCH, ServiceState.UNREACHABLE)) {
            jdbc.update("DELETE FROM user_browser");
            runtime.reset();
            UserBrowserService service = service(true, 2, repository, new ExpiringClock());
            link.answer(state);
            service.create(101L);

            assertCode(() -> service.start(101L), ErrorCode.BROWSER_START_FAILED);

            UserBrowser row = repository.findByUserIdAndSeatNo(101L, 1).orElseThrow();
            assertThat(row.status()).as("%s", state).isEqualTo(UserBrowserStatus.FAILED);
            assertThat(row.lastError()).as("%s", state).isEqualTo(BrowserFailureCode.SERVICE_UNREADY);
            assertThat(row.controlledRef()).as("%s", state).isNull();
            assertThat(runtime.containers()).as("%s", state).isEmpty();
            assertThat(link.dropped()).as("%s", state).contains(UserBrowserService.profileKey(101L));
            assertThat(link.trimmed()).as("%s: 준비되지 않은 브라우저의 탭을 정리하지 않는다", state).isEmpty();
        }
    }


    @Test
    @DisplayName("끄면 남은 열쇠 파일을 지운다")
    void dropsKeyWhenStopping() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        service.start(101L);
        link.dropped().clear();

        service.stop(101L);

        assertThat(link.dropped()).containsExactly(UserBrowserService.profileKey(101L));
    }


    @Test
    @DisplayName("켜진 줄은 열쇠를 넘긴 컨테이너 번호가 컨테이너 번호와 같고, 모든 줄 비우기는 그 번호만 비운다")
    void clearsServiceContainersOnAllRows() {
        UserBrowserService service = service(true, 2);
        service.create(101L);
        service.create(102L);
        service.start(101L);
        service.start(102L);
        assertThat(repository.findByUserIdAndSeatNo(101L, 1).orElseThrow().keyHanded()).isTrue();

        Integer cleared = new TransactionTemplate(transactions).execute(status -> repository.clearControlledRefs());

        assertThat(cleared).isEqualTo(2);
        for (Long userId : List.of(101L, 102L)) {
            UserBrowser row = repository.findByUserIdAndSeatNo(userId, 1).orElseThrow();
            assertThat(row.status()).isEqualTo(UserBrowserStatus.RUNNING);
            assertThat(row.browserRef()).isNotNull();
            assertThat(row.controlledRef()).isNull();
            assertThat(row.keyHanded()).isFalse();
        }
    }


    /** 그 그룹의 평가 전용 사용자를 만든다. 브라우저 줄은 사용자 번호로만 주인을 가리키므로 행만 있으면 된다. */
    private Long evaluationUser(Long groupId) {
        AppUser saved = users.save(AppUser.of("evaluation-" + UUID.randomUUID() + "@quality.invalid", "평가 사용자", groupId, UserRole.MEMBER));
        new TransactionTemplate(transactions).executeWithoutResult(status -> users.markEvaluation(saved.id(), Instant.now()));
        return saved.id();
    }


    private UserBrowserService service(boolean enabled, int maxRunning) {
        return service(enabled, maxRunning, repository);
    }


    private UserBrowserService service(boolean enabled, int maxRunning, UserBrowserRepository browsers) {
        return service(enabled, maxRunning, browsers, Clock.systemUTC());
    }


    private UserBrowserService service(boolean enabled, int maxRunning, UserBrowserRepository browsers, Clock clock) {
        BrowserProperties properties = new BrowserProperties(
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
            maxRunning,
            Duration.ofMinutes(10),
            Duration.ofMillis(100),
            Duration.ofMinutes(30),
            Duration.ofMinutes(30),
            null, Duration.ofSeconds(10), 4, null);
        FileBrowserProfileStore profiles = new NoopBrowserProfileStore() {
            @Override
            public void ensure(String profileKey) {
                beforeEnsure.run();
                profileCalls.add("ensure");
                profileDirs.add(profileKey);
            }


            @Override
            public void delete(String profileKey) {
                profileCalls.add("delete");
                profileDirs.remove(profileKey);
            }
        };
        link.onTrim(browser -> {
            String profileKey = runtime.containers().get(browser.value()).profileKey();
            browsers.findAll().stream().filter(row -> row.profileKey().equals(profileKey)).forEach(row -> trimmed.add(row.status()));
        });
        LiveProperties<BrowserProperties> settings = LiveProperties.fixed(BrowserProperties.class, properties);
        host = UserBrowserServiceTestFactory.host(runtime, profiles, link, settings, clock);
        return UserBrowserServiceTestFactory.create(
            browsers,
            host,
            settings,
            clock,
            new BrowserScreens(new FakeRemoteScreen(), new VirtualThreadBackgroundTasks(), new BrowserUsage(),
                new BrowserAgentTabs(), TestBrowserOwners.nobody(),
                () -> Duration.ofMinutes(30),
                Duration.ofSeconds(2)),
            BrowserHolds.login(),
            (userId, endpoint) -> {
            });
    }


    /** 시각을 한곳에 고정한다. 기다리는 루프가 실제 시계로 마감을 넘기지 않게 한다. */
    private static TestClock fixedClock() {
        TestClock clock = new TestClock();
        clock.set(Instant.parse("2026-01-01T00:00:00Z"));
        return clock;
    }


    /**
     * 시각을 읽을 때마다 시작 제한보다 멀리 옮긴다. 준비 기다리기가 실제 시간을 재지 않고 마감에 닿게 한다.
     */
    private static final class ExpiringClock extends Clock {

        private Instant now = Instant.parse("2026-01-01T00:00:00Z");


        @Override
        public Instant instant() {
            Instant current = now;
            now = current.plus(Duration.ofSeconds(1));
            return current;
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


    private static void assertCode(ThrowingCallable call, ErrorCode code) {
        assertThatThrownBy(call)
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }
}

package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.browser.application.dto.BrowserStopped;
import com.bifos.assistant.browser.domain.BrowserHolds;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.dto.HumanCard;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.domain.BrowserFailureCode;
import com.bifos.assistant.browser.domain.ServiceFailure;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.application.dto.ReachableBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.BrowserStrainedException;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.domain.ServiceState;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeBrowserRuntime;
import com.bifos.assistant.testsupport.NoopBrowserProfileStore;
import com.bifos.assistant.testsupport.FakeBrowserService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 켜짐으로 보이지만 CDP 에 닿지 못하는 브라우저를 끄고 다시 켜는 것을 실제 DB 와 대역 proxy 로 본다. 규칙은
 * {@code docs/features/browser/user-browser/flow.md} 의 「응답하지 않는 브라우저 되살리기」 다.
 */
@BackendIntegrationTest
class UserBrowserRevivalTest {

    private static final long USER = 101L;

    @Autowired
    UserBrowserRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    private FakeBrowserRuntime runtime;
    /** 이 컨테이너가 표에 있는 동안 CDP 확인이 답하지 않는다. 대역 proxy 는 모든 컨테이너에 같은 주소를 주므로 컨테이너로 가린다. */
    private final Set<String> refusing = ConcurrentHashMap.newKeySet();
    /** CDP 확인을 부른 횟수다. */
    private final AtomicInteger probes = new AtomicInteger();
    private volatile Predicate<BrowserRef> probe;
    /** 되살리기가 묻는 브라우저 서비스다. 기본은 서비스가 살아 있고 {@link #probe} 가 Chromium 이 답하는지를 정한다. */
    private FakeBrowserService link;
    private UserBrowserService service;
    private UserBrowserRevival revival;
    private BrowserLoginHold loginHold;
    /** 끄기가 먼저 닫는 화면이다. 끄는 도중을 붙잡으려고 대역을 쓴다. */
    private BrowserScreens screens;
    /** 되살리기 상한이 보는 시각이다. 검사가 옮긴다. */
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-08T00:00:00Z"));
    private Clock clock;

    private BrowserHumanCharge charge;


    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM user_browser");
        runtime = new FakeBrowserRuntime();
        refusing.clear();
        probes.set(0);
        probe = address -> runtime.containers().keySet().stream().noneMatch(refusing::contains);
        loginHold = BrowserHolds.login();
        screens = mock(BrowserScreens.class);
        clock = new Clock() {
            @Override
            public ZoneId getZone() {
                return ZoneOffset.UTC;
            }


            @Override
            public Clock withZone(ZoneId zone) {
                return this;
            }


            @Override
            public Instant instant() {
                return now.get();
            }
        };
        charge = TestBrowserOwners.noCharge();
        service = service();
        link = FakeBrowserService.chromium(address -> {
            probes.incrementAndGet();
            return probe.test(address);
        });
        revival = new UserBrowserRevival(
            service, repository, runtime, link, loginHold, charge, clock, (userId, since) -> false,
            UserBrowserServiceTestFactory.noVersionCheck(runtime, link));
        // 다시 확인하기 전에 쉬지 않는다
        revival.pause = pause -> {
        };
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM user_browser");
    }


    @Test
    @DisplayName("켜진 브라우저의 CDP 가 답하면 다시 켜지 않고 그 브라우저를 그대로 준다")
    void keepsReachableBrowser() {
        service.create(USER);
        service.start(USER);

        ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

        assertThat(reached.restarted()).isFalse();
        assertThat(probes.get()).as("되살리기가 CDP 를 확인한 횟수").isEqualTo(1);
        assertThat(runtime.containers()).containsOnlyKeys("c1");
        assertThat(runtime.removed()).isEmpty();
    }


    @Test
    @DisplayName("켜진 브라우저의 CDP 가 접속을 거절하면 끄고 다시 켜서 새 컨테이너를 쓰고 다시 켰다고 알린다")
    void restartsWhenCdpRefuses() {
        service.create(USER);
        service.start(USER);
        refusing.add("c1");

        ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c2");
        assertThat(runtime.removed()).contains("c1");
        assertThat(repository.findByUserId(USER).orElseThrow())
            .satisfies(browser -> assertThat(browser.status()).isEqualTo(UserBrowserStatus.RUNNING))
            .satisfies(browser -> assertThat(browser.browserRef().value()).isEqualTo("c2"))
            .satisfies(browser -> assertThat(browser.id()).isEqualTo(reached.endpoint().browserId()));
    }


    @Test
    @DisplayName("서비스에 닿지 못하는 것만으로는 브라우저를 끄지 않고 지금 브라우저를 그대로 준다")
    void keepsBrowserWhenServiceIsUnreachable() {
        service.create(USER);
        service.start(USER);
        link.answer(ServiceState.UNREACHABLE);

        ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

        assertThat(reached.restarted()).isFalse();
        assertThat(link.stateCalls()).as("닿지 못하면 다시 확인하지 않는다").isEqualTo(1);
        assertThat(runtime.containers()).containsOnlyKeys("c1");
        assertThat(runtime.removed()).isEmpty();
        assertThat(repository.findByUserId(USER).orElseThrow().status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("Chromium 이 답하지 않다가 다시 확인할 때 서비스에 닿지 못하면 끄지 않는다")
    void keepsBrowserWhenRecheckIsUnreachable() {
        service.create(USER);
        service.start(USER);
        AtomicInteger calls = new AtomicInteger();
        link.answer(address -> calls.getAndIncrement() == 0 ? ServiceState.CHROMIUM_DOWN : ServiceState.UNREACHABLE);

        ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

        assertThat(reached.restarted()).isFalse();
        assertThat(runtime.removed()).isEmpty();
    }


    @Test
    @DisplayName("줄은 켜져 있지만 컨테이너의 CDP 주소를 얻지 못하면 켜기 실패로 끝내지 않고 끄고 다시 켠다")
    void restartsWhenCdpAddressIsMissing() {
        service.create(USER);
        service.start(USER);
        // 대역 proxy 가 그 컨테이너를 모르면 주소가 비어 있다. 줄은 RUNNING 그대로다
        runtime.containers().remove("c1");

        ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c2");
        assertThat(repository.findByUserId(USER).orElseThrow().browserRef().value()).isEqualTo("c2");
    }


    @Test
    @DisplayName("짧은 시간에 두 번 되살린 브라우저가 또 응답하지 않으면 끄지 않고 자원 부족으로 멈춘다")
    void refusesThirdRevivalWithinWindow() {
        service.create(USER);
        service.start(USER);
        refusing.add("c1");
        assertThat(revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();
        now.set(now.get().plus(Duration.ofMinutes(2)));
        refusing.add("c2");
        assertThat(revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();
        now.set(now.get().plus(Duration.ofMinutes(2)));
        refusing.add("c3");

        assertThatThrownBy(() -> revival.ensureReachable(BrowserKeys.browser(USER))).isInstanceOf(BrowserStrainedException.class);

        assertThat(runtime.containers()).containsOnlyKeys("c3");
        assertThat(repository.findByUserId(USER).orElseThrow().status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("방금 되살린 브라우저가 1분 안에 또 응답하지 않으면 바로 다시 켜지 않고 자원 부족으로 멈춘다")
    void refusesRevivalTooSoon() {
        service.create(USER);
        service.start(USER);
        refusing.add("c1");
        assertThat(revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();
        now.set(now.get().plusSeconds(20));
        refusing.add("c2");

        assertThatThrownBy(() -> revival.ensureReachable(BrowserKeys.browser(USER))).isInstanceOf(BrowserStrainedException.class);

        assertThat(runtime.containers()).containsOnlyKeys("c2");
    }


    @Test
    @DisplayName("첫 끄기가 버전 충돌로 실패해 다시 끄면 방금 실패한 시도에 막히지 않고 되살리며 상한에는 한 번만 센다")
    void retriesStopWithoutSelfRefusal() {
        service.create(USER);
        service.start(USER);
        refusing.add("c1");
        AtomicBoolean bumped = new AtomicBoolean();
        // 첫 끄기가 화면을 닫는 사이 다른 전이가 줄의 버전을 올린 것처럼 만든다. 끄기의 저장이 BROWSER_BUSY 로 실패한다
        doAnswer(invocation -> {
            if (bumped.compareAndSet(false, true)) {
                jdbc.update("UPDATE user_browser SET version = version + 1 WHERE user_id = ?", USER);
            }
            return null;
        }).when(screens).close(anyLong());

        ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

        assertThat(bumped).as("첫 끄기가 버전 충돌을 만났다").isTrue();
        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c2");
        // 실패한 시도를 세지 않았으면 2분 뒤 되살리기는 1분 간격과 상한(10분 안 2번)에 걸리지 않는다
        now.set(now.get().plus(Duration.ofMinutes(2)));
        refusing.add("c2");
        assertThat(revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c3");
    }


    @Test
    @DisplayName("다시 켜기가 실패하면 켜기 실패 오류를 그대로 던지고 줄은 FAILED 로 남는다")
    void throwsStartFailureWhenRestartFails() {
        service.create(USER);
        service.start(USER);
        refusing.add("c1");
        runtime.failingActions().add("create");

        assertThatThrownBy(() -> revival.ensureReachable(BrowserKeys.browser(USER)))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_START_FAILED));
        assertThat(repository.findByUserId(USER).orElseThrow().status()).isEqualTo(UserBrowserStatus.FAILED);
        assertThat(runtime.containers()).doesNotContainKey("c1");
    }


    @Test
    @DisplayName("CDP 확인이 한 번만 실패하고 다시 확인할 때 답하면 끄지 않고 그 브라우저를 그대로 쓴다")
    void keepsBrowserAfterOneFailedProbe() {
        service.create(USER);
        service.start(USER);
        AtomicInteger calls = new AtomicInteger();
        probe = address -> calls.incrementAndGet() > 1;

        ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

        assertThat(reached.restarted()).isFalse();
        assertThat(probes.get()).as("처음 확인과 다시 확인").isEqualTo(2);
        assertThat(runtime.containers()).containsOnlyKeys("c1");
        assertThat(runtime.removed()).isEmpty();
    }


    @Test
    @DisplayName("CDP 를 확인하는 사이 넘기기 카드가 열리면 버전이 그대로여도 끄지 않는다")
    void leavesBrowserTakenOverDuringProbe() {
        service.create(USER);
        service.start(USER);
        AtomicInteger calls = new AtomicInteger();
        // 다시 확인하는 동안 넘기기 카드가 열린다. 카드는 브라우저 줄의 버전을 올리지 않는다
        probe = address -> {
            if (calls.incrementAndGet() == 2) {
                when(charge.cached(USER)).thenReturn(new HumanCharge(true, false, null, null, Set.of(new HumanCard("turn:1", 99L))));
            }
            return false;
        };

        assertThatThrownBy(() -> revival.ensureReachable(BrowserKeys.browser(USER))).isInstanceOf(ApiException.class);
        assertThat(runtime.containers()).containsOnlyKeys("c1");
        assertThat(runtime.removed()).isEmpty();
        assertThat(repository.findByUserId(USER).orElseThrow())
            .satisfies(browser -> assertThat(browser.status()).isEqualTo(UserBrowserStatus.RUNNING));
    }


    @Test
    @DisplayName("되살리기가 끄는 동안 넘겨받기가 쓰는 사용자 잠금을 쥐고 있어 사람이 그 사이에 넘겨받지 못한다")
    void holdsUserLockWhileStopping() {
        service.create(USER);
        service.start(USER);
        refusing.add("c1");
        AtomicBoolean entered = new AtomicBoolean();
        AtomicBoolean checked = new AtomicBoolean();
        // 끄기가 화면을 닫는 순간 다른 스레드가 같은 사용자 잠금을 잡으려 한다. 끄기가 끝나기 전에는 잡지 못해야 한다
        doAnswer(invocation -> {
            if (checked.compareAndSet(false, true)) {
                Thread other = new Thread(() -> loginHold.exclusive(USER, () -> {
                    entered.set(true);
                    return null;
                }));
                other.start();
                other.join(200);
                assertThat(entered).as("끄는 동안 다른 스레드가 사용자 잠금에 들어갔다").isFalse();
            }
            return null;
        }).when(screens).close(anyLong());

        ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

        assertThat(checked).as("끄기가 화면을 닫았다").isTrue();
        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c2");
    }


    @Test
    @DisplayName("Control Plane 이 로그인 칸을 채우는 중이면 CDP 가 답하지 않아도 끄지 않는다")
    void leavesBrowserDuringLoginFill() {
        service.create(USER);
        service.start(USER);
        refusing.add("c1");
        Long browserId = repository.findByUserId(USER).orElseThrow().id();

        try (BrowserUsageHandle ignored = loginHold.hold(BrowserKeys.browser(USER), browserId)) {
            ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

            assertThat(reached.restarted()).isFalse();
        }
        assertThat(runtime.containers()).containsOnlyKeys("c1");
        assertThat(runtime.removed()).isEmpty();
    }


    @Test
    @DisplayName("사람이 쥔 브라우저는 CDP 가 답하지 않아도 끄지 않는다")
    void leavesHumanHeldBrowser() {
        service.create(USER);
        service.start(USER);
        when(charge.cached(USER)).thenReturn(new HumanCharge(true, false, null, null, Set.of(new HumanCard("turn:1", 99L))));
        refusing.add("c1");

        ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

        assertThat(reached.restarted()).isFalse();
        assertThat(runtime.containers()).containsOnlyKeys("c1");
    }


    @Test
    @DisplayName("같은 죽은 브라우저를 본 도구 호출 둘이 함께 와도 한 번만 끄고 새 컨테이너도 하나만 켜며 둘 다 다시 켰다고 알린다")
    void restartsOnceForConcurrentCalls() throws Exception {
        service.create(USER);
        service.start(USER);
        refusing.add("c1");
        CyclicBarrier bothProbed = new CyclicBarrier(2);
        // 두 호출이 모두 죽은 c1 을 두 번 확인한 뒤에야 되살리기를 시작하게 세운다
        probe = address -> {
            if (runtime.containers().containsKey("c1")) {
                await(bothProbed);
                return false;
            }
            return true;
        };
        FutureTask<ReachableBrowser> first = new FutureTask<>(() -> revival.ensureReachable(BrowserKeys.browser(USER)));
        FutureTask<ReachableBrowser> second = new FutureTask<>(() -> revival.ensureReachable(BrowserKeys.browser(USER)));
        new Thread(first).start();
        new Thread(second).start();

        ReachableBrowser one = first.get(10, TimeUnit.SECONDS);
        ReachableBrowser two = second.get(10, TimeUnit.SECONDS);

        assertThat(one.restarted()).isTrue();
        assertThat(two.restarted()).isTrue();
        assertThat(one.endpoint()).isEqualTo(two.endpoint());
        assertThat(runtime.containers()).as("새 컨테이너는 하나다").containsOnlyKeys("c2");
        assertThat(runtime.removed()).as("지운 컨테이너 %s", runtime.removed()).containsOnlyOnce("c1");
        assertThat(repository.findByUserId(USER).orElseThrow().browserRef().value()).isEqualTo("c2");
    }


    @Test
    @DisplayName("서비스가 죽어 끝난 브라우저는 줄을 FAILED 로 저장한 뒤에 주인 변경을, 컨테이너까지 지운 뒤에 켤 자리가 났다고 알린다")
    void tellsOwnerChangeAfterSavingFailure() {
        service.create(USER);
        service.start(USER);
        runtime.exit("c1", 76);
        List<Object> seen = new ArrayList<>();
        ReflectionTestUtils.setField(service, "events", (ApplicationEventPublisher)event -> {
            seen.add(event);
            seen.add(repository.findByUserId(USER).orElseThrow().status());
            seen.add(runtime.removed().contains("c1") ? "지웠다" : "남았다");
        });

        revival.serviceFailed(repository.findByUserId(USER).orElseThrow());

        assertThat(seen).containsExactly(new BrowserOwnerChanged(USER), UserBrowserStatus.FAILED, "남았다",
            new BrowserStopped(), UserBrowserStatus.FAILED, "지웠다");
    }


    @Test
    @DisplayName("브라우저의 컨테이너를 지우거나 끄지 못했으면 켤 자리가 났다고 알리지 않고, 다시 꺼서 지운 뒤에 알린다")
    void unremovedContainerIsNotRoom() {
        service.create(USER);
        service.start(USER);
        runtime.exit("c1", 76);
        List<Object> seen = new ArrayList<>();
        ReflectionTestUtils.setField(service, "events", (ApplicationEventPublisher)seen::add);
        runtime.failingActions().add("remove");

        assertThat(revival.serviceFailed(repository.findByUserId(USER).orElseThrow())).isEqualTo(ServiceFailure.HANDLED);
        assertThat(seen).as("죽은 컨테이너를 지우지 못했다").doesNotContain(new BrowserStopped());

        runtime.failingActions().clear();
        service.start(USER);
        runtime.failingActions().add("remove");
        assertThatThrownBy(() -> service.stop(USER)).isInstanceOf(ApiException.class);
        assertThat(seen).as("끄다가 지우지 못했다").doesNotContain(new BrowserStopped());

        runtime.failingActions().clear();
        service.stop(USER);
        assertThat(seen).as("다시 꺼서 지웠다").containsOnlyOnce(new BrowserStopped());
    }


    @Test
    @DisplayName("켤 자리가 났다고 알리지 못해도 죽은 브라우저의 컨테이너는 지우고, 끄기도 끝까지 마친다")
    void failedNoticeDoesNotStopCleaning() {
        service.create(USER);
        service.start(USER);
        runtime.exit("c1", 76);
        ReflectionTestUtils.setField(service, "events", (ApplicationEventPublisher)event -> {
            throw new IllegalStateException("듣는 쪽이 실패했다");
        });

        assertThat(revival.serviceFailed(repository.findByUserId(USER).orElseThrow())).isEqualTo(ServiceFailure.HANDLED);
        assertThat(runtime.removed()).contains("c1");

        service.start(USER);
        service.stop(USER);
        assertThat(repository.findByUserId(USER).orElseThrow().status()).isEqualTo(UserBrowserStatus.STOPPED);
        assertThat(runtime.containers()).isEmpty();
    }


    @Test
    @DisplayName("서비스가 거듭 죽어 종료 코드 76 으로 끝난 브라우저는 줄을 FAILED, service_failed 로 두고 같은 호출이 다시 켜서 다시 켰다고 알린다")
    void restartsBrowserWhoseServiceFailed() {
        service.create(USER);
        service.start(USER);
        runtime.exit("c1", 76);

        assertThat(revival.serviceFailed(repository.findByUserId(USER).orElseThrow())).isEqualTo(ServiceFailure.HANDLED);
        assertThat(repository.findByUserId(USER).orElseThrow())
            .satisfies(browser -> assertThat(browser.status()).isEqualTo(UserBrowserStatus.FAILED))
            .satisfies(browser -> assertThat(browser.lastError()).isEqualTo(BrowserFailureCode.SERVICE_FAILED));
        assertThat(runtime.removed()).contains("c1");

        ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c2");
        assertThat(repository.findByUserId(USER).orElseThrow().status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("같은 종료 코드 76 을 읽은 다른 호출이 먼저 고치고 새로 켰으면 늦은 호출은 새 브라우저의 화면을 닫지 않고 줄도 그대로 둔다")
    void lateServiceFailureLeavesNewBrowserAlone() {
        service.create(USER);
        service.start(USER);
        runtime.exit("c1", 76);
        UserBrowser stale = repository.findByUserId(USER).orElseThrow();
        // 다른 호출이 먼저 고치고 새 브라우저를 켰다
        revival.ensureReachable(BrowserKeys.browser(USER));
        clearInvocations(screens);
        // 늦은 호출은 옛 컨테이너의 종료 코드를 이미 읽은 것으로 둔다
        runtime.plant("c1", UserBrowserService.profileKey(USER), false);
        runtime.exit("c1", 76);

        assertThat(revival.serviceFailed(stale)).isEqualTo(ServiceFailure.CONFLICT);

        assertThat(repository.findByUserId(USER).orElseThrow())
            .satisfies(browser -> assertThat(browser.status()).isEqualTo(UserBrowserStatus.RUNNING))
            .satisfies(browser -> assertThat(browser.browserRef().value()).isEqualTo("c2"));
        // 화면과 사람 잠금은 브라우저 번호로 치우므로, 늦은 호출이 치우면 새 브라우저의 것이 사라진다
        verify(screens, never()).close(anyLong());
        assertThat(runtime.containers()).containsKey("c2");
    }


    @Test
    @DisplayName("사람이 쥔 브라우저도 종료 코드 76 으로 끝났으면 도구 호출이 줄을 고치고 다시 켠다")
    void restartsHumanHeldBrowserWhoseServiceFailed() {
        service.create(USER);
        service.start(USER);
        when(charge.cached(USER)).thenReturn(new HumanCharge(true, false, null, null, Set.of(new HumanCard("turn:1", 99L))));
        runtime.exit("c1", 76);

        ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c2");
        assertThat(runtime.removed()).contains("c1");
    }


    @Test
    @DisplayName("종료 코드 76 으로 두 번 끝난 뒤의 도구 호출은 켜지 않고 자원 부족으로 멈추며, 사람이 켜는 것은 통한다")
    void refusesRestartAfterTwoServiceFailures() {
        service.create(USER);
        service.start(USER);
        runtime.exit("c1", 76);
        assertThat(revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();
        runtime.exit("c2", 76);

        assertThatThrownBy(() -> revival.ensureReachable(BrowserKeys.browser(USER))).isInstanceOf(BrowserStrainedException.class);
        assertThatThrownBy(() -> revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION)).isInstanceOf(BrowserStrainedException.class);

        assertThat(runtime.containers()).as("상한에 걸리면 켜지 않는다").isEmpty();
        assertThat(repository.findByUserId(USER).orElseThrow().lastError()).isEqualTo(BrowserFailureCode.SERVICE_FAILED);
        service.start(USER);
        assertThat(repository.findByUserId(USER).orElseThrow().status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("다른 종료 코드로 끝난 브라우저는 service_failed 로 두지 않고 지금 되살리기대로 끄고 다시 켠다")
    void revivesBrowserExitedWithOtherCode() {
        service.create(USER);
        service.start(USER);
        runtime.exit("c1", 1);

        assertThat(revival.serviceFailed(repository.findByUserId(USER).orElseThrow())).isEqualTo(ServiceFailure.NOT_SERVICE);
        ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c2");
        assertThat(repository.findByUserId(USER).orElseThrow().lastError()).isNull();
    }


    @Test
    @DisplayName("상태 맞추기가 먼저 service_failed 로 둔 줄을 자동 진입점이 다시 켜도 다시 켰다고 알린다")
    void reportsRestartOfRowFailedBySweeper() {
        service.create(USER);
        service.start(USER);
        runtime.exit("c1", 76);
        revival.serviceFailed(repository.findByUserId(USER).orElseThrow());

        ReachableBrowser reached = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);

        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c2");
    }


    private UserBrowserService service() {
        BrowserProperties properties = new BrowserProperties(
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
            2,
            Duration.ofMinutes(10),
            Duration.ofSeconds(5),
            Duration.ofMinutes(30),
            Duration.ofMinutes(30),
            null, Duration.ofSeconds(10), 4, null);
        BrowserProfileStore profiles = new NoopBrowserProfileStore() {
            @Override
            public void ensure(String profileKey) {
                // 디렉터리를 만들지 않는다
            }


            @Override
            public void delete(String profileKey) {
                // 디렉터리를 지우지 않는다
            }
        };
        UserBrowserService built = UserBrowserServiceTestFactory.create(
            repository,
            runtime,
            profiles,
            address -> probe.test(address),
            LiveProperties.fixed(BrowserProperties.class, properties),
            Clock.systemUTC(),
            screens,
            loginHold,
            (userId, endpoint) -> {
            });
        // 다른 호출의 켜기를 기다릴 때 짧게 쉰다
        built.sleeper = pause -> sleep(Duration.ofMillis(10));
        return built;
    }


    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (BrokenBarrierException | TimeoutException ex) {
            // 한쪽이 먼저 지나가면 그대로 이어 간다. 뒤의 단언이 결과를 본다
        }
    }


    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}

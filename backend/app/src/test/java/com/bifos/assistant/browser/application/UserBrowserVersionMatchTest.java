package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserHolds;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.dto.HumanCard;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.domain.BrowserFailureCode;
import com.bifos.assistant.browser.service.application.BrowserImageVersions;
import com.bifos.assistant.browser.application.dto.ReachableBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.application.port.BrowserWaitDemand;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.ServiceState;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeBrowserRuntime;
import com.bifos.assistant.testsupport.FakeBrowserService;
import com.bifos.assistant.testsupport.NoopBrowserProfileStore;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * 켜진 브라우저를 쓰려는 자리의 진입점이 열쇠를 받지 못했거나 동작이 모자란 브라우저를 껐다 켜는 것을 실제 DB 와 대역 서비스로 본다. 규칙은
 * {@code docs/features/browser/browser-service/design.md} 의 「버전 맞추기」 다.
 */
@BackendIntegrationTest
class UserBrowserVersionMatchTest {

    private static final long USER = 101L;
    private static final String IMAGE = "example/browser:test";
    private static final String COMMIT = "a".repeat(40);
    private static final Set<BrowserUse> BOTH = EnumSet.of(BrowserUse.AUTOMATION, BrowserUse.HUMAN_SCREEN);

    @Autowired
    UserBrowserRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    private FakeBrowserRuntime runtime;
    /** 이 컨테이너가 표에 있는 동안 서비스가 동작이 모자라다고 답한다. 대역 proxy 는 모든 컨테이너에 같은 주소를 준다. */
    private final Set<String> lacking = ConcurrentHashMap.newKeySet();
    /** 이 컨테이너가 표에 있는 동안 서비스가 Chromium 이 답하지 않는다고 답한다. */
    private final Set<String> down = ConcurrentHashMap.newKeySet();
    private FakeBrowserService link;
    private BrowserLoginHold loginHold;
    private BrowserHumanCharge charge;
    /** 넘기기 카드가 열려 있는가. */
    private final AtomicBoolean handoff = new AtomicBoolean();
    private UserBrowserService service;
    private UserBrowserRevival revival;
    /** 설정의 기대 commit 이다. 비어 있으면 태그와 commit 을 비교하지 않는다. */
    private String expectedCommit;
    /** 컨테이너마다 서비스가 알리는 commit 이다. */
    private final Map<String, String> commits = new ConcurrentHashMap<>();
    private BrowserImageVersions images;


    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM user_browser");
        runtime = new FakeBrowserRuntime();
        lacking.clear();
        down.clear();
        handoff.set(false);
        expectedCommit = null;
        commits.clear();
        runtime.nextImage(IMAGE);
        link = FakeBrowserService.states(address -> {
            Set<String> live = Set.copyOf(runtime.containers().keySet());
            if (live.stream().anyMatch(lacking::contains)) {
                return ServiceState.MISMATCH;
            }
            if (live.stream().anyMatch(down::contains)) {
                return ServiceState.CHROMIUM_DOWN;
            }
            // 대역 proxy 는 모든 컨테이너에 같은 주소를 주므로, 기대 commit 과 다른 commit 을 알리는 컨테이너가 하나라도 있으면 옛 버전으로 답한다
            boolean stale = expectedCommit != null && live.stream().anyMatch(id -> !expectedCommit.equals(commits.getOrDefault(id, expectedCommit)));
            return stale ? ServiceState.STALE : ServiceState.READY;
        });
        loginHold = BrowserHolds.login();
        charge = TestBrowserOwners.noCharge();
        service = service(Duration.ofSeconds(5));
        revival = revival(service);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM user_browser");
    }


    @Test
    @DisplayName("열쇠를 넘긴 컨테이너 칸이 비어 있으면 서비스에 묻지 않고 껐다 켜며 다시 켰다고 알린다")
    void restartsBrowserWithoutKey() {
        start();
        jdbc.update("UPDATE user_browser SET service_container_id = NULL WHERE user_id = ?", USER);
        int asked = link.stateCalls();

        ReachableBrowser reached = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);

        assertThat(reached.restarted()).isTrue();
        assertThat(link.stateCalls() - asked).as("새 컨테이너를 켤 때의 준비 확인만 부른다").isEqualTo(1);
        assertThat(runtime.containers()).containsOnlyKeys("c2");
        assertThat(runtime.removed()).containsOnlyOnce("c1");
        assertThat(row().keyHanded()).as("새 컨테이너는 열쇠를 받았다").isTrue();
    }


    @Test
    @DisplayName("열쇠를 넘긴 컨테이너 칸이 지금 컨테이너와 다르면 껐다 켠다")
    void restartsBrowserWithOtherContainersKey() {
        start();
        jdbc.update("UPDATE user_browser SET service_container_id = 'other' WHERE user_id = ?", USER);

        ReachableBrowser reached = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);

        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c2");
    }


    @Test
    @DisplayName("열쇠를 받고 준비된 브라우저는 껐다 켜지 않고 그대로 준다")
    void keepsMatchingBrowser() {
        start();

        ReachableBrowser reached = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);

        assertThat(reached.restarted()).isFalse();
        assertThat(runtime.containers()).containsOnlyKeys("c1");
        assertThat(runtime.removed()).isEmpty();
    }


    @Test
    @DisplayName("서명이 확인된 준비 응답의 동작이 모자라면 껐다 켠다")
    void restartsWhenOperationsAreMissing() {
        start();
        lacking.add("c1");

        ReachableBrowser reached = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);

        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c2");
    }


    @Test
    @DisplayName("서비스에 닿지 못하는 것은 버전이 맞지 않는 것으로 보지 않아 끄지 않는다")
    void keepsBrowserWhenServiceIsUnreachable() {
        start();
        link.answer(ServiceState.UNREACHABLE);

        ReachableBrowser reached = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);

        assertThat(reached.restarted()).isFalse();
        assertThat(runtime.containers()).containsOnlyKeys("c1");
        assertThat(row().status()).isEqualTo(UserBrowserStatus.RUNNING);
    }


    @Test
    @DisplayName("사람이 쥔 브라우저는 버전이 맞지 않아도 자동이 끄지 않는다")
    void defersWhileHumanHolds() {
        start();
        when(charge.cached(USER)).thenReturn(new HumanCharge(true, false, null, null, Set.of(new HumanCard("turn:1", 99L))));
        lacking.add("c1");

        ReachableBrowser reached = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);

        assertThat(reached.restarted()).isFalse();
        assertThat(runtime.containers()).containsOnlyKeys("c1");
    }


    @Test
    @DisplayName("로그인 칸을 채우는 중인 브라우저는 버전이 맞지 않아도 끄지 않는다")
    void defersWhileLoginIsFilling() {
        Long browserId = start();
        lacking.add("c1");

        try (BrowserUsageHandle ignored = loginHold.hold(BrowserKeys.browser(USER), browserId)) {
            assertThat(revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION).restarted()).isFalse();
        }

        assertThat(runtime.containers()).containsOnlyKeys("c1");
    }


    @Test
    @DisplayName("넘기기 카드가 열려 있는 브라우저는 버전이 맞지 않아도 자동이 끄지 않고, 카드가 닫히면 껐다 켠다")
    void defersWhileHandoffIsOpen() {
        start();
        lacking.add("c1");
        handoff.set(true);

        assertThat(revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION).restarted()).isFalse();
        assertThat(runtime.containers()).containsOnlyKeys("c1");

        handoff.set(false);
        assertThat(revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION).restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c2");
    }


    @Test
    @DisplayName("화면을 열 때 서비스가 잠시 응답하지 않으면 버전 교체로 브라우저를 끄지 않는다")
    void keepsContainerOnScreenOutage() {
        link.using(BOTH);
        start();
        link.answer(ServiceState.UNREACHABLE);
        assertThat(revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.HUMAN_SCREEN).restarted()).isFalse();
        assertThat(runtime.containers()).containsOnlyKeys("c1");
    }


    @Test
    @DisplayName("사람의 화면 열기가 서비스 동작을 쓰게 되면 카드가 열려 있어도 껐다 켠다")
    void humanScreenRestartsWhileCardIsOpen() {
        link.using(BOTH);
        start();
        when(charge.cached(USER)).thenReturn(new HumanCharge(true, false, null, null, Set.of(new HumanCard("turn:1", 99L))));
        handoff.set(true);
        lacking.add("c1");

        ReachableBrowser reached = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.HUMAN_SCREEN);

        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c2");
    }


    @Test
    @DisplayName("사람의 화면 열기도 로그인 칸을 채우는 중에는 껐다 켜지 않는다")
    void humanScreenDefersWhileLoginIsFilling() {
        link.using(BOTH);
        Long browserId = start();
        lacking.add("c1");

        try (BrowserUsageHandle ignored = loginHold.hold(BrowserKeys.browser(USER), browserId)) {
            assertThatThrownBy(() -> revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.HUMAN_SCREEN))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_START_FAILED));
        }

        assertThat(runtime.containers()).containsOnlyKeys("c1");
    }


    @Test
    @DisplayName("버전 때문에 연달아 세 번 껐다 켜도 자원 부족으로 멈추지 않는다")
    void versionRestartsAreNotCountedAsRevivals() {
        start();

        for (int round = 1; round <= 3; round++) {
            lacking.add("c" + round);
            assertThat(revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION).restarted()).as("%d 번째 껐다 켜기", round).isTrue();
        }

        assertThat(runtime.containers()).containsOnlyKeys("c4");
        // 되살리기로 적지 않았으므로 바로 뒤의 되살리기도 상한에 걸리지 않는다
        down.add("c4");
        assertThat(revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();
    }


    @Test
    @DisplayName("되살리기 상한에 걸려 있어도 버전 때문에 껐다 켜기는 한다")
    void versionRestartIgnoresRevivalLimit() {
        start();
        down.add("c1");
        assertThat(revival.ensureReachable(BrowserKeys.browser(USER)).restarted()).isTrue();
        // 방금 되살렸으므로 되살리기는 1분 동안 거절된다
        lacking.add("c2");

        ReachableBrowser reached = revival.ensureReachable(BrowserKeys.browser(USER));

        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c3");
    }


    @Test
    @DisplayName("새로 켠 브라우저도 맞지 않으면 BROWSER_START_FAILED 이고 줄의 까닭이 service_unready 이며 다시 끄고 켜지 않는다")
    void failsWhenNewBrowserStillMismatches() {
        start();
        UserBrowserRevival quick = revival(service(Duration.ofMillis(300)));
        link.answer(ServiceState.MISMATCH);

        assertThatThrownBy(() -> quick.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_START_FAILED));

        UserBrowser failed = row();
        assertThat(failed.status()).isEqualTo(UserBrowserStatus.FAILED);
        assertThat(failed.lastError()).isEqualTo(BrowserFailureCode.SERVICE_UNREADY);
        assertThat(link.handed()).as("열쇠를 넘긴 컨테이너는 처음 것과 다시 켠 것 둘뿐이다").containsExactly("c1", "c2");
    }


    @Test
    @DisplayName("옛 주소를 얻은 직후 다른 호출이 재시작을 마치면 두 호출 모두 새 컨테이너를 쓴다")
    void restartsOnceForConcurrentCalls() throws Exception {
        assertConcurrentRestart(true);
    }


    @Test
    @DisplayName("주소를 얻기 전에 다른 호출이 옛 컨테이너를 지우면 새 컨테이너에서 주소를 얻는다")
    void retriesWhenContainerDisappearsBeforeAddressLookup() throws Exception {
        assertConcurrentRestart(false);
    }


    @Test
    @DisplayName("준비 응답을 기다리는 동안 다른 호출이 재시작하면 옛 응답과 주소를 버린다")
    void discardsResponseAfterConcurrentRestart() {
        start();
        lacking.add("c1");
        // 먼저 만든 진입점은 기존 대역으로 재시작하고, 새 진입점에는 그 뒤에야 옛 준비 응답이 도착한다.
        link = FakeBrowserService.states(address -> {
            revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);
            return ServiceState.READY;
        });

        ReachableBrowser reached = revival(service).ensureReachable(BrowserKeys.browser(USER));

        assertThat(reached.endpoint().browser().value()).isEqualTo("c2");
        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.removed()).containsExactly("c1");
    }


    private void assertConcurrentRestart(boolean addressAlreadyRead) throws Exception {
        BrowserRef firstBrowser = new BrowserRef("c1");
        start();
        lacking.add("c1");
        CountDownLatch lookup = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        BrowserRuntime delayed = mock(BrowserRuntime.class, delegatesTo(runtime));
        doAnswer(call -> {
            boolean located = addressAlreadyRead && runtime.locate(firstBrowser);
            lookup.countDown();
            assertThat(resume.await(10, TimeUnit.SECONDS)).isTrue();
            return addressAlreadyRead ? located : runtime.locate(firstBrowser);
        }).when(delayed).locate(firstBrowser);
        UserBrowserRevival slow = revival(service(Duration.ofSeconds(5), delayed));
        FutureTask<ReachableBrowser> first = new FutureTask<>(() -> slow.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION));
        new Thread(first).start();

        ReachableBrowser two;
        try {
            assertThat(lookup.await(10, TimeUnit.SECONDS)).isTrue();
            two = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);
        } finally {
            resume.countDown();
        }

        ReachableBrowser one = first.get(10, TimeUnit.SECONDS);
        assertThat(one.endpoint()).isEqualTo(two.endpoint());
        assertThat(one.endpoint().browser().value()).isEqualTo("c2");
        assertThat(runtime.containers()).as("새 컨테이너는 하나다").containsOnlyKeys("c2");
        assertThat(runtime.removed()).as("지운 컨테이너 %s", runtime.removed()).containsOnlyOnce("c1");
        assertThat(row().browserRef().value()).isEqualTo("c2");
    }


    @Test
    @DisplayName("사람이 쥔 브라우저를 껐다 켜는 도중에 온 비서 도구 호출은 켜지기를 기다린 뒤 새 브라우저를 본다")
    void toolCallDuringRestartWaitsForNewBrowser() throws Exception {
        link.using(BOTH);
        start();
        when(charge.cached(USER)).thenReturn(new HumanCharge(true, false, null, null, Set.of(new HumanCard("turn:1", 99L))));
        lacking.add("c1");
        CountDownLatch starting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // 새 컨테이너에 열쇠를 넘기는 자리에서 켜기를 붙잡는다. 그동안 줄은 STARTING 이다
        link.onHand(containerId -> {
            starting.countDown();
            awaitLatch(release);
        });
        FutureTask<ReachableBrowser> screen = new FutureTask<>(() -> revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.HUMAN_SCREEN));
        new Thread(screen).start();
        assertThat(starting.await(10, TimeUnit.SECONDS)).as("껐다 켜기가 새 컨테이너를 켜기 시작했다").isTrue();
        assertThat(row().status()).isEqualTo(UserBrowserStatus.STARTING);
        FutureTask<ReachableBrowser> tool = new FutureTask<>(() -> revival.ensureReachable(BrowserKeys.browser(USER)));
        new Thread(tool).start();

        release.countDown();

        assertThat(screen.get(10, TimeUnit.SECONDS).restarted()).isTrue();
        assertThat(tool.get(10, TimeUnit.SECONDS).endpoint().browser().value()).as("기다린 도구 호출이 본 브라우저").isEqualTo("c2");
        assertThat(runtime.containers()).as("기다린 호출은 브라우저를 다시 끄지 않는다").containsOnlyKeys("c2");
    }


    @Test
    @DisplayName("기대 commit 이 설정됐고 켜진 브라우저의 이미지 태그가 설정과 다르면 서비스에 묻지 않고 껐다 켜며 되살리기 상한에 세지 않는다")
    void restartsBrowserWithOldImageTag() {
        expectedCommit = COMMIT;
        rebuild();
        start();
        runtime.image("c1", "example/browser:old");
        int asked = link.stateCalls();

        ReachableBrowser reached = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);

        assertThat(reached.restarted()).isTrue();
        assertThat(link.stateCalls() - asked).as("새 컨테이너를 켤 때의 준비 확인만 부른다").isEqualTo(1);
        assertThat(runtime.containers()).containsOnlyKeys("c2");
        assertThat(row().lastError()).as("되살리기로 적지 않는다").isNull();
    }


    @Test
    @DisplayName("기대 commit 이 비어 있으면 이미지 태그가 달라도 껐다 켜지 않는다")
    void keepsOldTagWithoutExpectedCommit() {
        start();
        runtime.image("c1", "example/browser:old");

        ReachableBrowser reached = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);

        assertThat(reached.restarted()).isFalse();
        assertThat(runtime.containers()).containsOnlyKeys("c1");
    }


    @Test
    @DisplayName("켜진 브라우저가 기대와 다른 commit 을 알리면 껐다 켜고, 새 브라우저는 그대로 쓴다")
    void restartsBrowserWithOtherCommit() {
        start();
        expectedCommit = COMMIT;
        rebuild();
        commits.put("c1", "b".repeat(40));

        ReachableBrowser reached = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);

        assertThat(reached.restarted()).isTrue();
        assertThat(runtime.containers()).containsOnlyKeys("c2");
        assertThat(revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION).restarted()).isFalse();
    }


    @Test
    @DisplayName("새로 켠 브라우저부터 기대와 다른 commit 을 알리면 켜기를 막지 않고, 그 브라우저를 다시 껐다 켜지 않는다")
    void keepsBrowserThatStartedWithOtherCommit() {
        expectedCommit = COMMIT;
        rebuild();
        commits.put("c1", "b".repeat(40));
        start();

        assertThat(row().status()).isEqualTo(UserBrowserStatus.RUNNING);
        ReachableBrowser reached = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);

        assertThat(reached.restarted()).isFalse();
        assertThat(runtime.containers()).containsOnlyKeys("c1");
    }


    @Test
    @DisplayName("다른 commit 을 알리는 브라우저라도 로그인 칸을 채우는 중이면 껐다 켜기를 미루고 요청은 그대로 받는다")
    void defersCommitRestartWhileLoginFilling() {
        Long browserId = start();
        expectedCommit = COMMIT;
        rebuild();
        commits.put("c1", "b".repeat(40));

        try (BrowserUsageHandle ignored = loginHold.hold(BrowserKeys.browser(USER), browserId)) {
            ReachableBrowser reached = revival.ensureUsable(BrowserKeys.browser(USER), BrowserUse.AUTOMATION);

            assertThat(reached.restarted()).isFalse();
            assertThat(runtime.containers()).containsOnlyKeys("c1");
        }
    }


    /** 기대 commit 을 바꾼 뒤 서비스와 진입점을 다시 만든다. 켜진 줄과 컨테이너는 그대로다. */
    private void rebuild() {
        service = service(Duration.ofSeconds(5));
        revival = revival(service);
    }


    /** 브라우저를 만들어 켜고 그 번호를 준다. 컨테이너는 {@code c1} 이다. */
    private Long start() {
        Long id = service.create(USER).id();
        service.start(USER);
        return id;
    }


    private UserBrowser row() {
        return repository.findByUserId(USER).orElseThrow();
    }


    private UserBrowserRevival revival(UserBrowserService browsers) {
        BrowserWaitDemand waits = new BrowserWaitDemand() {
            @Override
            public boolean waiting(long userId, Instant since) {
                return false;
            }


            @Override
            public boolean handoffOpen(long userId, Instant since) {
                return handoff.get();
            }
        };
        UserBrowserRevival built = new UserBrowserRevival(
            browsers, repository, runtime, link, loginHold, charge, Clock.fixed(Instant.parse("2026-12-08T00:00:00Z"), ZoneOffset.UTC), waits,
            images);
        // 다시 확인하기 전에 쉬지 않는다
        built.pause = pause -> {
        };
        return built;
    }


    private UserBrowserService service(Duration startTimeout) {
        return service(startTimeout, runtime);
    }


    private UserBrowserService service(Duration startTimeout, BrowserRuntime proxy) {
        BrowserProperties properties = new BrowserProperties(
            true,
            "https://browser-proxy.example.test",
            IMAGE,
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
            startTimeout,
            Duration.ofMinutes(30),
            Duration.ofMinutes(30),
            null, Duration.ofSeconds(10), 4, null).withImageCommit(expectedCommit);
        images = new BrowserImageVersions(LiveProperties.fixed(BrowserProperties.class, properties), runtime, link);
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
            proxy,
            profiles,
            link,
            LiveProperties.fixed(BrowserProperties.class, properties),
            Clock.systemUTC(),
            mock(BrowserScreens.class),
            loginHold,
            (userId, endpoint) -> {
            },
            images);
        // 다른 호출의 켜기를 기다릴 때 짧게 쉰다
        built.sleeper = pause -> sleep(Duration.ofMillis(10));
        return built;
    }


    private static void awaitLatch(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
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

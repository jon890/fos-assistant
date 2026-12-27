package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserFailureCode;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.ReachableBrowser;
import com.bifos.assistant.browser.application.port.BrowserWaitDemand;
import com.bifos.assistant.browser.domain.BrowserHealth;
import com.bifos.assistant.browser.domain.BrowserHost;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserStrain;
import com.bifos.assistant.browser.domain.BrowserStrainedException;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.ScreenFailure;
import com.bifos.assistant.browser.domain.ServiceFailure;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.FailureCause;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;

/**
 * 에이전트 도구가 쓸 브라우저를 켜 두고, 켜짐으로 보이지만 Chromium 이 답하지 않는 브라우저를 끄고 다시 켠다
 * (docs/features/browser/user-browser/flow.md 의 「응답하지 않는 브라우저 되살리기」).
 *
 * <p>살아 있는지는 {@link BrowserHealth} 로 본다. 서비스에 닿지 못하는 것만으로는 끄지 않는다. 서비스는 컨테이너의 시작
 * 스크립트가 다시 띄운다(docs/features/browser/browser-service/design.md 의 「켜기와 살아 있음 확인」).
 *
 * <p>되살리기는 답하지 않은 그 컨테이너의 줄이 아직 {@code RUNNING} 일 때만 그 줄의 버전으로 끈다. 같은 컨테이너를 본 다른 호출이 먼저
 * 끄기 시작했으면 낙관적 잠금이 걸리거나 줄이 이미 바뀌어 있어 끄지 않고, 그 호출이 켠 브라우저를 기다려 쓴다. 그래서 호출이 여럿 겹쳐도 새
 * 컨테이너는 하나다. 사람이 쥐었거나 Control Plane 이 로그인 칸을 채우는 브라우저는 되살리지 않는다. 끄기 직전에 줄을 다시 읽어 한 번 더 본다.
 *
 * <p>확인이 한 번 실패했다고 바로 끄지 않는다. {@link #RECHECK_DELAY} 뒤에 한 번 더 확인하고 그때도 답하지 않으면 끈다.
 *
 * <p>켜진 브라우저를 쓰려는 자리는 모두 {@link #ensureUsable} 이나 {@link #ensureReachable} 을 지난다. 여기서 브라우저가 Control Plane 이
 * 쓰려는 서비스 동작을 갖는지 보고, 열쇠를 받지 못했거나 버전이 맞지 않는({@link BrowserHealth#OUTDATED}) 브라우저를 껐다 켠다
 * (docs/features/browser/browser-service/design.md 의 「버전 맞추기」). 이 껐다 켜기는 되살리기 상한에 세지 않는다.
 *
 * <p>짧은 시간에 되살리기나 탭 종료가 쌓이면 되살리지 않고 {@link BrowserStrainedException} 을 던진다({@link BrowserStrain}). 되살린 브라우저가 곧
 * 다시 자원 한도에 닿아 끄고 켜기를 되풀이하지 않게 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserBrowserRevival {

    /** 줄은 {@code RUNNING} 인데 브라우저를 부를 길을 찾지 못했다. */
    static final String NO_CDP_ADDRESS = "no_cdp_address";
    /** 길은 있지만 서비스가 Chromium 이 답하지 않는다고 했다. */
    static final String CDP_UNREACHABLE = "cdp_unreachable";
    /** 다른 갱신과 겹쳐 끄지 못했을 때 줄을 다시 읽어 끄는 횟수다. 활동 기록이 버전을 올리는 경우를 넘긴다. */
    private static final int STOP_ATTEMPTS = 3;
    /** 처음 확인이 실패한 뒤 다시 확인하기까지 기다리는 시간이다. 잠깐 바빴던 Chrome 을 끄지 않게 한다. */
    static final Duration RECHECK_DELAY = Duration.ofMillis(500);

    private final UserBrowserService browsers;
    private final UserBrowserRepository repository;
    private final BrowserHost host;
    private final BrowserLoginHold loginHold;
    private final BrowserHumanCharge charge;
    private final Clock clock;
    private final BrowserWaitDemand waits;
    /** 사용자마다 자원 부족 신호다. 이 빈 하나가 갖는다. */
    private final BrowserStrain strain = new BrowserStrain();
    /** 다시 확인하기 전에 쉬는 함수다. 테스트가 바꿔 끼운다. */
    Consumer<Duration> pause = UserBrowserRevival::sleep;


    /**
     * 켜진 브라우저를 쓰려는 자리의 진입점이다. 브라우저를 켜 두고, 쓰려는 쪽이 서비스 동작을 쓰면 버전이 맞는지 본다. 맞지 않고 미룰 까닭이
     * 없으면 끄고 다시 켠다. Chromium 이 답하는지는 보지 않는다.
     *
     * @throws ApiException {@link UserBrowserService#ensureRunning} 의 오류. 새로 켠 브라우저가 맞지 않으면 {@code BROWSER_START_FAILED}
     */
    public ReachableBrowser ensureUsable(BrowserKey browserKey, BrowserUse use) {
        boolean afterFailure = use == BrowserUse.AUTOMATION && failedByService(browserKey);
        Matched matched = match(browserKey, use, browsers.ensureRunning(browserKey));
        if (matched.health() != null && matched.health().withoutRoute()) {
            throw new ApiException(ErrorCode.BROWSER_START_FAILED, "user browser has no route");
        }
        ReachableBrowser browser = matched.browser();
        return afterFailure ? new ReachableBrowser(browser.endpoint(), true) : browser;
    }


    /**
     * 비서 도구의 진입점이다. 브라우저를 켜 두고 버전을 맞춘 뒤 Chromium 이 답하는지 본다. 답하지 않으면 한 번 끄고 다시 켠다. 준비 확인은
     * 한 번만 부른다.
     *
     * @throws ApiException {@link UserBrowserService#ensureRunning} 의 오류. 다시 켜지 못하면 그 오류를 원인 종류와 함께 로그에 남기고 던진다
     */
    public ReachableBrowser ensureReachable(BrowserKey browserKey) {
        boolean afterFailure = failedByService(browserKey);
        BrowserEndpoint started = null;
        BrowserHealth health = null;
        ApiException startFailure = null;
        try {
            started = browsers.ensureRunning(browserKey);
            Matched matched = match(browserKey, BrowserUse.AUTOMATION, started);
            health = matched.health();
            if (health == BrowserHealth.UNREACHABLE) {
                // 닿지 못함만으로는 끄지 않고 지금 브라우저를 그대로 돌려준다
                return matched.browser();
            }
            if (health != BrowserHealth.NOT_ANSWERING && (health == null || !health.withoutRoute())) {
                return afterFailure ? new ReachableBrowser(matched.browser().endpoint(), true) : matched.browser();
            }
        } catch (ApiException ex) {
            // 줄이 RUNNING 인데 부를 길이 없으면 켜기 실패로 온다. 아래에서 줄을 읽어 되살릴 대상인지 본다
            if (ex.code() != ErrorCode.BROWSER_START_FAILED) {
                throw ex;
            }
            startFailure = ex;
        }
        // 서비스가 거듭 죽어 끝난 브라우저는 사람 잠금과 로그인 잠금을 보기 전에 줄을 FAILED 로 두고 다시 켠다
        Optional<ReachableBrowser> again = restartAfterServiceFailure(browserKey, started, health);
        if (again.isPresent()) {
            return again.get();
        }
        Optional<UserBrowser> seen = revivable(browserKey);
        if (seen.isEmpty()) {
            log.info("user browser revival skipped userId={} reason={}", browserKey.userId(), skipReason(browserKey));
            if (startFailure != null) {
                throw startFailure;
            }
            return new ReachableBrowser(started, false);
        }
        pause.accept(RECHECK_DELAY);
        UserBrowser silent = seen.get();
        if (!host.locate(silent.browserRef())) {
            return revive(browserKey, silent, NO_CDP_ADDRESS);
        }
        BrowserEndpoint current = new BrowserEndpoint(silent.id(), silent.browserRef());
        BrowserHealth rechecked = health(silent, BrowserUse.AUTOMATION, false);
        return switch (rechecked) {
            case NOT_ANSWERING -> revive(browserKey, silent, CDP_UNREACHABLE);
            case UNROUTABLE, GONE -> revive(browserKey, silent, NO_CDP_ADDRESS);
            case BROKEN_DOWN -> restartAfterServiceFailure(browserKey, current, rechecked).orElseGet(() -> revive(browserKey, silent, NO_CDP_ADDRESS));
            case USABLE, OUTDATED, UNREACHABLE -> new ReachableBrowser(current, false);
        };
    }


    /**
     * 켜짐으로 적힌 브라우저의 컨테이너가 서비스를 다시 띄우다 한도를 넘겨 끝났으면 줄을 {@code FAILED}, 까닭 {@code service_failed} 로 두고
     * 되살리기 한 번으로 센다. 상태 맞추기와 비서 도구가 모두 여기를 지나고, 줄을 저장한 쪽만 세므로 같은 컨테이너를 둘이 봐도 한 번이다
     * (docs/features/browser/browser-service/design.md 의 「서비스가 죽었을 때의 Control Plane」).
     *
     * @throws RuntimeException 상태를 읽지 못했다. 부르는 쪽이 이번에는 건너뛴다
     */
    public ServiceFailure serviceFailed(UserBrowser browser) {
        if (browser.status() != UserBrowserStatus.RUNNING || browser.browserRef() == null) {
            return ServiceFailure.NOT_SERVICE;
        }
        return health(browser, BrowserUse.AUTOMATION, false) == BrowserHealth.BROKEN_DOWN
            ? failService(browser) : ServiceFailure.NOT_SERVICE;
    }


    private ServiceFailure failService(UserBrowser browser) {
        // 줄을 실패로 바꾸면 번호가 비므로 먼저 적어 둔다
        BrowserRef dead = browser.browserRef();
        // 켜기가 줄을 바꾸는 사용자 잠금 안에서 줄이 읽은 그대로인지 다시 본다. 같은 상태를 읽은 다른 호출이 먼저 고치고 새로 켰으면
        // 이 늦은 호출이 새 브라우저의 화면과 사람 잠금을 치우지 않는다. 잠금을 쥔 동안에는 새 브라우저가 켜지기 시작하지 못한다
        boolean failed = loginHold.exclusive(browser.userId(), () -> repository.findById(browser.id())
            .filter(row -> Objects.equals(row.version(), browser.version()))
            .isPresent() && browsers.failService(browser));
        if (!failed) {
            return ServiceFailure.CONFLICT;
        }
        strain.revived(browser.userId(), clock.instant());
        log.warn("user browser service failed id={}", browser.id());
        try {
            // 끝난 그 브라우저만 버린다. 그사이 다른 요청이 같은 프로필로 켜는 새 브라우저는 건드리지 않는다
            host.discard(dead);
            // 버리지 못했으면 자리가 나지 않은 것이라 알리지 않는다. 기다리는 일은 알림이 없어도 주기마다 다시 켜 본다
            browsers.roomFreed();
        } catch (RuntimeException ex) {
            // 남은 컨테이너는 다음 켜기와 상태 맞추기가 프로필 라벨로 찾아 지운다
            log.warn("user browser failed container removal failed id={} error={}", browser.id(), FailureCause.summarize(ex));
        }
        return ServiceFailure.HANDLED;
    }


    /**
     * 줄이 서비스가 거듭 죽어 끝난 것으로 적혀 있는가. 그렇다면 다시 켜기 전에 되살리기 상한을 본다. 다음 {@code ensureRunning} 이 이 줄을
     * 바로 다시 켜므로 그 앞에서 본다. 이렇게 다시 켠 브라우저는 앞 브라우저의 탭이 사라졌으므로 다시 켰다고 알린다.
     *
     * @throws BrowserStrainedException 상한에 걸렸다. 켜지 않는다
     */
    private boolean failedByService(BrowserKey browserKey) {
        boolean failed = repository.find(browserKey)
            .filter(browser -> browser.status() == UserBrowserStatus.FAILED)
            .filter(browser -> BrowserFailureCode.SERVICE_FAILED.equals(browser.lastError()))
            .isPresent();
        if (failed) {
            Optional<BrowserStrain.Refusal> refusal = strain.limitRefusal(browserKey.userId(), clock.instant());
            if (refusal.isPresent()) {
                log.warn("user browser restart after service failure refused userId={} reason={}", browserKey.userId(),
                    refusal.get().name().toLowerCase(Locale.ROOT));
                throw new BrowserStrainedException(refusal.get());
            }
        }
        return failed;
    }


    /**
     * 서비스가 거듭 죽어 끝난 브라우저면 줄을 고치고 다시 켠다. 그런 브라우저가 아니면 비어 있다.
     *
     * @param health 방금 본 {@code started} 의 상태. 비어 있으면 줄을 읽어 여기서 묻는다
     */
    private Optional<ReachableBrowser> restartAfterServiceFailure(BrowserKey browserKey, @Nullable BrowserEndpoint started, @Nullable BrowserHealth health) {
        try {
            if (started != null && health == BrowserHealth.BROKEN_DOWN) {
                runningAt(started).ifPresent(this::failService);
            } else if (health == null || health == BrowserHealth.NOT_ANSWERING) {
                // 답을 받은 직후 끝났을 수 있다. 길이 그대로면 아직 도는 것이라 상태를 다시 묻지 않는다
                repository.find(browserKey)
                    .filter(row -> health == null || row.browserRef() == null || !host.locate(row.browserRef()))
                    .ifPresent(this::serviceFailed);
            }
        } catch (RuntimeException ex) {
            log.warn("user browser state unreadable userId={} error={}", browserKey.userId(), FailureCause.summarize(ex));
            return Optional.empty();
        }
        // 저장이 겹쳤으면 다른 쪽이 고친 줄을 여기서 다시 읽는다
        if (!failedByService(browserKey)) {
            return Optional.empty();
        }
        return Optional.of(new ReachableBrowser(browsers.ensureRunning(browserKey), true));
    }


    /**
     * 켜 둔 브라우저가 쓰려는 쪽의 서비스 동작을 갖는지 본다. 이번 기동이 다룰 수 있는 브라우저인지를 줄에서 먼저 보므로, 다루지 못하는 옛
     * 브라우저는 상태를 묻지 않고 안다. 닿지 못함은 맞지 않음으로 보지 않는다.
     *
     * @return 쓸 브라우저와 그 상태. 묻지 않았거나 껐다 켰으면 상태가 없다
     */
    private Matched match(BrowserKey browserKey, BrowserUse use, BrowserEndpoint started) {
        ReachableBrowser asIs = new ReachableBrowser(started, false);
        Optional<UserBrowser> row = runningAt(started);
        if (row.isEmpty()) {
            return afterConcurrentRestart(browserKey);
        }
        UserBrowser browser = row.get();
        if (browser.keyHanded()) {
            BrowserHealth health = health(browser, use, true);
            if (health != BrowserHealth.OUTDATED) {
                // 상태를 기다리는 동안에도 다른 호출이 브라우저를 교체할 수 있다.
                return runningAt(started).isPresent() ? new Matched(asIs, health) : afterConcurrentRestart(browserKey);
            }
        }
        log.info("user browser version mismatch id={}", browser.id());
        String deferral = deferReason(browser, use);
        if (deferral != null) {
            log.info("user browser version restart deferred id={} reason={}", browser.id(), deferral);
            requireDeferrable(use);
            return new Matched(asIs, null);
        }
        return new Matched(restartForVersion(browserKey, browser, use, started), null);
    }


    /** 상태를 묻는다. 구현이 버전이 다르다고 적는 로그에 어느 줄인지 남도록 줄 번호를 함께 넘긴다. */
    private BrowserHealth health(UserBrowser browser, BrowserUse use, boolean waitForRecovery) {
        try (var ignored = MDC.putCloseable(BrowserHost.LOG_ROW, String.valueOf(browser.id()))) {
            return host.health(browser.browserRef(), use, waitForRecovery);
        }
    }


    private Optional<UserBrowser> runningAt(BrowserEndpoint endpoint) {
        return repository.findById(endpoint.browserId())
            .filter(browser -> browser.status() == UserBrowserStatus.RUNNING && endpoint.browser().equals(browser.browserRef()));
    }


    private Matched afterConcurrentRestart(BrowserKey browserKey) {
        // 다른 호출이 아직 끄거나 켜는 중이면 기존 시작 절차에서 기다린다.
        return new Matched(new ReachableBrowser(browsers.awaitEndpoint(browserKey), true), null);
    }


    private static void requireDeferrable(BrowserUse use) {
        if (use == BrowserUse.HUMAN_SCREEN) {
            throw new ApiException(ErrorCode.BROWSER_START_FAILED, "browser screen upgrade deferred");
        }
    }


    /**
     * 버전이 맞지 않는 브라우저를 지금 끄면 안 되는 까닭의 종류다. 미룰 까닭이 없으면 null 이다. 자동은 사람이 쥐었거나 로그인 칸을 채우는 중이거나 넘기기
     * 카드가 열려 있으면 미룬다. 사람의 화면 열기는 로그인 칸을 채우는 중일 때만 미룬다.
     */
    private String deferReason(UserBrowser browser, BrowserUse use) {
        if (loginHold.held(browser.seat())) {
            return "login_filling";
        }
        if (use == BrowserUse.HUMAN_SCREEN) {
            return null;
        }
        Instant since = browser.startedAt() != null ? browser.startedAt() : Instant.EPOCH;
        if (charge.cached(browser.userId()).seat(browser.seatNo()).human()) {
            return "human_held";
        }
        return waits.handoffOpen(browser.userId(), since) ? "handoff_open" : null;
    }


    /**
     * 버전이 맞지 않는 브라우저를 끄고 다시 켠다. 되살리기의 끄기와 같은 순서다. 사용자 잠금 안에서 줄을 다시 읽어 같은 컨테이너일 때만 끄므로
     * 호출이 겹쳐도 새 컨테이너는 하나다. 미룰 까닭도 그 잠금 안에서 한 번 더 본다. 되살리기 상한은 보지 않고 되살리기로 적지도 않는다.
     */
    private ReachableBrowser restartForVersion(BrowserKey browserKey, UserBrowser stale, BrowserUse use, BrowserEndpoint started) {
        for (int attempt = 0; attempt < STOP_ATTEMPTS; attempt++) {
            try {
                boolean kept = loginHold.exclusive(browserKey, () -> {
                    Optional<UserBrowser> current = repository.find(browserKey)
                        .filter(browser -> browser.status() == UserBrowserStatus.RUNNING)
                        .filter(browser -> Objects.equals(browser.browserRef(), stale.browserRef()));
                    if (current.isEmpty()) {
                        // 다른 호출이 먼저 끄기 시작했다. 그 호출이 켠 브라우저를 기다려 쓴다
                        return false;
                    }
                    String deferral = deferReason(current.get(), use);
                    if (deferral != null) {
                        log.info("user browser version restart deferred id={} reason={}", stale.id(), deferral);
                        return true;
                    }
                    browsers.halt(current.get());
                    return false;
                });
                if (kept) {
                    requireDeferrable(use);
                    return new ReachableBrowser(started, false);
                }
                break;
            } catch (ApiException ex) {
                if (ex.code() != ErrorCode.BROWSER_BUSY) {
                    throw ex;
                }
            }
        }
        try {
            BrowserEndpoint endpoint = browsers.ensureRunning(browserKey);
            BrowserRef restarted = repository.findById(endpoint.browserId()).map(UserBrowser::browserRef).orElse(null);
            if (Objects.equals(restarted, stale.browserRef())) {
                throw new ApiException(ErrorCode.BROWSER_BUSY, "user browser could not be stopped for restart");
            }
            log.info("user browser restarted for service version id={}", stale.id());
            return new ReachableBrowser(endpoint, true);
        } catch (ApiException ex) {
            log.warn("user browser version restart failed id={} kind={}", stale.id(), ex.code());
            throw ex;
        }
    }


    /**
     * 도구가 CDP 실패로 끝났다. 탭 렌더러 종료와 연결을 붙이지 못했거나 곧바로 끊긴 것을 자원 부족 신호로 센다.
     *
     * @return 탭 렌더러 종료가 연달아 났으면 참이다. 도구는 새 탭으로 되풀이하지 말고 멈추라고 안내한다
     */
    public boolean cdpFailed(BrowserKey browserKey, Throwable error) {
        Optional<ScreenFailure.Kind> kind = ScreenFailure.kindOf(error);
        if (kind.isEmpty()) {
            return false;
        }
        return switch (kind.get()) {
            case CRASHED -> strain.crashed(browserKey.userId(), clock.instant());
            case CLOSED, CONNECT -> {
                strain.dropped(browserKey.userId(), clock.instant());
                yield false;
            }
            default -> false;
        };
    }


    /** 되살리지 않은 까닭의 종류다. 줄을 다시 읽으므로 {@link #revivable} 과 시각이 조금 다를 수 있다. */
    private String skipReason(BrowserKey browserKey) {
        Optional<UserBrowser> row = repository.find(browserKey);
        if (row.isEmpty()) {
            return "no_browser";
        }
        if (row.get().status() != UserBrowserStatus.RUNNING) {
            return "not_running";
        }
        if (row.get().browserRef() == null) {
            return "no_container";
        }
        if (charge.cached(browserKey.userId()).seat(row.get().seatNo()).human()) {
            return "human_held";
        }
        return loginHold.held(browserKey) ? "login_filling" : "changed";
    }


    /** 켜져 있고 컨테이너가 있으며, 사람이 쥐지 않았고 로그인 칸을 채우는 중이 아닌 줄이다. */
    private Optional<UserBrowser> revivable(BrowserKey browserKey) {
        return repository.find(browserKey)
            .filter(browser -> browser.status() == UserBrowserStatus.RUNNING && browser.browserRef() != null)
            .filter(browser -> !charge.cached(browserKey.userId()).seat(browser.seatNo()).human() && !loginHold.held(browserKey));
    }


    private ReachableBrowser revive(BrowserKey browserKey, UserBrowser dead, String cause) {
        log.warn("user browser unreachable, restarting id={} cause={}", dead.id(), cause);
        try {
            stopIfStill(browserKey, dead, cause);
            BrowserEndpoint endpoint = browsers.ensureRunning(browserKey);
            BrowserRef restarted = repository.findById(endpoint.browserId()).map(UserBrowser::browserRef).orElse(null);
            if (Objects.equals(restarted, dead.browserRef())) {
                throw new ApiException(ErrorCode.BROWSER_BUSY, "user browser could not be stopped for restart");
            }
            log.info("user browser restarted id={} cause={}", dead.id(), cause);
            return new ReachableBrowser(endpoint, true);
        } catch (ApiException ex) {
            log.warn("user browser restart failed id={} cause={} kind={}", dead.id(), cause, ex.code());
            throw ex;
        }
    }


    /**
     * 줄이 아직 그 컨테이너로 {@code RUNNING} 이면 읽은 버전으로 끈다. 다른 호출이 이미 바꿨으면 그대로 둔다. 확인하는 사이 사람이 쥐었거나 로그인 칸을
     * 채우기 시작했으면 끄지 않는다.
     *
     * <p>사람 잠금은 줄의 버전을 올리지 않아 낙관적 잠금이 막지 못한다. 그래서 다시 읽기와 끄기를 사람 잠금이 쓰는 사용자 잠금
     * ({@link BrowserLoginHold#exclusive}) 하나 안에서 한다. 넘겨받기는 끄기 전에 끝나 다시 읽을 때 보이거나, 끈 뒤에 와서 켜져 있지 않다고 거절된다.
     *
     * <p>되살리기 상한도 같은 잠금 안에서 실제로 끄는 호출만 본다. 같은 죽은 컨테이너를 본 다른 호출은 끄지 않고 켠 브라우저를 기다려 쓰므로 상한에 세지
     * 않는다.
     *
     * @throws BrowserStrainedException 자원 부족 신호가 쌓여 되살리기를 멈춘 동안이다. 끄지 않는다
     */
    private void stopIfStill(BrowserKey browserKey, UserBrowser dead, String cause) {
        for (int attempt = 0; attempt < STOP_ATTEMPTS; attempt++) {
            try {
                loginHold.exclusive(browserKey, () -> {
                    revivable(browserKey)
                        .filter(browser -> Objects.equals(browser.id(), dead.id()))
                        .filter(browser -> Objects.equals(browser.browserRef(), dead.browserRef()))
                        .ifPresent(browser -> {
                            Optional<BrowserStrain.Refusal> refusal = strain.revivalRefusal(browser.userId(), clock.instant());
                            if (refusal.isPresent()) {
                                log.warn("user browser revival refused id={} cause={} reason={}", browser.id(), cause,
                                    refusal.get().name().toLowerCase(Locale.ROOT));
                                throw new BrowserStrainedException(refusal.get());
                            }
                            // 끄기가 버전 충돌로 실패하면 다시 시도한다. 성공한 끄기만 세야 다시 시도가 방금 남긴 기록에 막히지 않는다
                            browsers.halt(browser);
                            strain.revived(browser.userId(), clock.instant());
                        });
                    return null;
                });
                return;
            } catch (ApiException ex) {
                if (ex.code() != ErrorCode.BROWSER_BUSY) {
                    throw ex;
                }
            }
        }
    }


    /** 쓸 브라우저와, 물었으면 그 상태다. */
    private record Matched(ReachableBrowser browser, @Nullable BrowserHealth health) {
    }


    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while rechecking the browser", ex);
        }
    }
}

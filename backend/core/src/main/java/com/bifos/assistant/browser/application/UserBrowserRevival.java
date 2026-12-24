package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserFailureCode;
import com.bifos.assistant.browser.service.application.BrowserImageVersions;
import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.ReachableBrowser;
import com.bifos.assistant.browser.application.port.BrowserWaitDemand;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserServiceLink;
import com.bifos.assistant.browser.domain.BrowserStrain;
import com.bifos.assistant.browser.domain.BrowserStrainedException;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.browser.domain.ServiceFailure;
import com.bifos.assistant.browser.domain.ServiceState;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 에이전트 도구가 쓸 브라우저를 켜 두고, 켜짐으로 보이지만 Chromium 이 답하지 않는 브라우저를 끄고 다시 켠다
 * (docs/features/browser/user-browser/flow.md 의 「응답하지 않는 브라우저 되살리기」).
 *
 * <p>살아 있는지는 브라우저 서비스의 서명이 확인된 준비 응답으로 본다. 서비스에 닿지 못하는 것만으로는 끄지 않는다. 서비스는 컨테이너의 시작
 * 스크립트가 다시 띄운다(docs/features/browser/browser-service/design.md 의 「켜기와 살아 있음 확인」).
 *
 * <p>되살리기는 답하지 않은 그 컨테이너의 줄이 아직 {@code RUNNING} 일 때만 그 줄의 버전으로 끈다. 같은 컨테이너를 본 다른 호출이 먼저
 * 끄기 시작했으면 낙관적 잠금이 걸리거나 줄이 이미 바뀌어 있어 끄지 않고, 그 호출이 켠 브라우저를 기다려 쓴다. 그래서 호출이 여럿 겹쳐도 새
 * 컨테이너는 하나다. 사람이 넘겨받았거나 Control Plane 이 로그인 칸을 채우는 브라우저는 되살리지 않는다. 끄기 직전에 줄을 다시 읽어 한 번 더 본다.
 *
 * <p>확인이 한 번 실패했다고 바로 끄지 않는다. {@link #RECHECK_DELAY} 뒤에 한 번 더 확인하고 그때도 답하지 않으면 끈다.
 *
 * <p>켜진 브라우저를 쓰려는 자리는 모두 {@link #ensureUsable} 이나 {@link #ensureReachable} 을 지난다. 여기서 브라우저가 Control Plane 이
 * 쓰려는 서비스 동작을 갖는지 보고, 열쇠를 받지 못했거나 동작이 모자란 브라우저를 껐다 켠다
 * (docs/features/browser/browser-service/design.md 의 「버전 맞추기」). 기대 commit 이 설정됐으면 컨테이너의 이미지 태그가 설정과 다르거나 서비스가
 * 알린 commit 이 기대와 다른 브라우저도 같은 길로 껐다 켠다({@link BrowserImageVersions}). 이 껐다 켜기는 되살리기 상한에 세지 않는다.
 *
 * <p>짧은 시간에 되살리기나 탭 종료가 쌓이면 되살리지 않고 {@link BrowserStrainedException} 을 던진다({@link BrowserStrain}). 되살린 브라우저가 곧
 * 다시 자원 한도에 닿아 끄고 켜기를 되풀이하지 않게 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserBrowserRevival {

    /** 줄은 {@code RUNNING} 인데 컨테이너의 CDP 주소를 얻지 못했다. */
    static final String NO_CDP_ADDRESS = "no_cdp_address";
    /** CDP 주소는 있지만 서비스가 Chromium 이 답하지 않는다고 했다. */
    static final String CDP_UNREACHABLE = "cdp_unreachable";
    /** 다른 갱신과 겹쳐 끄지 못했을 때 줄을 다시 읽어 끄는 횟수다. 활동 기록이 버전을 올리는 경우를 넘긴다. */
    private static final int STOP_ATTEMPTS = 3;
    /** 처음 확인이 실패한 뒤 다시 확인하기까지 기다리는 시간이다. 잠깐 바빴던 Chrome 을 끄지 않게 한다. */
    static final Duration RECHECK_DELAY = Duration.ofMillis(500);

    private final UserBrowserService browsers;
    private final UserBrowserRepository repository;
    private final BrowserRuntime runtime;
    private final BrowserServiceLink service;
    private final BrowserLoginHold loginHold;
    private final BrowserHumanCharge charge;
    private final Clock clock;
    private final BrowserWaitDemand waits;
    private final BrowserImageVersions images;
    /** 브라우저마다 자원 부족 신호다. 이 빈 하나가 갖는다. */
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
        ReachableBrowser browser = match(browserKey, use, browsers.ensureRunning(browserKey)).browser();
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
        ApiException startFailure = null;
        ReachableBrowser unreachable = null;
        try {
            started = browsers.ensureRunning(browserKey);
            Matched matched = match(browserKey, BrowserUse.AUTOMATION, started);
            if (matched.state() != ServiceState.CHROMIUM_DOWN && matched.state() != ServiceState.UNREACHABLE) {
                return afterFailure ? new ReachableBrowser(matched.browser().endpoint(), true) : matched.browser();
            }
            unreachable = matched.state() == ServiceState.UNREACHABLE ? matched.browser() : null;
        } catch (ApiException ex) {
            // 줄이 RUNNING 인데 주소가 없으면 켜기 실패로 온다. 아래에서 줄을 읽어 되살릴 대상인지 본다
            if (ex.code() != ErrorCode.BROWSER_START_FAILED) {
                throw ex;
            }
            startFailure = ex;
        }
        // 서비스가 거듭 죽어 끝난 컨테이너는 사람 잠금과 로그인 잠금을 보기 전에 줄을 FAILED 로 두고 다시 켠다
        Optional<ReachableBrowser> again = restartAfterServiceFailure(browserKey);
        if (again.isPresent()) {
            return again.get();
        }
        if (unreachable != null) {
            // 닿지 못함만으로는 끄지 않고 지금 브라우저를 그대로 돌려준다
            return unreachable;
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
        Optional<URI> address = runtime.cdpAddress(seen.get().containerId());
        if (address.isPresent()
            && service.state(seen.get().containerId(), address.get(), BrowserUse.AUTOMATION, false) != ServiceState.CHROMIUM_DOWN) {
            return new ReachableBrowser(new BrowserEndpoint(seen.get().id(), address.get(), seen.get().containerId()), false);
        }
        return revive(seen.get(), address.isEmpty() ? NO_CDP_ADDRESS : CDP_UNREACHABLE);
    }


    /**
     * 켜짐으로 적힌 브라우저의 컨테이너가 서비스를 다시 띄우다 한도를 넘겨 끝났으면 줄을 {@code FAILED}, 까닭 {@code service_failed} 로 두고
     * 되살리기 한 번으로 센다. 상태 맞추기와 비서 도구가 모두 여기를 지나고, 줄을 저장한 쪽만 세므로 같은 컨테이너를 둘이 봐도 한 번이다
     * (docs/features/browser/browser-service/design.md 의 「서비스가 죽었을 때의 Control Plane」).
     *
     * @throws RuntimeException 종료 코드를 읽지 못했다. 부르는 쪽이 이번에는 건너뛴다
     */
    public ServiceFailure serviceFailed(UserBrowser browser) {
        if (browser.status() != UserBrowserStatus.RUNNING || browser.containerId() == null || browser.key().isEmpty()) {
            return ServiceFailure.NOT_SERVICE;
        }
        String containerId = browser.containerId();
        OptionalInt exit = runtime.exitCode(containerId);
        if (exit.isEmpty() || exit.getAsInt() != BrowserFailureCode.SERVICE_FAILED_EXIT) {
            return ServiceFailure.NOT_SERVICE;
        }
        // 켜기가 줄을 바꾸는 브라우저 잠금 안에서 줄이 읽은 그대로인지 다시 본다. 같은 종료 코드를 읽은 다른 호출이 먼저 고치고 새로 켰으면
        // 이 늦은 호출이 새 브라우저의 화면과 사람 잠금을 치우지 않는다. 잠금을 쥔 동안에는 새 브라우저가 켜지기 시작하지 못한다
        boolean failed = loginHold.exclusive(keyOf(browser), () -> repository.findById(browser.id())
            .filter(row -> Objects.equals(row.version(), browser.version()))
            .isPresent() && browsers.failService(browser));
        if (!failed) {
            return ServiceFailure.CONFLICT;
        }
        strain.revived(keyOf(browser), clock.instant());
        log.warn("user browser service failed id={}", browser.id());
        try {
            // 끝난 그 컨테이너만 번호로 지운다. 열쇠 파일은 건드리지 않아, 그사이 다른 요청이 켜는 새 컨테이너의 열쇠가 남는다
            runtime.remove(containerId);
        } catch (RuntimeException ex) {
            // 남은 컨테이너는 다음 켜기와 상태 맞추기가 프로필 라벨로 찾아 지운다
            log.warn("user browser failed container removal failed id={} error={}", browser.id(), ex.getClass().getSimpleName());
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
            Optional<BrowserStrain.Refusal> refusal = strain.limitRefusal(browserKey, clock.instant());
            if (refusal.isPresent()) {
                log.warn("user browser restart after service failure refused userId={} reason={}", browserKey.userId(),
                    refusal.get().name().toLowerCase(Locale.ROOT));
                throw new BrowserStrainedException(refusal.get());
            }
        }
        return failed;
    }


    /** 켜짐으로 적힌 줄의 컨테이너가 서비스가 거듭 죽어 끝났으면 줄을 고치고 다시 켠다. 그런 컨테이너가 아니면 비어 있다. */
    private Optional<ReachableBrowser> restartAfterServiceFailure(BrowserKey browserKey) {
        try {
            repository.find(browserKey).ifPresent(this::serviceFailed);
        } catch (RuntimeException ex) {
            log.warn("user browser exit code unreadable userId={} error={}", browserKey.userId(), ex.getClass().getSimpleName());
            return Optional.empty();
        }
        // 저장이 겹쳤으면 다른 쪽이 고친 줄을 여기서 다시 읽는다
        if (!failedByService(browserKey)) {
            return Optional.empty();
        }
        return Optional.of(new ReachableBrowser(browsers.ensureRunning(browserKey), true));
    }


    /**
     * 켜 둔 브라우저가 쓰려는 쪽의 서비스 동작을 갖는지 본다. 열쇠를 넘긴 컨테이너인지를 줄에서 먼저 보므로, 열쇠를 받지 못한 옛 브라우저는
     * 서비스를 부르지 않고 안다. 닿지 못함은 맞지 않음으로 보지 않는다.
     *
     * @return 쓸 브라우저와 준비 확인의 답. 서비스에 묻지 않았으면 답이 없다
     */
    private Matched match(BrowserKey browserKey, BrowserUse use, BrowserEndpoint started) {
        ReachableBrowser asIs = new ReachableBrowser(started, false);
        if (!service.uses(use)) {
            return new Matched(asIs, null);
        }
        Optional<UserBrowser> row = runningAt(started);
        if (row.isEmpty()) {
            return afterConcurrentRestart(browserKey);
        }
        UserBrowser browser = row.get();
        String mismatch;
        ServiceState state = null;
        if (!browser.keyHanded()) {
            mismatch = "operations";
        } else if (images.tagDiffers(browser.containerId())) {
            mismatch = "image_tag";
        } else {
            state = service.state(browser.containerId(), started.cdp(), use, true);
            mismatch = switch (state) {
                case MISMATCH -> "operations";
                // 켤 때부터 다른 commit 이면 지금 태그의 이미지가 그렇다. 껐다 켜도 같아 그대로 쓴다
                case STALE -> images.wasStaleAtStart(browser.containerId()) ? null : "commit";
                default -> null;
            };
        }
        if (mismatch == null) {
            // 준비 응답을 기다리는 동안에도 다른 호출이 컨테이너를 교체할 수 있다.
            return runningAt(started).isPresent() ? new Matched(asIs, state) : afterConcurrentRestart(browserKey);
        }
        log.info("user browser version mismatch id={} kind={}", browser.id(), mismatch);
        String deferral = deferReason(browser, use);
        if (deferral != null) {
            log.info("user browser version restart deferred id={} reason={}", browser.id(), deferral);
            requireDeferrable(use);
            return new Matched(asIs, null);
        }
        return new Matched(restartForVersion(browser, use, started), null);
    }


    private Optional<UserBrowser> runningAt(BrowserEndpoint endpoint) {
        return repository.findById(endpoint.browserId())
            .filter(browser -> browser.status() == UserBrowserStatus.RUNNING && endpoint.containerId().equals(browser.containerId()));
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
     * 버전이 맞지 않는 브라우저를 지금 끄면 안 되는 까닭의 종류다. 미룰 까닭이 없으면 null 이다. 자동은 사람이 넘겨받았거나 로그인 칸을 채우는 중이거나 넘기기
     * 카드가 열려 있으면 미룬다. 사람의 화면 열기는 로그인 칸을 채우는 중일 때만 미룬다.
     */
    private String deferReason(UserBrowser browser, BrowserUse use) {
        if (browser.key().filter(loginHold::held).isPresent()) {
            return "login_filling";
        }
        if (use == BrowserUse.HUMAN_SCREEN) {
            return null;
        }
        Instant since = browser.startedAt() != null ? browser.startedAt() : Instant.EPOCH;
        // 사람 차지는 사람 잠금 말고 넘기기 카드로도 생긴다. 되살리기가 보는 것과 같은 판정을 쓴다
        if (browser.key().filter(browserKey -> charge.cached(browserKey).human()).isPresent()) {
            return "human_held";
        }
        return browser.key().filter(browserKey -> waits.handoffOpen(browserKey, since)).isPresent() ? "handoff_open" : null;
    }


    /**
     * 버전이 맞지 않는 브라우저를 끄고 다시 켠다. 되살리기의 끄기와 같은 순서다. 브라우저 잠금 안에서 줄을 다시 읽어 같은 컨테이너일 때만 끄므로
     * 호출이 겹쳐도 새 컨테이너는 하나다. 미룰 까닭도 그 잠금 안에서 한 번 더 본다. 되살리기 상한은 보지 않고 되살리기로 적지도 않는다.
     */
    private ReachableBrowser restartForVersion(UserBrowser stale, BrowserUse use, BrowserEndpoint started) {
        BrowserKey browserKey = keyOf(stale);
        for (int attempt = 0; attempt < STOP_ATTEMPTS; attempt++) {
            try {
                boolean kept = loginHold.exclusive(browserKey, () -> {
                    Optional<UserBrowser> current = repository.find(browserKey)
                        .filter(browser -> browser.status() == UserBrowserStatus.RUNNING)
                        .filter(browser -> Objects.equals(browser.containerId(), stale.containerId()));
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
            String container = repository.findById(endpoint.browserId()).map(UserBrowser::containerId).orElse(null);
            if (Objects.equals(container, stale.containerId())) {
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
        Optional<CdpFailure.Kind> kind = CdpFailure.kindOf(error);
        if (kind.isEmpty()) {
            return false;
        }
        return switch (kind.get()) {
            case CRASHED -> strain.crashed(browserKey, clock.instant());
            case CLOSED, CONNECT -> {
                strain.dropped(browserKey, clock.instant());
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
        if (row.get().containerId() == null) {
            return "no_container";
        }
        if (charge.cached(browserKey).human()) {
            return "human_held";
        }
        return loginHold.held(browserKey) ? "login_filling" : "changed";
    }


    /** 켜져 있고 컨테이너가 있으며, 사람이 넘겨받지 않았고 로그인 칸을 채우는 중이 아닌 줄이다. */
    private Optional<UserBrowser> revivable(BrowserKey browserKey) {
        return repository.find(browserKey)
            .filter(browser -> browser.status() == UserBrowserStatus.RUNNING && browser.containerId() != null)
            .filter(browser -> !charge.cached(browserKey).human() && !loginHold.held(browserKey));
    }


    private ReachableBrowser revive(UserBrowser dead, String cause) {
        log.warn("user browser unreachable, restarting id={} cause={}", dead.id(), cause);
        try {
            stopIfStill(dead, cause);
            BrowserEndpoint endpoint = browsers.ensureRunning(keyOf(dead));
            String container = repository.findById(endpoint.browserId()).map(UserBrowser::containerId).orElse(null);
            if (Objects.equals(container, dead.containerId())) {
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
     * 줄이 아직 그 컨테이너로 {@code RUNNING} 이면 읽은 버전으로 끈다. 다른 호출이 이미 바꿨으면 그대로 둔다. 확인하는 사이 사람이 넘겨받았거나 로그인 칸을
     * 채우기 시작했으면 끄지 않는다.
     *
     * <p>사람 차지와 로그인 잠금은 줄의 버전을 올리지 않아 낙관적 잠금이 막지 못한다. 그래서 다시 읽기와 끄기를 한 잠금({@link BrowserLoginHold#exclusive}) 안에서 한다.
     *
     * <p>되살리기 상한도 같은 잠금 안에서 실제로 끄는 호출만 본다. 같은 죽은 컨테이너를 본 다른 호출은 끄지 않고 켠 브라우저를 기다려 쓰므로 상한에 세지
     * 않는다.
     *
     * @throws BrowserStrainedException 자원 부족 신호가 쌓여 되살리기를 멈춘 동안이다. 끄지 않는다
     */
    private void stopIfStill(UserBrowser dead, String cause) {
        for (int attempt = 0; attempt < STOP_ATTEMPTS; attempt++) {
            try {
                loginHold.exclusive(keyOf(dead), () -> {
                    revivable(keyOf(dead))
                        .filter(browser -> Objects.equals(browser.id(), dead.id()))
                        .filter(browser -> Objects.equals(browser.containerId(), dead.containerId()))
                        .ifPresent(browser -> {
                            Optional<BrowserStrain.Refusal> refusal = strain.revivalRefusal(keyOf(browser), clock.instant());
                            if (refusal.isPresent()) {
                                log.warn("user browser revival refused id={} cause={} reason={}", browser.id(), cause,
                                    refusal.get().name().toLowerCase(Locale.ROOT));
                                throw new BrowserStrainedException(refusal.get());
                            }
                            // 끄기가 버전 충돌로 실패하면 다시 시도한다. 성공한 끄기만 세야 다시 시도가 방금 남긴 기록에 막히지 않는다
                            browsers.halt(browser);
                            strain.revived(keyOf(browser), clock.instant());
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


    private static BrowserKey keyOf(UserBrowser browser) {
        return browser.key().orElseThrow(() -> new ApiException(ErrorCode.BROWSER_BUSY, "browser seat is no longer assigned"));
    }


    /** 쓸 브라우저와, 서비스에 물었으면 그 준비 확인의 답이다. */
    private record Matched(ReachableBrowser browser, ServiceState state) {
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

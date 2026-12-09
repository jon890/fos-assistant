package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.ReachableBrowser;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserServiceLink;
import com.bifos.assistant.browser.domain.BrowserStrain;
import com.bifos.assistant.browser.domain.BrowserStrainedException;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.CdpFailure;
import com.bifos.assistant.browser.domain.ServiceState;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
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
 * 컨테이너는 하나다. 사람이 쥐었거나 Control Plane 이 로그인 칸을 채우는 브라우저는 되살리지 않는다. 끄기 직전에 줄을 다시 읽어 한 번 더 본다.
 *
 * <p>확인이 한 번 실패했다고 바로 끄지 않는다. {@link #RECHECK_DELAY} 뒤에 한 번 더 확인하고 그때도 답하지 않으면 끈다.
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
    private final Clock clock;
    /** 사용자마다 자원 부족 신호다. 이 빈 하나가 갖는다. */
    private final BrowserStrain strain = new BrowserStrain();
    /** 다시 확인하기 전에 쉬는 함수다. 테스트가 바꿔 끼운다. */
    Consumer<Duration> pause = UserBrowserRevival::sleep;


    /**
     * 브라우저를 켜 두고 Chromium 이 답하는지 본다. 답하지 않으면 한 번 끄고 다시 켠다.
     *
     * @throws ApiException {@link UserBrowserService#ensureRunning} 의 오류. 다시 켜지 못하면 그 오류를 원인 종류와 함께 로그에 남기고 던진다
     */
    public ReachableBrowser ensureReachable(Long userId) {
        BrowserEndpoint started = null;
        ApiException startFailure = null;
        try {
            started = browsers.ensureRunning(userId);
            String container = repository.findById(started.browserId()).map(UserBrowser::containerId).orElse(null);
            // 닿지 못함은 끄지 않고 지금 브라우저를 그대로 돌려준다. 줄이 그사이 바뀌어 컨테이너가 없을 때도 같다
            if (container == null || service.state(container, started.cdp(), BrowserUse.AUTOMATION, true) != ServiceState.CHROMIUM_DOWN) {
                return new ReachableBrowser(started, false);
            }
        } catch (ApiException ex) {
            // 줄이 RUNNING 인데 주소가 없으면 켜기 실패로 온다. 아래에서 줄을 읽어 되살릴 대상인지 본다
            if (ex.code() != ErrorCode.BROWSER_START_FAILED) {
                throw ex;
            }
            startFailure = ex;
        }
        Optional<UserBrowser> seen = revivable(userId);
        if (seen.isEmpty()) {
            log.info("user browser revival skipped userId={} reason={}", userId, skipReason(userId));
            if (startFailure != null) {
                throw startFailure;
            }
            return new ReachableBrowser(started, false);
        }
        pause.accept(RECHECK_DELAY);
        Optional<URI> address = runtime.cdpAddress(seen.get().containerId());
        if (address.isPresent()
            && service.state(seen.get().containerId(), address.get(), BrowserUse.AUTOMATION, false) != ServiceState.CHROMIUM_DOWN) {
            return new ReachableBrowser(new BrowserEndpoint(seen.get().id(), address.get()), false);
        }
        return revive(seen.get(), address.isEmpty() ? NO_CDP_ADDRESS : CDP_UNREACHABLE);
    }


    /**
     * 도구가 CDP 실패로 끝났다. 탭 렌더러 종료와 연결을 붙이지 못했거나 곧바로 끊긴 것을 자원 부족 신호로 센다.
     *
     * @return 탭 렌더러 종료가 연달아 났으면 참이다. 도구는 새 탭으로 되풀이하지 말고 멈추라고 안내한다
     */
    public boolean cdpFailed(Long userId, Throwable error) {
        Optional<CdpFailure.Kind> kind = CdpFailure.kindOf(error);
        if (kind.isEmpty()) {
            return false;
        }
        return switch (kind.get()) {
            case CRASHED -> strain.crashed(userId, clock.instant());
            case CLOSED, CONNECT -> {
                strain.dropped(userId, clock.instant());
                yield false;
            }
            default -> false;
        };
    }


    /** 되살리지 않은 까닭의 종류다. 줄을 다시 읽으므로 {@link #revivable} 과 시각이 조금 다를 수 있다. */
    private String skipReason(Long userId) {
        Optional<UserBrowser> row = repository.findByUserId(userId);
        if (row.isEmpty()) {
            return "no_browser";
        }
        if (row.get().status() != UserBrowserStatus.RUNNING) {
            return "not_running";
        }
        if (row.get().containerId() == null) {
            return "no_container";
        }
        if (row.get().heldByHuman()) {
            return "human_held";
        }
        return loginHold.held(userId) ? "login_filling" : "changed";
    }


    /** 켜져 있고 컨테이너가 있으며, 사람이 쥐지 않았고 로그인 칸을 채우는 중이 아닌 줄이다. */
    private Optional<UserBrowser> revivable(Long userId) {
        return repository.findByUserId(userId)
            .filter(browser -> browser.status() == UserBrowserStatus.RUNNING && browser.containerId() != null)
            .filter(browser -> !browser.heldByHuman() && !loginHold.held(userId));
    }


    private ReachableBrowser revive(UserBrowser dead, String cause) {
        log.warn("user browser unreachable, restarting id={} cause={}", dead.id(), cause);
        try {
            stopIfStill(dead, cause);
            BrowserEndpoint endpoint = browsers.ensureRunning(dead.userId());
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
    private void stopIfStill(UserBrowser dead, String cause) {
        for (int attempt = 0; attempt < STOP_ATTEMPTS; attempt++) {
            try {
                loginHold.exclusive(dead.userId(), () -> {
                    revivable(dead.userId())
                        .filter(browser -> Objects.equals(browser.id(), dead.id()))
                        .filter(browser -> Objects.equals(browser.containerId(), dead.containerId()))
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


    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while rechecking the browser", ex);
        }
    }
}

package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.ReachableBrowser;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.CdpProbe;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.URI;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 에이전트 도구가 쓸 브라우저를 켜 두고, 켜짐으로 보이지만 CDP 에 닿지 못하는 브라우저를 끄고 다시 켠다
 * (docs/features/browser/user-browser/flow.md 의 「응답하지 않는 브라우저 되살리기」).
 *
 * <p>되살리기는 CDP 에 닿지 못한 그 컨테이너의 줄이 아직 {@code RUNNING} 일 때만 그 줄의 버전으로 끈다. 같은 컨테이너를 본 다른 호출이 먼저
 * 끄기 시작했으면 낙관적 잠금이 걸리거나 줄이 이미 바뀌어 있어 끄지 않고, 그 호출이 켠 브라우저를 기다려 쓴다. 그래서 호출이 여럿 겹쳐도 새
 * 컨테이너는 하나다. 사람이 쥐었거나 Control Plane 이 로그인 칸을 채우는 브라우저는 되살리지 않는다. 끄기 직전에 줄을 다시 읽어 한 번 더 본다.
 *
 * <p>CDP 확인이 한 번 실패했다고 바로 끄지 않는다. {@link #RECHECK_DELAY} 뒤에 한 번 더 확인하고 그때도 닿지 못하면 끈다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserBrowserRevival {

    /** 줄은 {@code RUNNING} 인데 컨테이너의 CDP 주소를 얻지 못했다. */
    static final String NO_CDP_ADDRESS = "no_cdp_address";
    /** CDP 주소는 있지만 접속이 거절되거나 시간 안에 답하지 않았다. */
    static final String CDP_UNREACHABLE = "cdp_unreachable";
    /** 다른 갱신과 겹쳐 끄지 못했을 때 줄을 다시 읽어 끄는 횟수다. 활동 기록이 버전을 올리는 경우를 넘긴다. */
    private static final int STOP_ATTEMPTS = 3;
    /** 처음 확인이 실패한 뒤 다시 확인하기까지 기다리는 시간이다. 잠깐 바빴던 Chrome 을 끄지 않게 한다. */
    static final Duration RECHECK_DELAY = Duration.ofMillis(500);

    private final UserBrowserService browsers;
    private final UserBrowserRepository repository;
    private final BrowserRuntime runtime;
    private final CdpProbe cdp;
    private final BrowserLoginHold loginHold;
    /** 다시 확인하기 전에 쉬는 함수다. 테스트가 바꿔 끼운다. */
    Consumer<Duration> pause = UserBrowserRevival::sleep;


    /**
     * 브라우저를 켜 두고 CDP 가 답하는지 본다. 답하지 않으면 한 번 끄고 다시 켠다.
     *
     * @throws ApiException {@link UserBrowserService#ensureRunning} 의 오류. 다시 켜지 못하면 그 오류를 원인 종류와 함께 로그에 남기고 던진다
     */
    public ReachableBrowser ensureReachable(Long userId) {
        BrowserEndpoint started = null;
        ApiException startFailure = null;
        try {
            started = browsers.ensureRunning(userId);
            if (cdp.ready(started.cdp())) {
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
            if (startFailure != null) {
                throw startFailure;
            }
            return new ReachableBrowser(started, false);
        }
        pause.accept(RECHECK_DELAY);
        Optional<URI> address = runtime.cdpAddress(seen.get().containerId());
        if (address.isPresent() && cdp.ready(address.get())) {
            return new ReachableBrowser(new BrowserEndpoint(seen.get().id(), address.get()), false);
        }
        return revive(seen.get(), address.isEmpty() ? NO_CDP_ADDRESS : CDP_UNREACHABLE);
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
            stopIfStill(dead);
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
     */
    private void stopIfStill(UserBrowser dead) {
        for (int attempt = 0; attempt < STOP_ATTEMPTS; attempt++) {
            try {
                loginHold.exclusive(dead.userId(), () -> {
                    revivable(dead.userId())
                        .filter(browser -> Objects.equals(browser.id(), dead.id()))
                        .filter(browser -> Objects.equals(browser.containerId(), dead.containerId()))
                        .ifPresent(browsers::halt);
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

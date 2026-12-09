package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.application.port.BrowserScreenSink;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.application.dto.UserBrowserSnapshot;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserServiceLink;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.browser.domain.RuntimeContainer;
import com.bifos.assistant.browser.domain.ServiceState;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

/**
 * 사용자 브라우저를 만들고 켜고 끄고 지운다. 전이 규칙은 {@link UserBrowser} 가 갖고 이 서비스는 순서와 proxy 호출을 맡는다.
 *
 * <p>상태 저장은 저장소의 짧은 트랜잭션 하나씩이다. proxy 호출과 준비 기다리기는 트랜잭션 밖에서 한다. 같은 줄을 다른 요청이 먼저 바꿨으면 낙관적 잠금이 걸려 {@code BROWSER_BUSY} 다.
 *
 * <p>동시 수는 {@code STARTING} 과 {@code RUNNING} 을 센다. Control Plane 은 한 프로세스이므로 세기와 {@code STARTING} 저장을 JVM 잠금 하나로 묶는다. 잠금 안에서 컨테이너를 기다리지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserBrowserService {

    /** 켜다가 proxy 호출이 실패했다. */
    public static final String START_FAILED = "start_failed";
    /** 켰지만 Chromium 이 정한 시간 안에 답하지 않았다. */
    public static final String START_TIMEOUT = "start_timeout";
    /** 켰지만 브라우저 서비스가 정한 시간 안에 서명이 확인되고 동작 목록이 맞는 준비 응답을 주지 않았다. */
    public static final String SERVICE_UNREADY = "service_unready";
    /** 서비스가 거듭 죽어 컨테이너가 {@link #SERVICE_FAILED_EXIT} 로 스스로 끝났다. */
    public static final String SERVICE_FAILED = "service_failed";
    /** 이미지의 시작 스크립트가 서비스를 다시 띄우다 한도를 넘기면 쓰는 종료 코드다. */
    public static final int SERVICE_FAILED_EXIT = 76;
    /** 켜는 도중 컨테이너가 끝났다. 종료 코드는 로그에만 남긴다. */
    public static final String START_EXITED = "start_exited";
    /** 멈추거나 지우다 proxy 호출이 실패했다. */
    public static final String STOP_FAILED = "stop_failed";

    private static final Duration POLL_INTERVAL = Duration.ofMillis(500);
    private static final List<UserBrowserStatus> COUNTED = List.of(UserBrowserStatus.STARTING, UserBrowserStatus.RUNNING);

    private final UserBrowserRepository browsers;
    private final BrowserRuntime runtime;
    private final BrowserProfileStore profiles;
    private final BrowserServiceLink service;
    private final LiveProperties<BrowserProperties> properties;
    private final Clock clock;
    private final BrowserScreens screens;
    private final ReentrantLock startLock = new ReentrantLock();
    private final BrowserActivityTracker activity;
    private final BrowserHumanHold holds;
    private final BrowserLoginHold loginHold;
    private final BrowserStartupCookies startupCookies;
    /** 중계가 다른 전이를 기다리는 동안 쉬는 함수다. 시험이 바꿔 끼워 그 사이에 줄을 바꾼다. */
    Consumer<Duration> sleeper = UserBrowserService::sleep;


    /** 프로필 디렉터리 이름이다. 첨부 디렉터리 키와 같은 계산이지만 루트가 다르다. */
    public static String profileKey(Long userId) {
        return Sha256.hex("u" + userId);
    }


    /** 기능이 켜져 있는가. 꺼져 있으면 상태 조회 말고 모든 쓰기가 {@code BROWSER_DISABLED} 다. */
    public boolean enabled() {
        return properties.current().enabled();
    }


    /** 자동 중지까지의 유휴 시간이다. 화면이 안내 문구에 쓴다. */
    public Duration idleTimeout() {
        return properties.current().idleTimeout();
    }


    /** 관리자 목록이다. 모든 브라우저를 번호 순으로 돌려준다. */
    public List<UserBrowserSnapshot> list() {
        return browsers.findAllByOrderByIdAsc().stream().map(UserBrowserSnapshot::of).toList();
    }


    public Optional<UserBrowserSnapshot> get(Long userId) {
        return browsers.findByUserId(userId).map(UserBrowserSnapshot::of);
    }


    /** 브라우저를 만든다. 남은 프로필 디렉터리를 비우고 새로 만든 뒤 {@code STOPPED} 로 저장한다. 이미 있으면 {@code BROWSER_EXISTS} 다. */
    public UserBrowserSnapshot create(Long userId) {
        requireEnabled();
        if (browsers.findByUserId(userId).isPresent()) {
            throw new ApiException(ErrorCode.BROWSER_EXISTS, "user browser already exists");
        }
        String key = profileKey(userId);
        // 줄이 없는데 디렉터리가 남아 있으면 지우다 만 프로필이다. 남은 쿠키로 로그인된 채 켜지지 않게 비운다
        profiles.delete(key);
        profiles.ensure(key);
        try {
            return UserBrowserSnapshot.of(browsers.saveAndFlush(UserBrowser.create(userId, key, clock.instant())));
        } catch (DataIntegrityViolationException ex) {
            throw new ApiException(ErrorCode.BROWSER_EXISTS, "user browser already exists", ex);
        }
    }


    /** 브라우저를 켠다. 이미 켜져 있으면 쿠키 삭제 대기가 없을 때 그대로 돌려준다. */
    public UserBrowserSnapshot start(Long userId) {
        requireEnabled();
        UserBrowser browser = loginHold.exclusive(userId, () -> beginStart(userId));
        return browser.status() == UserBrowserStatus.RUNNING ? UserBrowserSnapshot.of(browser) : launch(browser);
    }


    private UserBrowser beginStart(Long userId) {
        UserBrowser current = owned(userId);
        clearFailedContainer(current);
        if (current.status() == UserBrowserStatus.RUNNING && startupCookies.pending(userId)) {
            halt(current);
        }
        startLock.lock();
        try {
            UserBrowser browser = owned(userId);
            if (browser.status() == UserBrowserStatus.RUNNING) {
                return browser;
            }
            // 자기 줄의 다른 전이가 진행 중이다. 세기 전에 거절해야 BROWSER_CAPACITY 가 아니라 기다릴 수 있는 BROWSER_BUSY 가 된다
            if (browser.status() == UserBrowserStatus.STARTING || browser.status() == UserBrowserStatus.STOPPING) {
                throw new ApiException(ErrorCode.BROWSER_BUSY, "user browser is changing");
            }
            // 끄다 실패해 컨테이너가 남은 FAILED 도 돌고 있을 수 있어 함께 센다
            long running = browsers.countByStatusIn(COUNTED)
                + browsers.countByStatusAndContainerIdIsNotNull(UserBrowserStatus.FAILED);
            if (running >= properties.current().maxRunning()) {
                throw new ApiException(ErrorCode.BROWSER_CAPACITY, "too many browsers are running");
            }
            browser.beginStart(clock.instant());
            return save(browser);
        } finally {
            startLock.unlock();
        }
    }


    public UserBrowserSnapshot stop(Long userId) {
        requireEnabled();
        return UserBrowserSnapshot.of(halt(owned(userId)));
    }


    /** 관리자가 그 번호의 브라우저를 끈다. */
    public UserBrowserSnapshot stopById(Long id) {
        requireEnabled();
        return UserBrowserSnapshot.of(halt(byId(id)));
    }


    /** 자동 중지다. 줄을 다시 읽어 아직 켜져 있고 유휴 기준 시각보다 오래 쓰지 않았을 때만 읽은 버전으로 멈추고 참을 돌려준다. 후보를 읽은 뒤 활동이 기록됐으면 멈추지 않는다. 다시 읽은 뒤에 기록됐으면 낙관적 잠금이 걸려 {@code BROWSER_BUSY} 다. */
    public boolean stopIfIdle(Long id, Instant cutoff) {
        requireEnabled();
        Optional<UserBrowser> idle = browsers.findById(id)
            .filter(browser -> browser.status() == UserBrowserStatus.RUNNING)
            .filter(browser -> browser.lastActiveAt() == null || browser.lastActiveAt().isBefore(cutoff));
        idle.ifPresent(this::halt);
        return idle.isPresent();
    }


    /** 끈 뒤 프로필 디렉터리와 줄을 지운다. 로그인이 모두 풀린다. */
    public void delete(Long userId) {
        requireEnabled();
        remove(owned(userId));
    }


    /** 관리자가 그 번호의 브라우저를 지운다. */
    public void deleteById(Long id) {
        requireEnabled();
        remove(byId(id));
    }


    /** 화면 입력이나 중계 통신이 있었다. 켜져 있을 때만 마지막 활동 시각을 1분에 한 번까지 쓴다. 1분 안이면 DB 를 읽지 않고, 다른 전이와 겹쳐 저장하지 못하면 이번 기록은 버린다. */
    public void touch(Long userId) {
        activity.touch(userId);
    }


    /** 진입점({@link UserBrowserRevival#ensureUsable})이 켜 둔 브라우저에 로그인 화면을 열고 앞의 화면은 닫는다. 탭에 붙지 못했으면 {@code BROWSER_START_FAILED} 다. 활동은 열기 전에 기록한다. */
    public void openScreen(Long userId, BrowserEndpoint endpoint, String url, BrowserScreenSink sink) {
        touch(userId);
        screens.open(endpoint.browserId(), userId, endpoint.cdp(), url, sink);
    }


    /**
     * 쓸 브라우저를 켜 둔다. 진입점({@link UserBrowserRevival})만 부른다. 없으면 만들고 꺼져 있으면 켠다. 다른 전이가 진행 중이면 {@code start-timeout} 까지 0.5초마다 줄을 다시 읽는다.
     *
     * @throws ApiException 동시 수가 찼으면 {@code BROWSER_CAPACITY}, 켜지 못했거나 CDP 주소가 없으면 {@code BROWSER_START_FAILED},
     * 기다려도 {@code RUNNING} 이 되지 않으면 {@code BROWSER_BUSY}
     */
    public BrowserEndpoint ensureRunning(Long userId) {
        requireEnabled();
        // 확인과 만들기를 한 잠금에 묶는다. 함께 온 중계 요청이 이긴 쪽의 프로필 디렉터리를 지우지 않는다
        startLock.lock();
        try {
            if (browsers.findByUserId(userId).isEmpty()) {
                create(userId);
            }
        } catch (ApiException ex) {
            // 잠금 밖의 API 만들기가 먼저 만들었다. 그 줄을 켠다
            if (ex.code() != ErrorCode.BROWSER_EXISTS) {
                throw ex;
            }
        } finally {
            startLock.unlock();
        }
        UserBrowser running = awaitRunning(userId);
        URI address = Optional.ofNullable(running.containerId())
            .flatMap(runtime::cdpAddress)
            .orElseThrow(() -> new ApiException(ErrorCode.BROWSER_START_FAILED, "user browser has no cdp address"));
        return new BrowserEndpoint(running.id(), address);
    }


    /** 줄이 {@code RUNNING} 이 될 때까지 켜거나 기다린다. 자기 줄이 {@code STARTING} 이나 {@code STOPPING} 이면 {@code start} 를 부르지 않고 기다린다. 읽은 뒤에 다른 요청이 그 전이를 시작했으면 {@code start} 가 {@code BROWSER_BUSY} 를 던지므로 그때도 기다린다. */
    private UserBrowser awaitRunning(Long userId) {
        Instant deadline = clock.instant().plus(properties.current().startTimeout());
        ApiException busy = null;
        while (true) {
            UserBrowser browser = owned(userId);
            UserBrowserStatus status = browser.status();
            if (status == UserBrowserStatus.RUNNING && !startupCookies.pending(userId)) {
                return browser;
            }
            if (status != UserBrowserStatus.STARTING && status != UserBrowserStatus.STOPPING) {
                try {
                    start(userId);
                    continue;
                } catch (ApiException ex) {
                    if (ex.code() != ErrorCode.BROWSER_BUSY) {
                        throw ex;
                    }
                    busy = ex;
                }
            }
            Duration left = Duration.between(clock.instant(), deadline);
            if (left.isNegative() || left.isZero()) {
                throw busy != null ? busy : new ApiException(ErrorCode.BROWSER_BUSY, "user browser is still changing");
            }
            sleeper.accept(left.compareTo(POLL_INTERVAL) < 0 ? left : POLL_INTERVAL);
        }
    }


    /** 요청자의 열린 화면에 입력을 보내고 활동을 기록한다. 열린 화면이 없으면 {@code BROWSER_SCREEN_CLOSED} 다. */
    public void screenInput(Long userId, BrowserScreenInput input) {
        requireEnabled();
        screens.input(userId, input);
        touch(userId);
    }


    /** 컨테이너를 만들어 서비스 열쇠를 넘기고 켠 뒤 준비를 기다린다. 실패하면 컨테이너를 지우고 {@code FAILED} 로 둔다. */
    private UserBrowserSnapshot launch(UserBrowser browser) {
        String containerId = null;
        String failure = START_FAILED;
        try {
            profiles.ensure(browser.profileKey());
            removeLeftovers(browser.profileKey());
            containerId = runtime.create(browser.profileKey());
            service.handKey(browser.profileKey(), containerId);
            runtime.start(containerId);
            Optional<String> notReady = awaitReady(browser, containerId);
            if (notReady.isEmpty()) {
                return UserBrowserSnapshot.of(browser);
            }
            failure = notReady.get();
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_BUSY) {
                // 다른 전이가 이 줄을 먼저 바꿨다. 띄운 컨테이너만 거두고 그 전이의 결과를 둔다
                removeQuietly(containerId, browser.profileKey());
                throw ex;
            }
            log.warn("user browser start failed id={} code={}", browser.id(), ex.code());
        } catch (RuntimeException ex) {
            log.warn("user browser start failed id={} error={}", browser.id(), ex.getClass().getSimpleName());
        }
        removeQuietly(containerId, browser.profileKey());
        browser.markFailed(failure, clock.instant());
        save(browser);
        throw new ApiException(ErrorCode.BROWSER_START_FAILED, "user browser did not start: " + failure);
    }


    /** 두 Chrome 이 같은 프로필을 쓰지 않도록 남은 컨테이너를 먼저 지운다. 지우지 못하면 켜기를 멈춘다. */
    private void removeLeftovers(String profileKey) {
        for (RuntimeContainer container : runtime.list()) {
            if (profileKey.equals(container.profileKey())) {
                runtime.remove(container.id());
            }
        }
    }


    /**
     * 서비스가 서명이 확인되고 동작 목록이 맞는 준비 응답을 주면 아직 {@code STARTING} 인 동안 복원된 탭을 닫고 대기 쿠키를 지운 뒤 열어 준다.
     * 컨테이너가 끝났으면 다 기다리지 않는다. 시간이 지났을 때 서비스의 마지막 답이 맞지 않거나 닿지 못함이면 {@code service_unready} 다.
     */
    private Optional<String> awaitReady(UserBrowser browser, String containerId) {
        Instant deadline = clock.instant().plus(properties.current().startTimeout());
        ServiceState last = null;
        while (true) {
            Optional<URI> address = runtime.cdpAddress(containerId);
            if (address.isPresent()) {
                last = service.state(containerId, address.get(), BrowserUse.AUTOMATION, false);
            }
            if (address.isPresent() && last == ServiceState.READY) {
                service.trim(browser.id(), containerId, address.get());
                // 새 이미지는 읽고 지운다. 옛 이미지는 지우지 않아 여기서 지운다
                service.dropKey(browser.profileKey());
                return loginHold.exclusive(browser.userId(), () -> {
                    startupCookies.clearPending(browser.userId(), address.get());
                    browser.markRunning(containerId, clock.instant());
                    save(browser);
                    holds.restoreKept(browser.userId());
                    return Optional.empty();
                });
            }
            if (address.isEmpty()) {
                // 끝난 컨테이너는 망 주소가 비어 있다. 종료 코드만 남기고 Chrome 의 출력은 남기지 않는다
                OptionalInt exit = runtime.exitCode(containerId);
                if (exit.isPresent()) {
                    log.warn("user browser container exited during start id={} exitCode={}", browser.id(), exit.getAsInt());
                    return Optional.of(START_EXITED);
                }
            }
            Duration left = Duration.between(clock.instant(), deadline);
            if (left.isNegative() || left.isZero()) {
                return Optional.of(last == ServiceState.MISMATCH || last == ServiceState.UNREACHABLE ? SERVICE_UNREADY : START_TIMEOUT);
            }
            sleep(left.compareTo(POLL_INTERVAL) < 0 ? left : POLL_INTERVAL);
        }
    }


    UserBrowser halt(UserBrowser browser) {
        if (browser.status() == UserBrowserStatus.STOPPED) {
            return browser;
        }
        // 화면이 먼저 닫혀야 멈춘 브라우저에 붙은 화면이 남지 않는다
        screens.close(browser.id());
        activity.clear(browser.userId());
        UserBrowser stopping = loginHold.exclusive(browser.userId(), () -> {
            browser.beginStop(clock.instant());
            return save(browser);
        });
        try {
            if (stopping.containerId() != null) {
                runtime.stop(stopping.containerId());
                runtime.remove(stopping.containerId());
            }
            service.dropKey(stopping.profileKey());
        } catch (RuntimeException ex) {
            log.warn("user browser stop failed id={} error={}", stopping.id(), ex.getClass().getSimpleName());
            stopping.markFailed(STOP_FAILED, clock.instant());
            save(stopping);
            throw new ApiException(ErrorCode.BROWSER_STOP_FAILED, "user browser did not stop", ex);
        }
        stopping.markStopped(clock.instant());
        UserBrowser stopped = save(stopping);
        // 끈 브라우저에는 쥘 것이 없다. 끈 뒤에 비워 그 사이 회수가 들어와도 RUNNING 이 아니라 걸리지 않는다
        holds.release(stopped.id(), stopped.userId());
        return stopped;
    }


    /** 서비스가 거듭 죽어 끝난 브라우저의 줄을 읽은 버전으로 {@code FAILED} 로 둔다. 저장한 쪽만 참이고, 그쪽이 화면과 사람 잠금, 컨테이너를 치운다. */
    boolean failService(UserBrowser browser) {
        String containerId = browser.containerId();
        try {
            browser.markServiceFailed(SERVICE_FAILED, clock.instant());
            browsers.saveAndFlush(browser);
        } catch (OptimisticLockingFailureException ex) {
            return false;
        }
        screens.close(browser.id());
        activity.clear(browser.userId());
        holds.release(browser.id(), browser.userId());
        removeQuietly(containerId, browser.profileKey());
        return true;
    }


    /** 끈 줄을 그 버전으로 지운 뒤에 프로필을 지운다. 그 사이 다른 전이가 줄을 바꿨으면 줄과 프로필을 모두 남긴다. 사용자 정리의 {@link UserBrowserPurge} 도 부른다. 이 빈은 프록시가 없어 패키지 안 호출이 그대로 닿는다. */
    void remove(UserBrowser browser) {
        UserBrowser stopped = halt(browser);
        try {
            browsers.delete(stopped);
        } catch (OptimisticLockingFailureException ex) {
            throw new ApiException(ErrorCode.BROWSER_BUSY, "user browser changed concurrently", ex);
        }
        profiles.delete(stopped.profileKey());
    }


    /** 끄다 실패한 줄에 컨테이너가 남아 있으면 켜기 전에 지운다. {@code beginStart} 가 번호를 지우면 그 컨테이너를 다시 찾지 못한다. proxy 가 그 컨테이너를 모르면 지운 것으로 본다. 지우지 못하면 번호를 남긴 채 거절한다. */
    private void clearFailedContainer(UserBrowser browser) {
        if (browser.status() != UserBrowserStatus.FAILED || browser.containerId() == null) {
            return;
        }
        try {
            runtime.remove(browser.containerId());
        } catch (RuntimeException ex) {
            log.warn("user browser leftover removal failed id={} error={}", browser.id(), ex.getClass().getSimpleName());
            throw new ApiException(ErrorCode.BROWSER_STOP_FAILED, "user browser leftover container not removed", ex);
        }
        // 번호를 비워야 동시 수를 셀 때 이미 지운 자기 컨테이너가 들지 않는다
        browser.clearLeftoverContainer(clock.instant());
        save(browser);
    }


    /** 켜다 만 컨테이너와 넘긴 열쇠 파일을 지운다. 남은 컨테이너는 상태 맞추기가 라벨로 찾아 지운다. */
    private void removeQuietly(String containerId, String profileKey) {
        if (containerId == null) {
            return;
        }
        try {
            runtime.remove(containerId);
        } catch (RuntimeException ex) {
            log.warn("user browser container cleanup failed error={}", ex.getClass().getSimpleName());
        }
        service.dropKey(profileKey);
    }


    private UserBrowser save(UserBrowser browser) {
        try {
            return browsers.saveAndFlush(browser);
        } catch (OptimisticLockingFailureException ex) {
            throw new ApiException(ErrorCode.BROWSER_BUSY, "user browser changed concurrently", ex);
        }
    }


    private UserBrowser owned(Long userId) {
        return browsers.findByUserId(userId).orElseThrow(() -> new ApiException(ErrorCode.BROWSER_NOT_FOUND, "no user browser"));
    }


    private UserBrowser byId(Long id) {
        return browsers.findById(id).orElseThrow(() -> new ApiException(ErrorCode.BROWSER_NOT_FOUND, "no user browser"));
    }


    private void requireEnabled() {
        if (!properties.current().enabled()) {
            throw new ApiException(ErrorCode.BROWSER_DISABLED, "user browser is disabled");
        }
    }


    private static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while waiting for the browser", ex);
        }
    }
}

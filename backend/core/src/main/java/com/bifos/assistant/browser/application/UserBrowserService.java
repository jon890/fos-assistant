package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserSeatVacated;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.bifos.assistant.browser.application.dto.BrowserEndpoint;
import com.bifos.assistant.browser.service.application.BrowserImageVersions;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.application.port.BrowserScreenSink;
import com.bifos.assistant.browser.application.dto.UserBrowserSnapshot;
import com.bifos.assistant.browser.domain.BrowserFailureCode;
import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.BrowserServiceLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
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
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;

/**
 * 사용자 브라우저를 만들고 켜고 끄고 지운다. 전이 규칙은 {@link UserBrowser} 가 갖고 이 서비스는 순서와 proxy 호출을 맡는다.
 *
 * <p>상태 저장은 저장소의 짧은 트랜잭션 하나씩이다. proxy 호출과 준비 기다리기는 트랜잭션 밖에서 한다. 같은 줄을 다른 요청이 먼저 바꿨으면 낙관적 잠금이 걸려 {@code BROWSER_BUSY} 다.
 *
 * <p>자리는 {@link BrowserSeats} 가 배정한다. 이 서비스는 배정한 자리의 컨테이너만 켜고, 일이 끝난 자리는 {@link #vacate} 로 컨테이너와 프로필을 지운 뒤 비운다. 동시 수는 배정할 때 센다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UserBrowserService {

    private static final Duration POLL_INTERVAL = Duration.ofMillis(500);

    private final UserBrowserRepository browsers;
    private final BrowserRuntime runtime;
    private final BrowserProfileStore profiles;
    private final BrowserServiceLink service;
    private final LiveProperties<BrowserProperties> properties;
    private final Clock clock;
    private final BrowserScreens screens;
    private final BrowserActivityTracker activity;
    private final ApplicationEventPublisher events;
    private final BrowserLoginHold loginHold;
    private final BrowserImageVersions images;
    /** 중계가 다른 전이를 기다리는 동안 쉬는 함수다. 시험이 바꿔 끼워 그 사이에 줄을 바꾼다. */
    Consumer<Duration> sleeper = UserBrowserService::sleep;


    /** 새 프로필 디렉터리 이름이다. 배정마다 새로 만들어 배정 식별자를 겸한다. 누구의 것인지 이름으로 알 수 없다. */
    static String newProfileKey() {
        return Sha256.hex(UUID.randomUUID().toString());
    }


    /** 기능이 켜져 있는가. 꺼져 있으면 상태 조회 말고 모든 쓰기가 {@code BROWSER_DISABLED} 다. */
    public boolean enabled() {
        return properties.current().enabled();
    }


    /** 자동 중지까지의 유휴 시간이다. 화면이 안내 문구에 쓴다. */
    public Duration idleTimeout() {
        return properties.current().idleTimeout();
    }


    /** 관리자 목록이다. 일이 쓰거나 컨테이너가 남은 자리를 번호 순으로 돌려준다. */
    public List<UserBrowserSnapshot> list() {
        return browsers.findAllByOrderByIdAsc().stream().filter(row -> row.key().isPresent() || row.status() != UserBrowserStatus.STOPPED).map(UserBrowserSnapshot::of).toList();
    }


    /** 그 일이 쓰는 브라우저다. 자리를 받지 않았으면 비어 있다. */
    public Optional<UserBrowserSnapshot> get(BrowserKey browserKey) {
        return browsers.find(browserKey).map(UserBrowserSnapshot::of);
    }


    /** 그 사용자가 로그아웃할 브라우저가 있는가. 일이 쓰는 자리, 끄다 남은 자리와 일마다 나누기 전에 쓰던 프로필을 센다. */
    public boolean used(Long userId) {
        return browsers.findByUserIdOrderBySeatNoAsc(userId).stream()
            .anyMatch(row -> row.key().isPresent() || row.seatNo() == 0 || row.status() != UserBrowserStatus.STOPPED);
    }


    /** 자리를 받은 일의 브라우저를 켠다. 이미 켜져 있으면 그대로 돌려준다. */
    UserBrowserSnapshot start(BrowserKey browserKey) {
        requireEnabled();
        UserBrowser browser = loginHold.exclusive(browserKey, () -> beginStart(browserKey));
        return browser.status() == UserBrowserStatus.RUNNING ? UserBrowserSnapshot.of(browser) : launch(browser);
    }


    private UserBrowser beginStart(BrowserKey browserKey) {
        clearFailedContainer(owned(browserKey));
        UserBrowser browser = owned(browserKey);
        if (browser.status() == UserBrowserStatus.RUNNING) {
            return browser;
        }
        if (browser.status() == UserBrowserStatus.STARTING || browser.status() == UserBrowserStatus.STOPPING) {
            throw new ApiException(ErrorCode.BROWSER_BUSY, "user browser is changing");
        }
        browser.beginStart(clock.instant());
        return save(browser);
    }


    /** 관리자가 그 번호의 브라우저를 끈다. */
    public UserBrowserSnapshot stopById(Long id) {
        requireEnabled();
        return UserBrowserSnapshot.of(halt(byId(id)));
    }


    /**
     * 자동 중지다. 줄을 다시 읽어 아직 켜져 있고 유휴 기준 시각보다 오래 쓰지 않았을 때만, 읽은 버전으로 멈춘다.
     *
     * <p>후보를 읽은 뒤 활동이 기록됐으면 멈추지 않는다. 다시 읽은 뒤에 기록됐으면 낙관적 잠금이 걸려 {@code BROWSER_BUSY} 다.
     *
     * @return 멈췄으면 참
     */
    public boolean stopIfIdle(Long id, Instant cutoff) {
        requireEnabled();
        Optional<UserBrowser> idle = browsers.findById(id)
            .filter(browser -> browser.status() == UserBrowserStatus.RUNNING)
            .filter(browser -> browser.lastActiveAt() == null || browser.lastActiveAt().isBefore(cutoff));
        idle.ifPresent(this::halt);
        return idle.isPresent();
    }


    /** 관리자가 그 번호의 브라우저를 지운다. 쓰던 일이 다시 청하면 새 브라우저를 받는다. */
    public void deleteById(Long id) {
        requireEnabled();
        remove(byId(id));
    }


    /**
     * 그 일이 쓰던 자리를 비운다. 컨테이너를 끄고 프로필을 지운 뒤 일의 키를 지운다. 자리가 없으면 비운 것으로 본다.
     *
     * @throws RuntimeException 끄지 못했거나 프로필을 지우지 못했다. 자리는 그 일의 것으로 남아 상한에 센다. 부르는 쪽이 다시 부른다
     */
    public void vacate(BrowserKey browserKey) {
        browsers.find(browserKey).ifPresent(this::vacate);
        vacated(browserKey);
    }


    private void vacate(UserBrowser browser) {
        UserBrowser stopped = turnOff(browser);
        clearProfile(stopped);
        stopped.vacate(clock.instant());
        save(stopped);
    }


    /**
     * 사람의 답을 기다리며 오래 쓰지 않은 자리를 비운다. 줄을 다시 읽어 아직 그 일의 것이고 {@code cutoff} 뒤에 쓴 적이 없을 때만 비운다.
     *
     * @return 비웠으면 참
     */
    public boolean vacateIfIdle(BrowserKey browserKey, Instant cutoff) {
        requireEnabled();
        Optional<UserBrowser> idle = browsers.find(browserKey).filter(browser -> browser.idleSince(cutoff));
        idle.ifPresent(browser -> vacate(browserKey));
        return idle.isPresent();
    }


    /** 자리를 비웠다고 알린다. 정리 트랜잭션 안이면 알리지 않는다. 차례 줄의 훑기가 비운 자리를 스스로 알아본다. */
    private void vacated(BrowserKey browserKey) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            events.publishEvent(new BrowserSeatVacated(browserKey));
        }
    }


    private void clearProfile(UserBrowser stopped) {
        profiles.keepServiceLogs(stopped.profileKey(), stopped.userId());
        profiles.delete(stopped.profileKey());
    }


    private <T> T exclusive(UserBrowser browser, Supplier<T> action) {
        return browser.key().map(browserKey -> loginHold.exclusive(browserKey, action)).orElseGet(action);
    }


    /** 화면 입력이나 중계 통신이 있었다. 켜져 있을 때만 마지막 활동 시각을 1분에 한 번까지 쓴다. 1분 안이면 DB 를 읽지 않고, 다른 전이와 겹쳐 저장하지 못하면 이번 기록은 버린다. */
    public void touch(BrowserKey browserKey) {
        activity.touch(browserKey);
    }


    /** 진입점({@link UserBrowserRevival#ensureUsable})이 켜 둔 브라우저에 로그인 화면을 열고 앞의 화면은 닫는다. 탭에 붙지 못했으면 {@code BROWSER_START_FAILED} 다. 활동은 열기 전에 기록한다. */
    public void openScreen(BrowserKey browserKey, UUID card, BrowserEndpoint endpoint, BrowserScreenSink sink) {
        UserBrowser browser = browsers.find(browserKey)
            .filter(row -> row.status() == UserBrowserStatus.RUNNING && row.id().equals(endpoint.browserId()))
            .filter(row -> row.containerId() != null && row.containerId().equals(endpoint.containerId()))
            .filter(row -> runtime.cdpAddress(row.containerId()).filter(endpoint.cdp()::equals).isPresent())
            .orElseThrow(() -> new ApiException(ErrorCode.BROWSER_START_FAILED, "browser changed before screen open"));
        touch(browserKey);
        screens.open(browser.id(), browserKey, card, new BrowserScreenLink.Target(browser.containerId(), endpoint.cdp()), sink);
    }


    /** 자리를 받은 일의 브라우저를 켜 둔다. 진입점({@link UserBrowserRevival})만 부른다. 다른 전이가 진행 중이면 {@code start-timeout} 까지 0.5초마다 줄을 다시 읽는다. 자리를 받지 않았거나 기다려도 {@code RUNNING} 이 되지 않으면 {@code BROWSER_BUSY}, 켜지 못했거나 CDP 주소가 없으면 {@code BROWSER_START_FAILED} 다. */
    BrowserEndpoint ensureRunning(BrowserKey browserKey) {
        requireEnabled();
        return awaitEndpoint(browserKey);
    }


    /** 이미 있던 브라우저가 교체 중이면 켜질 때까지 기다린다. 삭제된 브라우저를 다시 만들지 않는다. */
    BrowserEndpoint awaitEndpoint(BrowserKey browserKey) {
        UserBrowser running = awaitRunning(browserKey);
        Optional<URI> address = Optional.ofNullable(running.containerId()).flatMap(runtime::cdpAddress);
        if (address.isEmpty()) {
            // 줄을 읽고 주소를 얻는 사이에 다른 호출이 컨테이너를 지웠으면 새 컨테이너를 한 번 기다린다.
            UserBrowser current = owned(browserKey);
            if (current.status() != UserBrowserStatus.RUNNING || !Objects.equals(current.containerId(), running.containerId())) {
                running = awaitRunning(browserKey);
                address = Optional.ofNullable(running.containerId()).flatMap(runtime::cdpAddress);
            }
        }
        URI cdp = address.orElseThrow(() -> new ApiException(ErrorCode.BROWSER_START_FAILED, "user browser has no cdp address"));
        return new BrowserEndpoint(running.id(), cdp, running.containerId());
    }


    /** 줄이 {@code RUNNING} 이 될 때까지 켜거나 기다린다. 자기 줄이 {@code STARTING} 이나 {@code STOPPING} 이면 {@code start} 를 부르지 않고 기다린다. 읽은 뒤에 다른 요청이 그 전이를 시작했으면 {@code start} 가 잠금 안에서 다시 읽어 {@code BROWSER_BUSY} 를 던지므로 그때도 기다린다. 제한 시간이 지났으면 끝내기 전에 한 번 더 읽는다. */
    private UserBrowser awaitRunning(BrowserKey browserKey) {
        Instant deadline = clock.instant().plus(properties.current().startTimeout());
        ApiException busy = null;
        while (true) {
            UserBrowser browser = owned(browserKey);
            UserBrowserStatus status = browser.status();
            if (status == UserBrowserStatus.RUNNING) {
                return browser;
            }
            if (status != UserBrowserStatus.STARTING && status != UserBrowserStatus.STOPPING) {
                try {
                    start(browserKey);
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
                // 마감으로 끝내기 전에 한 번 더 읽는다. 저장이 길어져도 그 사이 RUNNING 이 된 줄을 본다
                UserBrowser latest = owned(browserKey);
                if (latest.status() == UserBrowserStatus.RUNNING) {
                    return latest;
                }
                throw busy != null ? busy : new ApiException(ErrorCode.BROWSER_BUSY, "user browser is still changing");
            }
            sleeper.accept(left.compareTo(POLL_INTERVAL) < 0 ? left : POLL_INTERVAL);
        }
    }


    /** 원격 화면이 이미 받은 입력을 브라우저가 처리할 때까지 기다린다. */
    void awaitScreenInputs(BrowserKey browserKey) {
        screens.awaitInputs(browserKey);
    }


    /** 요청자가 그 카드로 연 화면에 입력을 보내고 활동을 기록한다. 열린 화면이 없으면 {@code BROWSER_SCREEN_CLOSED} 다. */
    public void screenInput(Long userId, UUID card, BrowserScreenInput input) {
        requireEnabled();
        touch(screens.input(userId, card, input));
    }


    /** 컨테이너를 만들어 서비스 열쇠를 넘기고 켠 뒤 준비를 기다린다. 실패하면 컨테이너를 지우고 {@code FAILED} 로 둔다. */
    private UserBrowserSnapshot launch(UserBrowser browser) {
        String containerId = null;
        String failure = BrowserFailureCode.START_FAILED;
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
     * 서비스가 서명이 확인되고 동작 목록이 맞는 준비 응답을 주면(commit 만 다른 응답도 같다) 아직 {@code STARTING} 인 동안 복원된 탭을 닫고 대기 쿠키를 지운 뒤 열어 준다.
     * 컨테이너가 끝났으면 다 기다리지 않는다. 시간이 지났을 때 서비스의 마지막 답이 맞지 않거나 닿지 못함이면 {@code service_unready} 다.
     */
    private Optional<String> awaitReady(UserBrowser browser, String containerId) {
        Instant deadline = clock.instant().plus(properties.current().startTimeout());
        ServiceState last = null;
        while (true) {
            Optional<URI> address = runtime.cdpAddress(containerId);
            if (address.isPresent()) {
                last = service.state(containerId, address.get(), BrowserUse.STARTUP, false);
            }
            if (address.isPresent() && last == ServiceState.STALE) {
                // 새로 켠 브라우저가 이미 다른 commit 을 알린다. 지금 태그의 이미지가 그렇다. 켜기는 막지 않고 운영 배포 검사가 알아채게 둔다
                log.warn("user browser started with unexpected image commit id={}", browser.id());
                images.startedStale(containerId);
            }
            if (address.isPresent() && (last == ServiceState.READY || last == ServiceState.STALE)) {
                service.trim(browser.id(), containerId, address.get());
                // 끝내 붙지 않아도 켜기를 실패로 두지 않는다. 원격 화면은 서비스가 붙지 않아도 보인다
                if (!service.awaitAttached(containerId, address.get(), () -> Duration.between(clock.instant(), deadline), POLL_INTERVAL, sleeper)) {
                    log.warn("user browser service did not attach during start id={}", browser.id());
                }
                service.dropKey(browser.profileKey());
                return exclusive(browser, () -> {
                    browser.markRunning(containerId, clock.instant());
                    save(browser);
                    return Optional.empty();
                });
            }
            if (address.isEmpty()) {
                // 끝난 컨테이너는 망 주소가 비어 있다. 종료 코드만 남기고 Chrome 의 출력은 남기지 않는다
                OptionalInt exit = runtime.exitCode(containerId);
                if (exit.isPresent()) {
                    log.warn("user browser container exited during start id={} exitCode={}", browser.id(), exit.getAsInt());
                    return Optional.of(BrowserFailureCode.START_EXITED);
                }
            }
            Duration left = Duration.between(clock.instant(), deadline);
            if (left.isNegative() || left.isZero()) {
                return Optional.of(last == ServiceState.MISMATCH || last == ServiceState.UNREACHABLE ? BrowserFailureCode.SERVICE_UNREADY : BrowserFailureCode.START_TIMEOUT);
            }
            sleep(left.compareTo(POLL_INTERVAL) < 0 ? left : POLL_INTERVAL);
        }
    }


    UserBrowser halt(UserBrowser browser) {
        if (browser.status() == UserBrowserStatus.STOPPED) {
            return browser;
        }
        UserBrowser stopped = turnOff(browser);
        stopped.key().ifPresent(this::ownerChanged);
        return stopped;
    }


    /** 끈다. 주인이 바뀌었다고 알리지 않는다. 자리를 비우는 쪽은 비운 뒤에 {@link BrowserSeatVacated} 로 한 번만 알린다. */
    private UserBrowser turnOff(UserBrowser browser) {
        if (browser.status() == UserBrowserStatus.STOPPED) {
            return browser;
        }
        // 화면이 먼저 닫혀야 멈춘 브라우저에 붙은 화면이 남지 않는다
        screens.close(browser.id());
        browser.key().ifPresent(activity::clear);
        UserBrowser stopping = exclusive(browser, () -> {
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
            stopping.markFailed(BrowserFailureCode.STOP_FAILED, clock.instant());
            save(stopping);
            throw new ApiException(ErrorCode.BROWSER_STOP_FAILED, "user browser did not stop", ex);
        }
        stopping.markStopped(clock.instant());
        return save(stopping);
    }


    /**
     * 서비스가 거듭 죽어 끝난 브라우저의 줄을 읽은 버전으로 {@code FAILED} 로 둔다. 저장한 쪽만 참이다. 부른 쪽이 사용자 잠금 안에서 줄이 읽은 그대로인지 본 뒤에 부른다.
     * 화면은 저장 전에 치운다. 저장 뒤에 치우면 그사이 켠 새 브라우저의 것을 건드린다. 같은 까닭으로 열쇠 파일은 지우지 않고, 끝난 컨테이너는 부른 쪽이 그 번호로 지운다.
     */
    boolean failService(UserBrowser browser) {
        screens.close(browser.id());
        browser.key().ifPresent(browserKey -> {
            activity.clear(browserKey);
            ownerChanged(browserKey);
        });
        try {
            browser.markServiceFailed(BrowserFailureCode.SERVICE_FAILED, clock.instant());
            browsers.saveAndFlush(browser);
            return true;
        } catch (OptimisticLockingFailureException ex) {
            return false;
        }
    }


    /**
     * 끈 줄을 그 버전으로 지운 뒤에 프로필을 지운다. 그 사이 다른 전이가 줄을 바꿨으면 줄과 프로필을 모두 남긴다.
     *
     * <p>사용자 정리의 {@link UserBrowserPurge} 도 부른다. 이 빈은 프록시가 없어 패키지 안 호출이 그대로 닿는다.
     */
    void remove(UserBrowser browser) {
        Optional<BrowserKey> browserKey = browser.key();
        UserBrowser stopped = turnOff(browser);
        clearProfile(stopped);
        try {
            browsers.delete(stopped);
        } catch (OptimisticLockingFailureException ex) {
            throw new ApiException(ErrorCode.BROWSER_BUSY, "user browser changed concurrently", ex);
        }
        browserKey.ifPresent(this::vacated);
    }


    /**
     * 끄다 실패한 줄에 컨테이너가 남아 있으면 켜기 전에 지운다. {@code beginStart} 가 번호를 지우면 그 컨테이너를 다시 찾지 못한다.
     *
     * <p>proxy 가 그 컨테이너를 모르면 지운 것으로 본다. 지우지 못하면 번호를 남긴 채 거절한다.
     */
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


    private UserBrowser owned(BrowserKey browserKey) {
        return browsers.find(browserKey).orElseThrow(() -> new ApiException(ErrorCode.BROWSER_BUSY, "no browser seat for this work"));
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


    /** 꺼져서 주인이 바뀌었다고 알린다. 실패해도 다음 탭 확인과 훑기가 다시 읽는다. */
    private void ownerChanged(BrowserKey browserKey) {
        try {
            events.publishEvent(new BrowserOwnerChanged(browserKey));
        } catch (RuntimeException ex) {
            log.warn("browser owner changed event failed userId={} kind={}", browserKey.userId(), ex.getClass().getSimpleName());
        }
    }
}

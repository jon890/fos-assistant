package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserSeat;
import java.util.function.Predicate;
import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.application.port.BrowserScreenSink;
import com.bifos.assistant.browser.application.port.BrowserScreenWatch;
import com.bifos.assistant.browser.domain.BrowserRemoteScreen;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.FailureCause;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.function.Supplier;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** 브라우저마다 열린 로그인 화면 하나를 갖는 JVM 메모리 등록부다. 화면마다 도는 예약은 스케줄러 하나로 돈다. */
@Slf4j
@Component
public class BrowserScreens implements AutoCloseable {

    private static final Duration TAB_INTERVAL = Duration.ofSeconds(2);
    // 끊긴 받는 쪽을 알아보려고 주석 줄을 보내는 간격이다
    private static final Duration HEARTBEAT = Duration.ofSeconds(15);
    private final BrowserRemoteScreen remote;
    private final BackgroundTasks background;
    private final BrowserUsage usage;
    private final BrowserAgentTabs agentTabs;
    private final BrowserOwnership owners;
    // 화면을 열 때마다 읽는다. 운영 설정을 바꾸면 다음 화면부터 적용된다
    private final Supplier<Duration> timeout;
    private final Duration tabInterval;
    private final ScheduledThreadPoolExecutor scheduler;
    private final Map<Long, BrowserScreenSession> screens = new ConcurrentHashMap<>();
    private final List<BrowserScreenWatch> watches = new CopyOnWriteArrayList<>();


    @Autowired
    public BrowserScreens(
        BrowserRemoteScreen remote,
        BackgroundTasks background,
        BrowserUsage usage,
        BrowserAgentTabs agentTabs,
        BrowserOwnership owners,
        LiveProperties<BrowserProperties> properties) {
        this(remote, background, usage, agentTabs, owners, () -> properties.current().screenTimeout(), TAB_INTERVAL);
    }


    BrowserScreens(
        BrowserRemoteScreen remote,
        BackgroundTasks background,
        BrowserUsage usage,
        BrowserAgentTabs agentTabs,
        BrowserOwnership owners,
        Supplier<Duration> timeout,
        Duration tabInterval) {
        this.remote = remote;
        this.background = background;
        this.usage = usage;
        this.agentTabs = agentTabs;
        this.owners = owners;
        this.timeout = timeout;
        this.tabInterval = tabInterval;
        this.scheduler = new ScheduledThreadPoolExecutor(
            1, Thread.ofPlatform().daemon().name("browser-screen-", 0).factory());
        this.scheduler.setRemoveOnCancelPolicy(true);
        agentTabs.onChange(this::changed);
    }


    /**
     * 지금 탭에 화면을 열고 앞의 화면은 닫는다. 탭에 붙지 못했거나 여는 알림을 받은 쪽이 실패하면 화면을 닫고 {@code BROWSER_START_FAILED} 다.
     *
     * @param card 화면을 넘긴 카드의 공개 번호
     */
    public void open(Long browserId, BrowserSeat seat, UUID card, Target target, BrowserScreenSink sink) {
        Long userId = seat.userId();
        BrowserScreenSession session = new BrowserScreenSession(
            browserId, userId, card, remote, usage.open(browserId), sink, agentTabs, scheduler, this::forget,
            new BrowserScreenHold(owners, seat, card), background);
        BrowserScreenSession previous = screens.put(browserId, session);
        if (previous != null) {
            previous.close(BrowserScreenSession.REPLACED);
            if (!Objects.equals(previous.card(), card)) {
                tellClosed(previous);
            }
        }
        try {
            if (card != null) {
                watches.forEach(watch -> watch.opened(userId, card));
            }
            session.start(target, timeout.get(), tabInterval, HEARTBEAT);
        } catch (RuntimeException ex) {
            log.warn("browser screen could not open id={} error={}", browserId, FailureCause.trace(ex));
            session.close(null);
            throw new ApiException(ErrorCode.BROWSER_START_FAILED, "browser screen could not open");
        }
    }


    /** 요청자가 그 카드로 연 화면에만 입력을 보낸다. 다른 카드로 다시 열었거나 열린 화면이 없으면 {@code BROWSER_SCREEN_CLOSED} 다. */
    public void input(Long userId, UUID card, BrowserScreenInput input) {
        screens.values().stream()
            .filter(session -> session.userId().equals(userId) && session.card().equals(card) && !session.closed())
            .findFirst()
            .orElseThrow(() -> new ApiException(ErrorCode.BROWSER_SCREEN_CLOSED, "no open browser screen"))
            .input(input);
    }


    /** 주인 변경 뒤 조작을 시작하기 전에 부른다. 줄의 잠금 밖에서 확인한다. */
    public void awaitInputs(Long userId) {
        screens.values().stream().filter(session -> session.userId().equals(userId)).forEach(session -> session.awaitInputs());
    }


    /** {@link #awaitInputs} 와 같되 그 브라우저의 화면만 기다린다. */
    public void awaitInputsOf(Long browserId) {
        Optional.ofNullable(screens.get(browserId)).ifPresent(BrowserScreenSession::awaitInputs);
    }


    private void changed(Long browserId, boolean taking) {
        BrowserScreenSession session = screens.get(browserId);
        if (session != null) {
            if (taking) {
                session.awaitInputs();
            } else {
                session.updateClaim(false);
            }
        }
    }


    /** 그 사용자의 열린 화면 가운데 화면을 넘긴 카드가 끝난 것을 닫는다. {@code open} 은 그 카드가 아직 열려 있는지 답한다. */
    public void closeFinished(Long userId, Predicate<UUID> open) {
        screens.values().stream().filter(session -> session.userId().equals(userId) && !session.closed() && !open.test(session.card()))
            .forEach(BrowserScreens::finish);
    }


    /** 사람이 보낸 마지막 입력의 처리를 잠깐 기다린 뒤 닫는다. 비서의 조작이 그 입력과 겹치지 않게 한다. 확인 창이 떠 확인이 오지 않으면 그대로 닫는다. */
    private static void finish(BrowserScreenSession session) {
        try {
            session.awaitInputs();
        } catch (ApiException ex) {
            log.debug("browser screen closed with a pending input code={}", ex.code());
        } finally {
            session.close(BrowserScreenSession.STOPPED);
        }
    }


    /** 그 브라우저에 열린 화면이 있는가. */
    public boolean isOpen(Long browserId) {
        return screens.containsKey(browserId);
    }


    /** 그 사용자가 지금 그 카드의 화면을 보고 있는가. */
    public boolean viewing(Long userId, UUID card) {
        return screens.values().stream().anyMatch(session -> session.userId().equals(userId) && card.equals(session.card()) && !session.closed());
    }


    /** 카드의 화면이 열리고 닫힐 때마다 알릴 곳을 등록한다. */
    public void watch(BrowserScreenWatch watch) {
        watches.add(watch);
    }


    /** 이미 닫힌 화면은 되돌릴 수 없어, 받은 쪽이 실패하면 로그만 남긴다. */
    private void tellClosed(BrowserScreenSession session) {
        if (session.card() == null) {
            return;
        }
        for (BrowserScreenWatch watch : watches) {
            try {
                watch.closed(session.userId(), session.card());
            } catch (RuntimeException ex) {
                log.warn("browser screen watch failed id={} kind={}", session.browserId(), ex.getClass().getSimpleName());
            }
        }
    }


    /** 브라우저를 멈추기 전에 그 화면을 닫는다. 받는 쪽에 {@code closed}({@code stopped})를 보낸다. */
    public void close(Long browserId) {
        BrowserScreenSession session = screens.get(browserId);
        if (session != null) {
            session.close(BrowserScreenSession.STOPPED);
        }
    }


    /** 끌 때 모든 화면을 닫고 스케줄러를 멈춘다. */
    @Override
    public void close() {
        List.copyOf(screens.values()).forEach(session -> session.close(BrowserScreenSession.STOPPED));
        scheduler.shutdownNow();
    }


    private void forget(BrowserScreenSession session) {
        if (screens.remove(session.browserId(), session)) {
            tellClosed(session);
        }
    }
}

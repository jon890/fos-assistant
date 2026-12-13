package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserScreenInput;
import com.bifos.assistant.browser.application.port.BrowserScreenSink;
import com.bifos.assistant.browser.domain.BrowserRemoteScreen;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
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
    private final BrowserCurrentScreen currentScreen;
    private final BrowserUsage usage;
    private final BrowserAgentTabs agentTabs;
    private final BrowserOwnership owners;
    // 화면을 열 때마다 읽는다. 운영 설정을 바꾸면 다음 화면부터 적용된다
    private final Supplier<Duration> timeout;
    private final Duration tabInterval;
    private final ScheduledThreadPoolExecutor scheduler;
    private final Map<Long, BrowserScreenSession> screens = new ConcurrentHashMap<>();
    private final Set<Long> returning = ConcurrentHashMap.newKeySet();


    @Autowired
    public BrowserScreens(
        BrowserRemoteScreen remote,
        BackgroundTasks background,
        BrowserUsage usage,
        BrowserAgentTabs agentTabs,
        BrowserOwnership owners,
        LiveProperties<BrowserProperties> properties,
        BrowserCurrentScreen currentScreen) {
        this(remote, background, usage, agentTabs, owners, () -> properties.current().screenTimeout(), TAB_INTERVAL, currentScreen);
    }


    BrowserScreens(
        BrowserRemoteScreen remote,
        BackgroundTasks background,
        BrowserUsage usage,
        BrowserAgentTabs agentTabs,
        BrowserOwnership owners,
        Supplier<Duration> timeout,
        Duration tabInterval,
        BrowserCurrentScreen currentScreen) {
        this.currentScreen = currentScreen;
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


    /** 지금 탭에 화면을 열고 앞의 화면은 닫는다. 탭에 붙지 못했으면 {@code BROWSER_START_FAILED} 다. */
    public void open(Long browserId, Long userId, Target target, String url, BrowserScreenSink sink) {
        BrowserScreenSession session = new BrowserScreenSession(
            browserId, userId, remote, currentScreen, usage.open(browserId), sink, agentTabs, scheduler, this::forget,
            new BrowserScreenHold(owners, userId), background, () -> returning.contains(userId));
        BrowserScreenSession previous = screens.put(browserId, session);
        if (previous != null) {
            previous.close(BrowserScreenSession.REPLACED);
        }
        try {
            session.start(target, url, timeout.get(), tabInterval, HEARTBEAT);
        } catch (RuntimeException ex) {
            String error = ex.getClass().getSimpleName();
            log.warn("browser screen could not attach id={} error={}", browserId, error);
            session.close(null);
            throw new ApiException(ErrorCode.BROWSER_START_FAILED, "browser screen could not attach");
        }
    }


    /** 요청자의 열린 화면에만 입력을 보낸다. 열린 화면이 없으면 {@code BROWSER_SCREEN_CLOSED} 다. */
    public void input(Long userId, BrowserScreenInput input) {
        screens.values().stream()
            .filter(session -> session.userId().equals(userId) && !session.closed())
            .findFirst()
            .orElseThrow(() -> new ApiException(ErrorCode.BROWSER_SCREEN_CLOSED, "no open browser screen"))
            .input(input);
    }


    /** 사람 차지를 놓기 전에 확인한다. 기다리는 동안 다시 연 화면도 이 사용자의 새 입력을 받지 않는다. */
    public void giveBack(Long userId, Runnable release) {
        if (!returning.add(userId)) {
            throw new ApiException(ErrorCode.BROWSER_BUSY, "브라우저를 돌려주는 중이에요. 잠시 기다려 주세요.");
        }
        try {
            awaitInputs(userId, true);
            release.run();
        } finally {
            returning.remove(userId);
        }
    }


    /** 주인 변경 뒤 조작을 시작하기 전에 부른다. 줄의 잠금 밖에서 확인한다. */
    public void awaitInputs(Long userId) {
        awaitInputs(userId, false);
    }


    private void awaitInputs(Long userId, boolean givingBack) {
        screens.values().stream().filter(session -> session.userId().equals(userId)).forEach(session -> session.awaitInputs(givingBack));
    }


    private void changed(Long browserId, boolean taking) {
        BrowserScreenSession session = screens.get(browserId);
        if (session != null) {
            if (taking) {
                session.awaitInputs(false);
            } else {
                session.updateClaim(false);
            }
        }
    }


    /** 그 브라우저에 열린 화면이 있는가. */
    public boolean isOpen(Long browserId) {
        return screens.containsKey(browserId);
    }


    /** 브라우저를 멈추기 전에 그 화면을 닫는다. 받는 쪽에 {@code closed}({@code stopped})를 보낸다. */
    public void close(Long browserId) {
        currentScreen.forget(browserId);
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
        screens.remove(session.browserId(), session);
    }
}

package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.application.BrowserCurrentScreen;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import java.time.Instant;
import org.springframework.context.ApplicationContext;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** 차례 줄을 잠그지 않고 브라우저의 인계 시각을 기록하고 창을 정리한다. */
@Component
@RequiredArgsConstructor
public class BrowserScreenLifecycle {
    private final UserBrowserRepository browsers;
    private final BrowserRuntime runtime;
    private final BrowserCurrentScreen screens;
    private final BrowserLoginHold login;
    private final BrowserHumanCharge charge;
    private final ApplicationContext context;
    private final ObjectProvider<BrowserScreens> remote;
    private final TransactionTemplate transactions;

    private final LiveProperties<BrowserProperties> properties;
    private final Map<BrowserSeat, Instant> firstPass = new ConcurrentHashMap<>();


    void awaitInputs(BrowserSeat seat) {
        browsers.findSeat(seat).ifPresent(browser -> remote.getObject().awaitInputsOf(browser.id()));
    }


    boolean remoteOpen(BrowserSeat seat) {
        return browsers.findSeat(seat).map(browser -> remote.getObject().isOpen(browser.id())).orElse(false);
    }


    boolean pass(BrowserSeat seat, Instant now) {
        Instant written = now.truncatedTo(ChronoUnit.MICROS);
        boolean changed = Boolean.TRUE.equals(transactions.execute(status -> running(seat).map(browser -> browsers.passScreen(seat.userId(), seat.no(), UserBrowserStatus.RUNNING, browser.startedAt(), written) == 1).orElse(false)));
        if (changed) {
            firstPass.merge(seat, written, (a, b) -> a.isBefore(b) ? a : b);
        }
        return changed;
    }


    /**
     * 그 일이 준비한 화면을 그사이 다른 일이 썼으면 이어 갈 실행에 줄 안내다.
     *
     * @param seat 그 일이 쓰는 자리. 자리를 잃었으면 비었다. 그때는 어느 자리든 넘어간 때를 본다. 이 일이 쓰던 자리도 그 가운데 있다
     */
    Optional<String> resumeNote(Long userId, Optional<BrowserSeat> seat, Instant observedAt) {
        if (observedAt == null) {
            return Optional.empty();
        }
        return browsers.findByUserIdOrderBySeatNoAsc(userId).stream().filter(browser -> seat.isEmpty() || seat.get().equals(browser.seat()))
            .filter(browser -> browser.screenPassedAt() != null && browser.screenPassedAt().isAfter(observedAt)).findFirst()
            .map(browser -> browser.screenPassedAt().equals(firstPass.get(browser.seat())) && observedAt.isBefore(Instant.ofEpochMilli(context.getStartupDate()))
                ? "서버가 다시 시작되어 앞서 준비한 화면을 다시 확인해야 해요."
                : "그사이 다른 작업이 브라우저 화면을 썼어요. 지금 화면을 다시 확인해야 해요.");
    }


    boolean passHeld(BrowserSeat seat, Instant now) {
        return login.exclusive(seat.userId(), () -> !login.held(seat) && !remoteOpen(seat) && pass(seat, now));
    }


    /** 딸린 창을 상한에 맞춘다. 일 끝이 아닌 맞추기는 서비스가 넘는 만큼만 닫는다. */
    void enforceLimit(BrowserSeat seat) {
        trim(seat, false);
    }


    void trim(BrowserSeat seat, boolean finishing) {
        login.exclusive(seat.userId(), () -> {
            if (!login.held(seat) && !charge.read(seat.userId()).seat(seat.no()).human()) {
                running(seat).filter(browser -> browser.browserRef() != null && runtime.locate(browser.browserRef())).ifPresent(browser -> screens.trim(browser, properties.current().attachedWindowMax(), login.guarded(seat), finishing));
            }
            return null;
        });
    }


    private Optional<UserBrowser> running(BrowserSeat seat) {
        return browsers.findSeat(seat).filter(browser -> browser.status() == UserBrowserStatus.RUNNING);
    }
}

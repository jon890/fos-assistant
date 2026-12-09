package com.bifos.assistant.browser.lock.application;

import com.bifos.assistant.browser.application.BrowserCurrentScreen;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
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
    private final Map<Long, Instant> firstPass = new ConcurrentHashMap<>();


    boolean remoteOpen(Long userId) {
        return browsers.findByUserId(userId).map(browser -> remote.getObject().isOpen(browser.id())).orElse(false);
    }


    boolean pass(Long userId, Instant now) {
        Instant written = now.truncatedTo(ChronoUnit.MICROS);
        boolean changed = Boolean.TRUE.equals(transactions.execute(status -> running(userId).map(browser -> browsers.passScreen(userId, UserBrowserStatus.RUNNING, browser.startedAt(), written) == 1).orElse(false)));
        if (changed) {
            firstPass.merge(userId, written, (a, b) -> a.isBefore(b) ? a : b);
        }
        return changed;
    }


    Optional<String> resumeNote(Long userId, Instant observedAt) {
        if (observedAt == null) {
            return Optional.empty();
        }
        return browsers.findByUserId(userId).map(UserBrowser::screenPassedAt).filter(at -> at.isAfter(observedAt))
            .map(at -> at.equals(firstPass.get(userId)) && observedAt.isBefore(Instant.ofEpochMilli(context.getStartupDate()))
                ? "서버가 다시 시작되어 앞서 준비한 화면을 다시 확인해야 해요."
                : "그사이 다른 작업이 브라우저 화면을 썼어요. 지금 화면을 다시 확인해야 해요.");
    }


    boolean passHeld(Long userId, Instant now) {
        return login.exclusive(userId, () -> !login.held(userId) && !remoteOpen(userId) && pass(userId, now));
    }


    void enforceLimit(Long userId) {
        trim(userId, false, true);
    }


    void trim(Long userId, boolean finishing) {
        trim(userId, finishing, false);
    }


    private void trim(Long userId, boolean finishing, boolean onlyOverflow) {
        login.exclusive(userId, () -> {
            if (!login.held(userId) && !charge.human(userId)) {
                running(userId).filter(browser -> !browser.heldByHuman()).ifPresent(browser -> runtime.cdpAddress(browser.containerId()).ifPresent(cdp -> screens.trim(browser.id(), cdp, properties.current().attachedWindowMax(), login.guarded(userId), finishing, onlyOverflow)));
            }
            return null;
        });
    }


    private Optional<UserBrowser> running(Long userId) {
        return browsers.findByUserId(userId).filter(browser -> browser.status() == UserBrowserStatus.RUNNING);
    }
}

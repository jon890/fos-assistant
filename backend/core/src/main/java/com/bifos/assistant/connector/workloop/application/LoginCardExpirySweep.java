package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.application.YieldedLoginCards;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.login.application.CardLoginFinish;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.LoginCardDispatch;
import com.bifos.assistant.connector.workloop.application.dto.LoginExpiryResult;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.HandoffLogins;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 열린 로그인 카드를 주기적으로 다시 읽어, 사람 조작과 로그인 완료를 보호한 채 수명이 지난 카드만 닫는다.
 * 카드 닫기와 맡긴 일 전이는 조건부 갱신이 성공한 한 트랜잭션에서 처리한다.
 *
 * <p>다시 찾기를 누른 하위 작업의 카드는 예외다. 새 검색이 대신하므로 수명이 남아도 닫고, 맡긴 일을 끝내지 않고 다시 실행되게 둔다
 * (docs/features/connectors/purchase-flow/design.md 의 「다시 찾기」).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LoginCardExpirySweep {

    static final Duration LIFETIME = Duration.ofMinutes(10);
    static final int PAGE_SIZE = 100;

    private final ConnectorHandoffRepository handoffs;
    private final WorkLoopExpirations expirations;
    private final CardLoginFinish loginFinish;
    private final BrowserTurns turns;
    private final BrowserHumanCharge humanCharge;
    private final ReloginGate gate;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final ConnectorHandoffs closer;
    private final HandoffLogins logins;
    private final AppUserRepository users;
    private final Subtasks subtasks;
    private final CardBrowserKeys keys;
    private final YieldedLoginCards yields;


    @EventListener(ApplicationReadyEvent.class)
    public void afterStart() {
        transactions.executeWithoutResult(tx -> {
            handoffs.recoverConfirmedLogins();
            handoffs.recoverReopening();
        });
        sweep();
    }


    @Scheduled(fixedDelayString = "${assistant.browser.sweep-interval}", initialDelayString = "${assistant.browser.sweep-interval}")
    public void scheduledSweep() {
        sweep();
    }


    /** 기동 뒤와 주기마다 열린 로그인 카드를 고정 크기로 읽는다. 하나를 처리하지 못해도 다음 카드를 계속 본다. */
    void sweep() {
        long afterId = 0L;
        Instant cutoff = clock.instant().minus(LIFETIME);
        while (true) {
            List<ConnectorAction> candidates;
            try {
                candidates = handoffs.findOpenLoginsAfter(afterId, PageRequest.of(0, PAGE_SIZE));
            } catch (RuntimeException ex) {
                log.warn("login card expiry candidate read failed kind={}", ex.getClass().getSimpleName());
                return;
            }
            if (candidates.isEmpty()) {
                return;
            }
            for (ConnectorAction candidate : candidates) {
                afterId = candidate.id();
                try {
                    expire(candidate, cutoff);
                } catch (RuntimeException ex) {
                    log.warn("login card expiry failed handoffId={} kind={}", candidate.publicId(), ex.getClass().getSimpleName());
                }
            }
            if (candidates.size() < PAGE_SIZE) {
                return;
            }
        }
    }


    /** 다시 찾기를 누른 하위 작업의 로그인 카드를 바로 본다. 로그인이 진행 중이면 닫지 않고 다음 점검이 다시 본다. */
    void closeRetried(ConnectorAction action) {
        expire(action, clock.instant().minus(LIFETIME));
    }


    /** @return 조건부 닫기와 관련 하위 작업 전이를 처음 적용했으면 참 */
    boolean expire(ConnectorAction action, Instant cutoff) {
        if (!gate.enterExpiry(action.userId())) {
            return false;
        }
        try {
            if (LoginCardDispatch.CONFIRMED.equals(action.loginDispatch()) || loginFinish.loggedIn(keys.of(action), action.publicId())) {
                logins.closeFinished(action.publicId(), action.userId());
                return false;
            }
            // 새 카드에 자리를 내준 카드는 새 카드가 뜰 때 닫힌다. 여기서 닫으면 그 카드를 기다리던 맡긴 일이 새 카드로 옮겨 가지 못하고 끝난다
            if (yields.yielded(action) || paymentExecution(action) || protectedScreen(action.userId(), cutoff)) {
                return false;
            }
            // 막힘 표시를 줄에 적지 못했어도 진행 기록에 남은 표시로 다시 열기를 막는다
            String dispatch = loginFinish.siteBlocked(keys.of(action), action.publicId()) ? LoginCardDispatch.BLOCKED : LoginCardDispatch.REOPENABLE;
            // 진행 기록은 닫으면 없어진다. 로그인 화면에서 읽은 실제 사이트를 카드에 남긴다
            String site = loginFinish.site(keys.of(action), action.publicId()).orElse(null);
            Boolean closed;
            try {
                closed = subtasks.locked(action.userId(), now -> {
                    users.findByIdForUpdate(action.userId());
                    LoginExpiryResult result = expirations.classify(action);
                    // 다시 찾기를 누른 일의 카드는 수명을 기다리지 않고 닫으며, 멈춘 일을 끝내지 않고 이어 가게 한다
                    boolean retried = result == LoginExpiryResult.EXPIRED && expirations.retried(action);
                    if (retried && (loginFinish.inProgress(keys.of(action), action.publicId())
                        || loginFinish.loggedIn(keys.of(action), action.publicId()))) {
                        // 접힌 카드의 로그인을 끊지 않는다. 끝나면 마친 것으로 닫히고, 펼쳐지면 다음 점검이 닫는다. 위에서 마침을 본 뒤 끝났을 수
                        // 있어 진행 중인지 본 다음 마침을 다시 본다. 순서를 바꾸면 그 사이 끝난 로그인을 놓친다
                        return false;
                    }
                    if (result == LoginExpiryResult.STALE_ACTIVE
                        || result != LoginExpiryResult.INVALID_TERMINAL && !retried && !expired(action, cutoff)) {
                        return false;
                    }
                    HandoffOutcome outcome = result == LoginExpiryResult.INVALID_TERMINAL
                        ? HandoffOutcome.INVALID : retried ? HandoffOutcome.SUPERSEDED : HandoffOutcome.LOGIN_EXPIRED;
                    if (site != null) {
                        handoffs.correctLoginSite(action.publicId(), action.userId(), site);
                    }
                    int changed = outcome == HandoffOutcome.LOGIN_EXPIRED
                        ? handoffs.expireLogin(action.id(), action.userId(), action.loginActivityAt(), now, dispatch)
                        : handoffs.closeLogin(action.id(), action.userId(), action.loginActivityAt(), now, outcome, null);
                    if (changed == 0) {
                        return false;
                    }
                    if (result == LoginExpiryResult.EXPIRED && !retried && expirations.expire(action, now) != LoginExpiryResult.EXPIRED) {
                        throw new OptimisticLockingFailureException("로그인 만료 대상이 바뀌었다");
                    }
                    closer.finishClosed(action, true, outcome);
                    return true;
                });
            } catch (OptimisticLockingFailureException ex) {
                // 줄이 먼저 바뀌었으면 카드 닫기까지 되돌린 뒤 다음 점검에서 다시 읽는다.
                return false;
            }
            if (!Boolean.TRUE.equals(closed)) {
                return false;
            }
            // 외부 브라우저 정리는 커밋 밖에서 한다. 실패하면 다음 점검이 저장된 닫힘을 다시 읽어 보호한다.
            loginFinish.release(action.publicId(), false);
            turns.refresh(action.userId());
            return true;
        } finally {
            gate.leaveExpiry(action.userId());
        }
    }


    private boolean protectedScreen(Long userId, Instant cutoff) {
        var charge = humanCharge.read(userId);
        Instant givenBack = humanCharge.givenBackInputAt(userId);
        return charge.taken() || charge.approved() || charge.human() && charge.activeAt() != null && charge.activeAt().isAfter(cutoff)
            || givenBack != null && givenBack.isAfter(cutoff);
    }


    private static boolean expired(ConnectorAction action, Instant cutoff) {
        return action.loginActivityAt() != null && !action.loginActivityAt().isAfter(cutoff);
    }


    /** 로그인 카드가 결제 승인 실행을 이어 가는 중이면 카드 수명과 별도로 그 실행을 보호한다. */
    private static boolean paymentExecution(ConnectorAction action) {
        return action.status() == ActionStatus.EXECUTING || action.status() == ActionStatus.WAITING || action.status() == ActionStatus.PENDING;
    }
}

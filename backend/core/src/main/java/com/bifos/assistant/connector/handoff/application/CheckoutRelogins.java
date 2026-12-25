package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.connector.action.application.ConnectorApprovalBrowser;
import com.bifos.assistant.connector.action.application.SavedLoginAlerts;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.approval.application.ConnectorApprovalResume;
import com.bifos.assistant.connector.approval.application.dto.CheckoutLoginStopped;
import com.bifos.assistant.connector.approval.application.dto.ReloggedResume;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 승인한 주문서 채우기가 로그인 화면에서 멈추면 저장한 로그인으로 다시 로그인하고, 마치면 같은 승인으로 이어 간다(docs/features/browser/in-chat-login/design.md
 * 의 「PR3 승인한 주문서 채우기」, 스펙 REQ5, DECISION44).
 *
 * <p>기다림 줄과 {@code LOGIN} 넘기기를 커밋한 뒤 넘기기 알림과 자동 turn 을 미룬 채 뒤에서 다시 로그인한다. 그동안 카드는 {@code relogging} 안내를
 * 보인다. 결과가 {@code DONE} 이면 {@link ConnectorApprovalResume#resumeRelogged} 로 이어 간다. 그 밖의 결과({@code SETTLED} 포함)는
 * 카드가 로그인 탭을 이어받고 미룬 알림과 사건을 내 지금처럼 사람을 기다린다. 금액 재확인과 결제 넘기기는 이어 간 실행의 결과 판정이 지금처럼 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CheckoutRelogins {

    private final ConnectorHandoffRepository actions;
    private final ConnectorHandoffs handoffs;
    private final HandoffRelogins relogins;
    private final BrowserRelogin relogin;
    private final BrowserLogins logins;
    private final SavedLoginAlerts alerts;
    private final ConnectorApprovalResume resumes;
    private final BackgroundTasks tasks;
    private final ConnectorApprovalBrowser approvalBrowser;
    private final CardBrowserKeys keys;


    /**
     * 기다림 줄을 커밋한 뒤 뒤에서 다시 로그인한다. 카드가 먼저 읽어도 안내가 보이게 띄우기 전에 진행 중으로 둔다. 그 승인 실행이 브라우저 차례를 쥐고 도는 중이면
     * 차례를 쥔 채 넘겨 다시 로그인과 이어 가기가 끝날 때까지 다른 일이 브라우저를 쓰지 않게 한다(browser-lock 설계 「승인한 실행의 줄 서기」).
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onStopped(CheckoutLoginStopped event) {
        UUID key = event.actionId();
        Tracked tracked = new Tracked(key);
        try {
            String name = "checkout-relogin-" + key;
            Runnable work = () -> run(tracked, event.redeliver());
            if (!approvalBrowser.continueInTurn(event.userId(), key, name, work)) {
                // 승인 실행의 차례 밖에서 멈췄다(이어 가기 도구가 부른 일의 차례로 돈 길). 승인 열쇠로 줄에 서서 차례를 받은 뒤 그 차례 안에서 다시 로그인하고
                // 이어 간다. 줄에서 기다리는 동안 그 로그인 카드는 사람 차지가 아니라 자기 카드에 막히지 않는다. 너무 오래 기다리면 카드로 넘긴다
                approvalBrowser.inTurn(event.userId(), key, () -> approvalBrowser.continueInTurn(event.userId(), key, name, work),
                    () -> fallbackLater(tracked, event.redeliver()));
            }
        } catch (RuntimeException ex) {
            log.warn("checkout relogin start failed kind={}", ex.getClass().getSimpleName());
            fallbackLater(tracked, event.redeliver());
        }
    }


    /**
     * 시작하지 못한 다시 로그인을 새 스레드에서 카드로 넘긴다. {@link #onStopped} 는 커밋 뒤 단계에서 돌아 끝난 트랜잭션이 아직 묶여 있고, 그 안에서 저장하면
     * 알림이 남지 않는다. 던지지 않는다.
     */
    private void fallbackLater(Tracked tracked, boolean redeliver) {
        try {
            tasks.start("checkout-relogin-fallback-" + tracked.key, () -> fallback(tracked, redeliver));
        } catch (RuntimeException | Error ex) {
            log.warn("checkout relogin fallback start failed kind={}", ex.getClass().getSimpleName());
            tracked.release();
        }
    }


    /** 다시 로그인하고 결과대로 이어 가거나 카드에 넘긴다. 던지지 않는다. */
    void run(Tracked tracked, boolean redeliver) {
        UUID key = tracked.key;
        Optional<ConnectorAction> found;
        try {
            found = waiting(key);
        } catch (RuntimeException ex) {
            log.warn("checkout relogin read failed kind={}", ex.getClass().getSimpleName());
            fallback(tracked, redeliver);
            return;
        }
        if (found.isEmpty()) {
            tracked.release();
            endedMeanwhile(key, redeliver);
            return;
        }
        ConnectorAction action = found.get();
        Optional<BrowserKey> browser = browserFor(action);
        if (browser.isEmpty()) {
            // 쓸 수 있는 저장한 로그인이 없다. 미룬 알림과 사건을 바로 낸다
            announce(tracked, action, redeliver);
            return;
        }
        BrowserKey browserKey = browser.get();
        Relogin result = Relogin.skipped("");
        try {
            // 승인 API 가 커밋된 뒤 실행 밖에서 돈다. 판단 실행은 그 실행의 자식으로 세지 않는다
            result = relogin.attempt(browserKey, action.handoff().tab(), action.originExecutionId(), false);
        } finally {
            settle(tracked, action, browserKey, result, redeliver);
        }
    }


    /**
     * 결과 표대로 이어 가거나 카드에 넘긴다. 그사이 기다림이 끝났거나 넘기기가 닫혔으면 남은 로그인 탭만 닫는다. 이어 가는 실행이 끝날 때까지 카드는
     * {@code relogging} 안내를 보인다.
     */
    private void settle(Tracked tracked, ConnectorAction action, BrowserKey browserKey, Relogin result, boolean redeliver) {
        UUID key = action.publicId();
        boolean handed = false;
        try {
            Optional<ConnectorAction> current = waiting(key);
            if (current.isEmpty()) {
                handed = true;
                relogin.discard(browserKey, result);
                endedMeanwhile(key, redeliver);
                return;
            }
            if (result.done()) {
                handed = true;
                // 이어 가기는 브라우저 차례를 쥐고 한다. 승인 실행의 차례 안(넘겨받은 일)이면 그대로 이어 가고, 아니면 줄에 서서 차례가 올 때 이어 가며 카드는 다시
                // 로그인 안내를 그대로 보인다. 사람이 가져갔으면 이어 가기가 KEPT 로 답한다(docs/features/browser/browser-lock/design.md 의 「승인한 실행의 줄 서기」)
                Long owner = action.userId();
                ReloggedResume resumed = approvalBrowser.taken(owner) || approvalBrowser.inOwnTurn(owner, key) ? resumes.resumeRelogged(owner, key)
                    : approvalBrowser.inTurn(owner, key, () -> resumes.resumeRelogged(owner, key)).orElse(ReloggedResume.STARTED);
                if (resumed == ReloggedResume.KEPT) {
                    // 사람이 브라우저를 쓰고 있거나 플러그인 상태를 읽지 못해 이어 가지 않았다. 카드로 사람이 "다 했어요" 를 눌러 이어 가게 한다.
                    // 위 조회와 이어 가기 사이에 일정이 기다림을 끝냈으면 끝낸 결과를 다시 전한다
                    Optional<ConnectorAction> kept = waiting(key);
                    if (kept.isPresent()) {
                        announce(tracked, kept.get(), redeliver);
                    } else {
                        endedMeanwhile(key, redeliver);
                    }
                }
                return;
            }
            handed = true;
            logins.adopt(key, browserKey, result);
            alerts.blocked(action.userId(), result);
            announce(tracked, current.get(), redeliver);
        } catch (RuntimeException ex) {
            log.warn("checkout relogin settle failed kind={}", ex.getClass().getSimpleName());
            if (!handed) {
                // 카드에 넘기지 못한 로그인 탭과 로그인 잠금을 남기지 않는다
                relogin.discard(browserKey, result);
            }
            fallback(tracked, redeliver);
        } finally {
            tracked.release();
        }
    }


    /** 결과를 처리하다 실패했다. 아직 기다리면 사람이 카드로 이어 가게 알린다. 던지지 않는다. */
    private void fallback(Tracked tracked, boolean redeliver) {
        try {
            waiting(tracked.key).ifPresent(found -> announce(tracked, found, redeliver));
        } catch (RuntimeException ex) {
            log.warn("checkout relogin fallback failed kind={}", ex.getClass().getSimpleName());
        } finally {
            tracked.release();
        }
    }


    /**
     * 다시 로그인하는 사이 일정이 수명 끝이나 브라우저 꺼짐으로 기다림을 끝냈다. 일정은 모델이 멈춤을 받았다고 보고 전한 것으로 두지만, 이 줄은 다시 로그인
     * 동안만 그렇게 표시했으므로 끝낸 결과를 자동 turn 으로 전한다. 사람이 넘기기를 닫고 이어 간 줄은 넘기기가 닫혀 있어 건드리지 않는다. 던지지 않는다.
     */
    private void endedMeanwhile(UUID key, boolean redeliver) {
        if (!redeliver) {
            return;
        }
        try {
            actions.findByPublicId(key)
                .filter(found -> found.status() == ActionStatus.FAILED && found.handoff() != null
                    && found.handoff().need() == HandoffNeed.LOGIN && found.handoff().closedAt() == null)
                .ifPresent(handoffs::redeliverEnded);
        } catch (RuntimeException ex) {
            log.warn("checkout relogin ended redelivery failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 아직 기다리고 로그인 넘기기가 열린 줄이다. */
    private Optional<ConnectorAction> waiting(UUID key) {
        return actions.findByPublicId(key)
            .filter(found -> found.status() == ActionStatus.WAITING && found.handoff() != null
                && found.handoff().need() == HandoffNeed.LOGIN && found.handoff().closedAt() == null);
    }


    /** 다시 로그인을 해 볼 카드면 그 일의 브라우저다. 정리 경로가 DB 를 다시 읽지 않게 시작하기 전에 한 번만 구한다. 확인하지 못하면 비어 있어 미룬 알림을 바로 낸다. */
    private Optional<BrowserKey> browserFor(ConnectorAction action) {
        try {
            return relogin.possible(action.userId()) ? Optional.of(keys.of(action)) : Optional.empty();
        } catch (RuntimeException ex) {
            log.warn("checkout relogin check failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** 미뤘던 넘기기 알림과 변경 사건을 낸다. 사건이 카드를 다시 읽게 하고, 다시 로그인 동안 둔 전달 표시를 비워 기다림을 자동 turn 으로 전한다. 카드가 안내 대신 칸을 보이게 진행 표시를 먼저 지운다. */
    /** 카드를 사람에게 넘긴다. 넘기기 전에 이 다시 로그인의 진행 중 표시를 푼다. */
    private void announce(Tracked tracked, ConnectorAction action, boolean redeliver) {
        tracked.release();
        handoffs.announceCheckout(action, redeliver);
    }


    /** 한 번의 다시 로그인이 건 진행 중 표시다. 어느 길로 끝나도 한 번만 푼다. 넘긴 일 안에서 다시 멈춰 겹쳐도 짝이 맞는다. */
    private final class Tracked {
        private final UUID key;
        private final AtomicBoolean released = new AtomicBoolean();


        Tracked(UUID key) {
            this.key = key;
            relogins.track(key);
        }


        void release() {
            if (released.compareAndSet(false, true)) {
                relogins.untrack(key);
            }
        }
    }

}

package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.connector.action.application.HandoffOpenings;
import com.bifos.assistant.connector.action.application.dto.HandoffNotice;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.payment.config.PaymentHandoffProperties;
import com.bifos.assistant.connector.payment.domain.PaymentFlow;
import com.bifos.assistant.connector.payment.domain.PaymentKind;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.domain.PaymentRoot;
import com.bifos.assistant.notification.domain.NoticeBody;
import java.time.Clock;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 넘긴 결제 화면을 열지 않는 사람에게 다시 알리고, 주문서 넘기기는 끝내 열지 않으면 결제 할 일로 내린다(스펙 REQ7, 설계 「다시 알림 시계와 할 일로 내리기(REQ7, REQ8, PR2)」).
 * 시계는 묶음 첫 줄의 {@code payment_clock_from} 이고 몇 번째 알림까지 보냈는지는 {@code payment_reminded} 다. 인증 묶음은 여기서 내리지 않는다. 승인 줄이
 * 만료될 때 내린다(설계 DECISION33).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentHandoffReminders {

    static final NoticeBody REMINDER = NoticeBody.sentence("결제 화면이 아직 기다리고 있어요. 열어서 결제를 마쳐 주세요.", "결제 화면이 아직 기다리고 있어. 열어서 결제를 마쳐 줘.");
    /** 결제를 이미 보낸 묶음의 다시 알림이다. 결제를 마치라고 하면 다시 결제하라는 말로 읽힌다. */
    static final NoticeBody SENT_REMINDER = NoticeBody.sentence("결제 인증이 아직 끝나지 않았어요. 화면을 열어 인증을 마쳐 주세요.", "결제 인증이 아직 끝나지 않았어. 화면을 열어 인증을 마쳐 줘.");

    private final ConnectorActionRepository actions;
    private final PaymentFlows flows;
    private final UserBrowserRepository browsers;
    private final CardBrowserKeys keys;
    private final HandoffOpenings openings;
    private final PaymentHandoffProperties properties;
    private final PlatformTransactionManager transactionManager;
    private final Clock clock;


    /** 1분마다 돈다. 검사에서는 {@code -} 로 끄고 {@link #remind(Instant)} 를 직접 부른다. */
    @Scheduled(cron = "${assistant.connector.policy.expire-cron}")
    public void runScheduled() {
        remind(clock.instant());
    }


    /** {@code now} 기준으로 다시 알릴 묶음을 알리고 내릴 묶음을 내린다. 한 묶음이 실패해도 나머지는 한다. */
    public void remind(Instant now) {
        for (Long rootId : actions.findPaymentRootsWithClock()) {
            try {
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> remindOne(rootId, now));
            } catch (RuntimeException ex) {
                log.warn("결제 넘기기를 다시 알리지 못했다 rootId={} kind={}", rootId, ex.getClass().getSimpleName());
            }
        }
    }


    private void remindOne(Long rootId, Instant now) {
        PaymentRoot locked = flows.lockWithUser(rootId).orElse(null);
        if (locked == null) {
            return;
        }
        ConnectorAction first = locked.first();
        PaymentFlow flow = locked.flow();
        Instant from = first.paymentClockFrom();
        if (from == null) {
            return;
        }
        if (flow.phase() == PaymentPhase.CHECKING) {
            // 사람이 화면을 연 직후 접어 판단이 아직 돈다. 판단이 HANDED 로 돌려놓을 수 있으니 시계는 두고 이번 차례만 건너뛴다
            return;
        }
        List<ConnectorAction> open = flows.openHandoffs(rootId);
        if (flow.phase() != PaymentPhase.HANDED || open.isEmpty()) {
            // 고른 뒤 잠그기 전에 상태가 바뀌었다. 사람이 받은 화면이 없으면 시계를 멈춘다
            first.stopPaymentClock();
            return;
        }
        Duration elapsed = Duration.between(from, now);
        if (flow.kind() == PaymentKind.LAST_CHOICE && !flow.opened() && (!now.isBefore(open.getLast().handoff().at().plus(properties.deferAfter()))
            || browsers.find(keys.of(first)).filter(browser -> browser.status() == UserBrowserStatus.RUNNING
                && browser.startedAt() != null && !browser.startedAt().isAfter(open.getLast().handoff().at())).isEmpty())
            || flow.kind() == PaymentKind.ORDER_SHEET && elapsed.compareTo(properties.deferAfter()) >= 0) {
            flows.defer(locked, now);
            return;
        }
        int due = (int)properties.reminders().stream().filter(at -> at.compareTo(elapsed) <= 0).count();
        if (due <= first.paymentReminded()) {
            return;
        }
        // 일정이 몇 분 멈췄다 돌아도 알림은 한 번만 낸다
        first.markPaymentReminded(due);
        openings.renotify(open.getLast(), flow.kind() == PaymentKind.ORDER_SHEET ? HandoffNotice.of(REMINDER) : HandoffNotice.of(SENT_REMINDER).paymentSent());
        log.info("결제 넘기기를 다시 알림 userId={} rootId={} count={}", first.userId(), rootId, due);
    }
}

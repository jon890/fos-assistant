package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.port.BrowserScreenWatch;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.port.PaymentCardTurns;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 카드가 열린 채 만료된 결제 화면에서 사람과 비서의 차례를 나눈다. 사람이 그 카드의 화면을 보는 동안은 사람 차례이고, 닫으면 비서 차례다
 * (docs/features/connectors/payment-handoff/design.md 의 「만료를 확인한 뒤의 브라우저 차례」).
 */
@Slf4j
@Component
public class PaymentScreenTurns implements PaymentCardTurns, BrowserScreenWatch {
    static final Set<PaymentPhase> ASSISTANT = EnumSet.of(PaymentPhase.LOOKUP, PaymentPhase.REOPENING, PaymentPhase.REAPPROVING);

    private final BrowserScreens screens;
    private final ConnectorActionRepository actions;
    private final PaymentFlowCodec codec;
    private final PaymentFlows flows;
    private final PaymentContinuations continuations;
    private final ApplicationEventPublisher events;
    private final BackgroundTasks tasks;


    public PaymentScreenTurns(BrowserScreens screens, ConnectorActionRepository actions, PaymentFlowCodec codec, PaymentFlows flows,
        PaymentContinuations continuations, ApplicationEventPublisher events, BackgroundTasks tasks) {
        this.screens = screens;
        this.actions = actions;
        this.codec = codec;
        this.flows = flows;
        this.continuations = continuations;
        this.events = events;
        this.tasks = tasks;
        screens.watch(this);
    }


    @Override
    public boolean assistantTurn(ConnectorAction card) {
        return card.paymentRootId() != null && !screens.viewing(card.userId(), card.publicId())
            && actions.findById(card.paymentRootId()).flatMap(codec::open).filter(flow -> ASSISTANT.contains(flow.phase())).isPresent();
    }


    /** 사람이 그 결제 화면에서 결제할 수 있으므로 비서가 하던 확인을 처음부터 다시 하게 한다. 닫힘보다 늦지 않게 화면을 여는 스레드에서 끝낸다. */
    @Override
    public void opened(Long userId, UUID card) {
        flows.screenOpened(card);
    }


    @Override
    public void closed(Long userId, UUID card) {
        tasks.start("payment-screen-closed-" + userId, () -> resume(userId, card));
    }


    private void resume(Long userId, UUID card) {
        try {
            ConnectorAction row = actions.findByPublicId(card).orElse(null);
            if (row == null || row.handoff() == null || row.handoff().closedAt() != null || !assistantTurn(row)) {
                return;
            }
            events.publishEvent(new BrowserOwnerChanged(userId));
            continuations.screenClosed(row.paymentRootId());
        } catch (RuntimeException ex) {
            // 이어 가지 못하면 묶음은 시간 제한이 결과 모름으로 닫는다
            log.warn("닫힌 결제 화면의 내역 읽기를 시키지 못했다 userId={} kind={}", userId, ex.getClass().getSimpleName());
        }
    }
}

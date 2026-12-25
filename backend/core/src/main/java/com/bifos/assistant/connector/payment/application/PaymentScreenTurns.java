package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.port.BrowserScreenWatch;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.handoff.application.port.PaymentCardTurns;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * 카드가 열린 채 만료된 결제 화면에서 사람과 비서의 차례를 나눈다. 사람이 화면을 보는 동안은 사람 차례이고, 화면을 닫으면 비서가 주문 내역을 읽는다
 * (docs/features/connectors/payment-handoff/design.md 의 「만료를 확인한 뒤의 브라우저 차례」).
 */
@Slf4j
@Component
public class PaymentScreenTurns implements PaymentCardTurns, BrowserScreenWatch {
    static final Set<PaymentPhase> ASSISTANT = EnumSet.of(PaymentPhase.LOOKUP, PaymentPhase.REOPENING, PaymentPhase.REAPPROVING);
    /** 닫힌 화면의 카드를 찾는 범위다. 결제 묶음의 시간 제한보다 넉넉하다. */
    private static final Duration RECENT = Duration.ofDays(1);

    private final BrowserScreens screens;
    private final ConnectorActionRepository actions;
    private final ConnectorHandoffRepository handoffs;
    private final PaymentFlowCodec codec;
    private final PaymentFlows flows;
    private final PaymentContinuations continuations;
    private final ApplicationEventPublisher events;
    private final BackgroundTasks tasks;
    private final Clock clock;
    /** 사용자마다 화면을 마지막으로 연 때다. 비서에게 일을 시킨 뒤에 열었는지 가른다. */
    private final Map<Long, Instant> openedAt = new ConcurrentHashMap<>();


    public PaymentScreenTurns(BrowserScreens screens, ConnectorActionRepository actions, ConnectorHandoffRepository handoffs, PaymentFlowCodec codec,
        PaymentFlows flows, PaymentContinuations continuations, ApplicationEventPublisher events, BackgroundTasks tasks, Clock clock) {
        this.screens = screens;
        this.actions = actions;
        this.handoffs = handoffs;
        this.codec = codec;
        this.flows = flows;
        this.continuations = continuations;
        this.events = events;
        this.tasks = tasks;
        this.clock = clock;
        screens.watch(this);
    }


    @Override
    public void opened(Long userId) {
        openedAt.put(userId, clock.instant());
    }


    @Override
    public void closed(Long userId) {
        Instant opened = openedAt.get(userId);
        tasks.start("payment-screen-closed-" + userId, () -> resume(userId, opened));
    }


    @Override
    public boolean assistantTurn(ConnectorAction card) {
        return card.paymentRootId() != null && !screens.viewing(card.userId())
            && actions.findById(card.paymentRootId()).flatMap(codec::open).filter(flow -> ASSISTANT.contains(flow.phase())).isPresent();
    }


    /**
     * 사람이 화면을 닫았다. 화면이 열려 있어 미룬 일을 시킨다. 이미 시킨 뒤에 사람이 화면을 열었으면 그 실행은 막혔고 사람이 그 화면에서 결제했을 수도 있어, 내역 읽기를 새로
     * 시작한 뒤 시킨다.
     */
    private void resume(Long userId, Instant opened) {
        try {
            List<Long> roots = handoffs.findOpenHandoffsSince(userId, clock.instant().minus(RECENT)).stream()
                .filter(this::assistantTurn).map(ConnectorAction::paymentRootId).filter(Objects::nonNull).distinct().toList();
            if (roots.isEmpty()) {
                return;
            }
            events.publishEvent(new BrowserOwnerChanged(userId));
            for (Long rootId : roots) {
                flows.viewedSince(rootId, opened);
                continuations.screenClosed(rootId);
            }
        } catch (RuntimeException ex) {
            // 이어 가지 못하면 묶음은 시간 제한이 결과 모름으로 닫는다
            log.warn("닫힌 결제 화면의 내역 읽기를 시키지 못했다 userId={} kind={}", userId, ex.getClass().getSimpleName());
        }
    }
}

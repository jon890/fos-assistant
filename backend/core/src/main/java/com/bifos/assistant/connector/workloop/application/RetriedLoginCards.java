package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.infra.ProductOfferRepository;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 다시 찾기를 누른 하위 작업이 남긴 로그인 카드를 다음 점검까지 기다리지 않고 만료 경로로 닫는다. 카드가 닫히면 그 사건이 멈춘 하위 작업의 다시 실행을 청한다
 * (docs/features/connectors/purchase-flow/design.md 의 「다시 찾기」).
 */
@Slf4j
@Component
@RequiredArgsConstructor
class RetriedLoginCards {

    private final ProductOfferRepository offers;
    private final SubtaskExecutionRepository executions;
    private final ConnectorHandoffRepository handoffs;
    private final WorkLoopExpirations expirations;
    private final LoginCardExpirySweep sweep;
    private final BackgroundTasks tasks;


    @EventListener
    public void onChanged(ConnectorActionChanged event) {
        try {
            offers.findOwnerAndOriginByPublicId(event.actionId()).map(found -> executions.findSubtaskId(found.getOriginExecutionId()))
                // 사건은 카드를 바꾼 트랜잭션의 커밋 콜백에서 온다. 그 자리의 끝난 트랜잭션에 참여하지 않게 새 스레드에서 닫는다
                .ifPresent(subtaskId -> tasks.start("retried-login-close", () -> close(event.actionId(), subtaskId)));
        } catch (RuntimeException ex) {
            log.warn("다시 찾기를 누른 일의 로그인 카드를 확인하지 못했다 offerId={} kind={}", event.actionId(), ex.getClass().getSimpleName());
        }
    }


    private void close(UUID offerId, Long subtaskId) {
        try {
            handoffs.findOpenOfSubtask(subtaskId).stream()
                .filter(action -> action.handoff().need() == HandoffNeed.LOGIN && expirations.retried(action))
                .forEach(sweep::closeRetried);
        } catch (RuntimeException ex) {
            log.warn("다시 찾기를 누른 일의 로그인 카드를 닫지 못했다 offerId={} kind={}", offerId, ex.getClass().getSimpleName());
        }
    }
}

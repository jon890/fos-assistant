package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.application.dto.SiteLoggedIn;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import com.bifos.assistant.user.application.PurchaseReach;
import com.bifos.assistant.user.domain.type.PurchaseStage;
import java.util.HashSet;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 맡은 구매 안에서 끝난 로그인을 구매 단계로 남긴다(docs/features/connectors/purchase-site-reach/design.md 「단계를 남기는 자리」). 그룹이 함께 쓰는 기록에
 * 구매와 무관한 사이트가 드러나지 않게, 주문서 준비나 구매를 맡은 하위 작업의 로그인만 받는다. 다른
 * 일이 띄운 카드라도 구매 하위 작업이 함께 기다렸으면 그 구매의 로그인이다.
 *
 * <p>로그인 넘기기를 닫은 트랜잭션이 커밋한 뒤 새 트랜잭션에서 단계를 적는다. 단계의 외래 키가 사용자 줄을 잠그므로, 넘기기 줄을 쥔 채 적으면 사용자 줄부터 잠그는 결제 경로와
 * 순서가 엇갈린다. 실패해도 로그인과 이어 가기는 그대로다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class PurchaseLoginReach {

    private final SubtaskExecutionRepository executions;
    private final DelegatedSubtaskRepository subtasks;
    private final PurchaseReach reach;
    private final PlatformTransactionManager transactions;


    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(SiteLoggedIn event) {
        try {
            var fresh = new TransactionTemplate(transactions);
            fresh.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
            fresh.executeWithoutResult(status -> {
                if (purchasing(event)) {
                    reach.reach(event.userId(), event.site(), PurchaseStage.LOGIN);
                }
            });
        } catch (RuntimeException ex) {
            log.warn("purchase login reach failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private boolean purchasing(SiteLoggedIn event) {
        var ids = new HashSet<>(event.waitingSubtaskIds());
        Optional.ofNullable(executions.findSubtaskId(event.originExecutionId())).ifPresent(ids::add);
        return subtasks.findAllById(ids).stream()
            .filter(task -> event.userId().equals(task.userId()))
            .filter(task -> task.purchaseScope() == PurchaseScope.PREPARE || task.purchaseScope() == PurchaseScope.BUY).findAny().isPresent();
    }
}

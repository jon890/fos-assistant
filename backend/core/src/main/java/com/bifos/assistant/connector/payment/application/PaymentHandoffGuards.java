package com.bifos.assistant.connector.payment.application;

import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.mcp.tool.payment.application.port.PaymentHandoffGuard;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 결제 넘기기의 묶음이 사람을 기다리는 동안 그 묶음을 연 실행 트리의 화면 조작을 막는다(docs/features/connectors/payment-handoff/design.md 의 「본인 확인 화면의
 * 클릭 막기」). 사람이 쥔 동안과 마지막 선택의 인증 화면을 판단하는 동안 막는다. 마침 단추나 열 때의 판단 뒤 상태는 내역 읽기와 다시 열기, 팝업 정리가 같은 트리의 조작을 쓰므로 막지 않는다.
 */
@Service
@RequiredArgsConstructor
public class PaymentHandoffGuards implements PaymentHandoffGuard {
    private final PaymentFlows flows;
    private final AgentExecutionRepository executions;


    @Override
    @Transactional(readOnly = true)
    public boolean open(Long executionRootId) {
        AgentExecution root = executions.findById(executionRootId).orElse(null);
        if (root == null) {
            return false;
        }
        return flows.roots(root.userId(), root.conversationId()).stream()
            .filter(locked -> locked.flow().phase() == PaymentPhase.HANDED
                || locked.flow().choice() != null && locked.flow().phase() == PaymentPhase.CHECKING)
            .anyMatch(locked -> flows.openHandoffs(locked.first().id()).stream()
                .anyMatch(row -> row.originExecutionId() != null && executions.findById(row.originExecutionId())
                    .map(origin -> Objects.equals(treeRoot(origin), executionRootId)).orElse(false)));
    }


    private static Long treeRoot(AgentExecution execution) {
        return execution.treeRootId() != null ? execution.treeRootId() : execution.id();
    }
}

package com.bifos.assistant.usage.tree.application;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 구매를 맡긴 질문의 접수 방식을 보고, 그 질문의 구매 범위를 한 번만 등록한다. */
@Service
@RequiredArgsConstructor
public class PurchaseRequests {
    private final AppUserRepository users;
    private final AgentExecutionRepository executions;


    /** 전환 전에는 새 실행도 이전 방식이다. 기존 요청은 시작할 때 기록한 값만 따른다. */
    public boolean usesChoice(AgentExecution execution) {
        return execution != null && execution.treeRootId() != null && executions.findById(execution.treeRootId())
            .filter(root -> Objects.equals(execution.userId(), root.userId()) && Objects.equals(execution.conversationId(), root.conversationId()))
            .map(AgentExecution::lastChoice).orElse(false);
    }


    public boolean usesChoiceOf(Long executionId) {
        return executionId != null && executions.findById(executionId).filter(this::usesChoice).isPresent();
    }


    /**
     * 하위 작업을 만드는 트랜잭션에서만 한 번 소비한다. 같은 질문의 다른 실행에는 옮기지 않는다.
     *
     * <p>그 질문에서 메일이나 화면을 먼저 읽었는지는 보지 않는다. 사 달라는 것이 사용자의 말인지는 모델이 판단하고, 등록만으로는 결제하지 못한다. 결제는 사용자가 카드에서
     * 승인해야 열린다(docs/adr/ADR-20261214-purchase-last-choice.md).
     */
    public Optional<Long> register(Long userId, Long conversationId, Long originId) {
        if (originId == null || conversationId == null) {
            return Optional.empty();
        }
        users.findByIdForUpdate(userId).orElseThrow();
        var root = executions.lockById(originId).orElseThrow();
        Long question = root.questionMessageId();
        if (!root.lastChoice() || question == null || !userId.equals(root.userId()) || !conversationId.equals(root.conversationId())
            || root.unattended() || root.parentExecutionId() != null || root.retryOfExecutionId() != null || !originId.equals(root.treeRootId())
            || !executions.findFirstByUserIdAndConversationIdAndQuestionMessageIdOrderByIdAsc(userId, conversationId, question)
                .map(AgentExecution::id).filter(originId::equals).isPresent()) {
            return Optional.empty();
        }
        return executions.registerPurchase(originId) == 1 ? Optional.of(question) : Optional.empty();
    }
}

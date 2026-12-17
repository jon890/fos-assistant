package com.bifos.assistant.usage.tree.application;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 브라우저와 플러그인의 첫 외부 읽기와 하위 작업 생성을 같은 사용자 잠금으로 직렬화한다. */
@Service
@RequiredArgsConstructor
public class PurchaseRequests {
    private final AppUserRepository users;
    private final AgentExecutionRepository executions;
    private final Clock clock;


    /** 전환 전에는 새 실행도 이전 방식이다. 기존 요청은 시작할 때 기록한 값만 따른다. */
    public boolean usesChoice(AgentExecution execution) {
        return execution != null && execution.treeRootId() != null && executions.findById(execution.treeRootId())
            .filter(root -> Objects.equals(execution.userId(), root.userId()) && Objects.equals(execution.conversationId(), root.conversationId()))
            .map(AgentExecution::lastChoice).orElse(false);
    }


    public boolean usesChoiceOf(Long executionId) {
        return executionId != null && executions.findById(executionId).filter(this::usesChoice).isPresent();
    }


    @Transactional
    public void beforeRead(AgentExecution caller) {
        if (!usesChoice(caller)) {
            return;
        }
        users.findByIdForUpdate(caller.userId()).orElseThrow();
        var root = executions.lockById(caller.treeRootId()).orElseThrow();
        executions.markExternalRead(root.id(), clock.instant());
    }


    /** 하위 작업을 만드는 트랜잭션에서만 한 번 소비한다. 같은 질문의 다른 실행에는 옮기지 않는다. */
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

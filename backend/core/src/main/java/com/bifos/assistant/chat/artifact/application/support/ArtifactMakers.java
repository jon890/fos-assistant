package com.bifos.assistant.chat.artifact.application.support;

import com.bifos.assistant.chat.artifact.application.port.WaitingDelegators;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.infra.ArtifactStore;
import com.bifos.assistant.chat.artifact.infra.repository.ArtifactMakerRows;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.RunningExecutionRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 대화 폴더의 파일을 실제로 만든 에이전트를 정한다(스펙 workspace REQ28).
 *
 * <p>맡긴 일이 만든 파일은 대화의 비서가 아니라 맡은 에이전트의 것이다. 가릴 수 없으면 추측하지 않고 null 을 준다.
 */
@Component
@RequiredArgsConstructor
public class ArtifactMakers {

    private final ArtifactMakerRows rows;
    private final ArtifactStore store;
    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;
    private final RunningExecutionRepository running;
    private final WaitingDelegators delegators;


    /**
     * 보관할 파일을 만든 에이전트다. 그 경로의 가장 새 결과물 행이 지금 내용을 가리키면 그 행의 에이전트이고, 모르는 행이면 null 이다.
     * 행이 없거나 행을 쓴 뒤 파일이 바뀌었으면, 바뀐 때부터 {@code putBy} 만 일했을 때 {@code putBy} 이고 아니면 null 이다.
     *
     * @param putBy 넣기 도구를 부른 에이전트. 자동 보관과 「보관」 단추는 누가 고쳤는지 물을 실행이 없어 null 이다
     */
    public @Nullable Long ofFile(Long conversationId, String path, @Nullable Long putBy) {
        Optional<Instant> changedAt = changedAt(conversationId, path);
        if (changedAt.isEmpty()) {
            return null;
        }
        Optional<ChatArtifact> current = rows
            .findFirstByConversationIdAndPathAndVaultUserIdIsNullAndDeletedAtIsNullOrderByIdDesc(conversationId, path)
            .filter(row -> !changedAt.get().isAfter(row.createdAt()));
        if (current.isPresent()) {
            return current.get().agentId();
        }
        return onlyWorker(conversationId, putBy, changedAt.get());
    }


    /**
     * 답에 묶을 때 폴더를 훑어 찾은 HTML 을 만든 에이전트다. 답을 만든 실행의 에이전트이고, 파일이 바뀐 때부터 같은 대화에서 다른 에이전트도
     * 일했으면 누가 썼는지 알 수 없어 null 이다.
     */
    public @Nullable Long ofTurn(Long conversationId, Long messageId, Instant changedAt) {
        Long answeredBy = messages.findById(messageId)
            .map(ChatMessage::executionId)
            .flatMap(executions::findById)
            .map(AgentExecution::agentId)
            .orElse(null);
        return onlyWorker(conversationId, answeredBy, changedAt);
    }


    /** 그때부터 같은 대화에서 일한 에이전트가 {@code agentId} 뿐이면 그 에이전트다. 그 전부터 맡긴 결과를 기다리기만 한 실행은 일한 것으로 세지 않는다. */
    private @Nullable Long onlyWorker(Long conversationId, @Nullable Long agentId, Instant since) {
        if (agentId == null) {
            return null;
        }
        List<Long> others = running.findOtherAgentsSince(conversationId, agentId, since, ExecutionStatus.RUNNING);
        return others.isEmpty() || delegators.waitingSince(since).containsAll(others) ? agentId : null;
    }


    private Optional<Instant> changedAt(Long conversationId, String path) {
        try {
            Optional<Path> file = store.resolveInside(conversationId, path);
            return file.isEmpty() ? Optional.empty() : Optional.of(Files.getLastModifiedTime(file.get()).toInstant());
        } catch (IOException ex) {
            return Optional.empty();
        }
    }
}

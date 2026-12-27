package com.bifos.assistant.chat.artifact.application.support;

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


    /**
     * 보관할 파일을 만든 에이전트다. 그 경로의 가장 새 결과물 행이 지금 내용을 가리키면 그 행의 에이전트이고, 모르는 행이면 null 이다.
     * 행을 쓴 뒤 파일이 바뀌었으면, {@code otherwise} 가 그 행의 에이전트이거나 바뀐 때부터 같은 대화에서
     * 다른 에이전트가 일하지 않았을 때만 {@code otherwise} 다.
     *
     * @param otherwise 그 경로의 행이 없을 때의 값. 넣기 도구를 부른 에이전트이고, 자동 보관과 「보관」 단추는 null 이다
     */
    public @Nullable Long ofFile(Long conversationId, String path, @Nullable Long otherwise) {
        Optional<ChatArtifact> row = rows
            .findFirstByConversationIdAndPathAndVaultUserIdIsNullAndDeletedAtIsNullOrderByIdDesc(conversationId, path);
        if (row.isEmpty()) {
            return otherwise;
        }
        Optional<Instant> changedAt = changedAt(conversationId, path);
        if (changedAt.isEmpty()) {
            return null;
        }
        // 행을 쓴 뒤 파일이 바뀌지 않았을 때만 행이 지금 파일을 가리킨다. 답에 묶였는지는 상관없다.
        if (!changedAt.get().isAfter(row.get().createdAt())) {
            return row.get().agentId();
        }
        if (otherwise == null) {
            return null;
        }
        // 맡은 에이전트가 자기 파일을 고쳐 넣는 동안 맡긴 비서의 실행은 결과를 기다리며 돌고 있다. 그래서 다른 실행을 보기 전에 가린다.
        if (otherwise.equals(row.get().agentId())) {
            return otherwise;
        }
        return workedAlone(conversationId, otherwise, changedAt.get()) ? otherwise : null;
    }


    /**
     * 폴더를 훑어 찾은 HTML 을 만든 에이전트다. 답을 만든 실행의 에이전트이고, turn 이 시작한 뒤 같은 대화에서 다른 에이전트도 일했으면
     * 누가 썼는지 알 수 없어 null 이다.
     */
    public @Nullable Long ofTurn(Long conversationId, Long messageId, Instant turnStartedAt) {
        return messages.findById(messageId)
            .map(ChatMessage::executionId)
            .flatMap(executions::findById)
            .map(AgentExecution::agentId)
            .filter(agentId -> workedAlone(conversationId, agentId, turnStartedAt))
            .orElse(null);
    }


    private boolean workedAlone(Long conversationId, Long agentId, Instant since) {
        return running.countOtherAgentsSince(conversationId, agentId, since, ExecutionStatus.RUNNING) == 0;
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

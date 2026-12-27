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
     *
     * @param otherwise 지금 내용을 가리키는 행이 없을 때의 값. 넣기 도구를 부른 에이전트이고, 자동 보관과 「보관」 단추는 null 이다
     */
    public @Nullable Long ofFile(Long conversationId, String path, @Nullable Long otherwise) {
        return rows.findFirstByConversationIdAndPathAndVaultUserIdIsNullAndDeletedAtIsNullOrderByIdDesc(conversationId, path)
            .filter(row -> describesCurrentFile(row, path))
            .map(row -> Optional.ofNullable(row.agentId()))
            .orElseGet(() -> Optional.ofNullable(otherwise))
            .orElse(null);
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
            .filter(agentId -> running.countOtherAgentsSince(conversationId, agentId, turnStartedAt, ExecutionStatus.RUNNING) == 0)
            .orElse(null);
    }


    /** 답에 묶이지 않은 행은 {@code artifact_write} 가 이번에 쓴 것이다. 묶인 행은 행을 만든 뒤 파일이 바뀌지 않았을 때만 맞다. */
    private boolean describesCurrentFile(ChatArtifact row, String path) {
        if (row.messageId() == null) {
            return true;
        }
        Optional<Path> file = store.resolveInside(row.conversationId(), path);
        if (file.isEmpty()) {
            return false;
        }
        try {
            return !Files.getLastModifiedTime(file.get()).toInstant().isAfter(row.createdAt());
        } catch (IOException ex) {
            return false;
        }
    }
}

package com.bifos.assistant.testsupport;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 브라우저 검사에서 가짜 Hermes 가 남긴 개인 요령을 준비한다. */
@RestController
@RequestMapping("/api/v1/test-support/task-knowledge")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "assistant.test-support.enabled", havingValue = "true")
public class TaskKnowledgeTestSupportController {
    private final CurrentUserProvider current;
    private final ConversationAccess conversations;
    private final TaskKnowledge knowledge;
    private final EntityManager entityManager;


    @PostMapping
    public Map<String, Long> seed(@RequestBody Seed request) {
        var user = current.require();
        Long conversationId = conversations.requireOwnId(user, request.conversationId());
        Long executionId = entityManager.createQuery("select max(e.id) from AgentExecution e where e.conversationId = :id", Long.class)
            .setParameter("id", conversationId).getSingleResult();
        var result = knowledge.write(user, new KnowledgeWriteRequest(knowledge.topicKey(user, request.title()), request.title(),
            request.content(), null, executionId, conversationId, false, List.of()));
        return Map.of("id", result.memoryId());
    }


    public record Seed(UUID conversationId, String title, String content) {
    }
}

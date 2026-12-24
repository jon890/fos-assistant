package com.bifos.assistant.testsupport;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.memory.application.dto.KnowledgeResult.Outcome;
import com.bifos.assistant.memory.application.dto.KnowledgeWriteRequest;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayKind;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayMode;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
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
        String key = request.site() == null ? knowledge.topicKey(user, request.title()) : request.site() + "--" + request.section();
        var result = knowledge.write(user, new KnowledgeWriteRequest(key, request.title(),
            request.site() == null ? request.content() : overlay(request), null, executionId, conversationId, false, List.of()));
        if (result.outcome() != Outcome.CREATED) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "개인 요령을 준비하지 못했다: " + result.outcome());
        }
        return Map.of("id", result.memoryId());
    }


    /** 사이트 항목은 정한 모양의 줄 하나로 바꾼다. 이미 그 모양이면 그대로 쓴다. */
    private static String overlay(Seed request) {
        TaskOverlay given = TaskOverlay.parse(request.content());
        return given.lines().isEmpty()
            ? new TaskOverlay(List.of(new TaskOverlay.Line(OverlayKind.USUAL_OPTION, OverlayMode.ADD, request.title().replace(":", " "),
                request.content().replaceAll("\\s+", " ").strip()))).markdown()
            : given.markdown();
    }


    public record Seed(UUID conversationId, String title, String content, String site, String section) {
    }
}

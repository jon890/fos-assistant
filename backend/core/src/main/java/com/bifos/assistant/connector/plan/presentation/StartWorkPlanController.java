package com.bifos.assistant.connector.plan.presentation;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.plan.application.StartWorkPlans;
import com.bifos.assistant.connector.plan.application.dto.StartWorkPlanRequest;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import jakarta.validation.Valid;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 대화의 계획 카드에서 사용자가 확인한 조건으로 일을 시작한다. */
@RestController
@RequiredArgsConstructor
public class StartWorkPlanController {

    private final ConversationAccess conversations;
    private final CurrentUserProvider currentUser;
    private final StartWorkPlans plans;


    @PostMapping("/api/v1/chat/conversations/{conversationId}/works/{workId}/start")
    public ResponseEntity<?> start(@PathVariable UUID conversationId, @PathVariable Long workId, @Valid @RequestBody StartWorkPlanRequest request) {
        CurrentUser user = currentUser.require();
        Long id = conversations.requireOwnId(user, conversationId);
        try {
            TaskCardView card = plans.start(user, id, workId, request.plannedAt(), request.choices());
            return ResponseEntity.ok(card);
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.PLAN_CLOSED && ex.code() != ErrorCode.PLAN_CHANGED) {
                throw ex;
            }
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("code", ex.code().name());
            body.put("message", ex.getMessage());
            plans.card(user, id, workId).ifPresent(card -> body.put("card", card));
            return ResponseEntity.status(ex.code().status()).body(body);
        }
    }
}

package com.bifos.assistant.connector.handoff.presentation;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.handoff.application.WorkSubtaskReads;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskResultView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.usage.execution.application.dto.SubtaskStepsView;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 큰 작업 카드 줄 하나를 펼칠 때 읽는 경로다. 줄의 결과 글과 작업 과정을 준다(docs/features/agent/multi-task-card/design.md 의 「작업 과정과 조작 수」).
 *
 * <p>주소의 첫 번호는 대화의 공개 식별자다. 주인의 대화가 아니거나 그 대화의 일과 줄이 아니면 없는 대화와 같은 응답이다(rule-49).
 */
@RestController
@RequiredArgsConstructor
public class WorkSubtaskController {

    private final WorkSubtaskReads reads;
    private final ConversationAccess conversations;
    private final CurrentUserProvider currentUser;


    /** 줄의 결과 글이다. 결과가 아직 없으면 글이 비어 있다. */
    @GetMapping("/api/v1/chat/conversations/{conversationId}/works/{workId}/subtasks/{subtaskId}/result")
    public SubtaskResultView result(@PathVariable UUID conversationId, @PathVariable Long workId, @PathVariable Long subtaskId) {
        CurrentUser user = currentUser.require();
        return reads.result(user, conversations.requireOwnId(user, conversationId), workId, subtaskId);
    }


    /** 줄의 작업 과정이다. 그 하위 작업의 실행(손자 포함)이 마친 도구 호출을 일어난 순서로 준다. {@code last} 가 있으면 마지막 그 줄만 준다. */
    @GetMapping("/api/v1/chat/conversations/{conversationId}/works/{workId}/subtasks/{subtaskId}/steps")
    public SubtaskStepsView steps(@PathVariable UUID conversationId, @PathVariable Long workId, @PathVariable Long subtaskId,
        @RequestParam(required = false) Integer last) {
        CurrentUser user = currentUser.require();
        return reads.steps(user, conversations.requireOwnId(user, conversationId), workId, subtaskId, last);
    }
}

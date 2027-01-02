package com.bifos.assistant.connector.handoff.presentation;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.connector.handoff.presentation.DelegatedAskDtos.AskAnswerRequest;
import com.bifos.assistant.connector.handoff.presentation.DelegatedAskDtos.AskAnswerResponse;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * 일 카드 안의 질문 카드에 답한다(docs/features/agent/delegated-ask/design.md 의 「답하기」). 답은 비서를 거치지 않고 물은 실행으로 가고, 대화에 메시지를
 * 남기지 않는다.
 *
 * <p>누구의 대화인지는 로그인에서만 정한다. 주인의 대화가 아니거나 그 대화의 일의 질문이 아니면 없는 대화와 같은 응답이다(rule-47). 멈춘 하위 작업의 다시 실행은
 * 넘기기 닫기처럼 차례 정하기가 열므로 {@code OpensRun} 을 붙이지 않는다.
 */
@RestController
@RequiredArgsConstructor
public class DelegatedAskController {
    private final DelegatedAskAnswers answers;
    private final ConversationAccess conversations;
    private final CurrentUserProvider currentUser;


    @PostMapping("/api/v1/chat/conversations/{conversationId}/works/{workId}/asks/{askId}/answer")
    public AskAnswerResponse answer(
        @PathVariable UUID conversationId, @PathVariable Long workId, @PathVariable Long askId,
        @RequestBody(required = false) AskAnswerRequest request) {
        if (request == null || request.answers() == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "answers is required");
        }
        CurrentUser user = currentUser.require();
        Long id = conversations.requireOwnId(user, conversationId);
        return AskAnswerResponse.from(answers.answer(user.id(), id, workId, askId, request.answers(), request.selectedOptionIndexes()));
    }
}

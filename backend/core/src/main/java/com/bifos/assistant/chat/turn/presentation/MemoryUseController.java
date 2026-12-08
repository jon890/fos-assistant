package com.bifos.assistant.chat.turn.presentation;

import com.bifos.assistant.chat.conversation.application.dto.MemoryUse;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.ApiException;
import org.springframework.web.bind.annotation.RequestParam;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.MemoryUseService;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.MemoryUseReactionRequest;
import com.bifos.assistant.shared.contract.memory.MemoryScopeView;
import com.bifos.assistant.shared.contract.memory.MemoryUseView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import java.util.List;
import java.util.UUID;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 대화의 답마다 그 실행이 본문을 받은 기억을 읽는다(ADR-20261008 / memory-facts).
 *
 * <p>누구의 대화인지는 로그인에서만 정한다. 응답은 제목과 범위만 싣고 본문은 싣지 않는다.
 */
@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class MemoryUseController {
    private final MemoryUseService uses;
    private final ConversationAccess conversations;
    private final CurrentUserProvider currentUser;

    /** 한 번에 물을 수 있는 실행 번호 수다. */
    static final int MAX_EXECUTION_IDS = 100;


    /**
     * 주소의 번호는 대화의 공개 식별자다. 주인의 대화가 아니면 다른 대화 경로와 같은 응답이다.
     *
     * @param executionIds 쉼표로 나눈 실행 번호. 그 대화 답 줄의 실행만 남긴다. 없으면 대화 전체다(chat-paging 설계 「기억 사용」)
     */
    @GetMapping("/chat/conversations/{conversationId}/memory-uses")
    public List<MemoryUseView> list(@PathVariable UUID conversationId, @RequestParam(required = false) List<Long> executionIds) {
        CurrentUser user = currentUser.require();
        Long number = conversations.requireOwnId(user, conversationId);
        if (executionIds != null && executionIds.size() > MAX_EXECUTION_IDS) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "ask at most " + MAX_EXECUTION_IDS + " executions at once");
        }
        List<MemoryUse> found = executionIds == null ? uses.usesOf(user, number) : uses.usesOf(user, number, executionIds);
        return found.stream()
            .map(MemoryUseController::view)
            .toList();
    }


    /**
     * 「참고한 기억」 항목의 「관련 없음」, 「틀림」 단추다(ADR-20261015 / memory-maintenance). 사건 하나만 남기고 기억 내용은 바꾸지 않는다. 같은
     * 단추를 다시 누르면 사건이 하나 더 남는다.
     */
    @PostMapping("/chat/conversations/{conversationId}/memory-uses/reactions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void react(@PathVariable UUID conversationId, @Valid @RequestBody MemoryUseReactionRequest request) {
        CurrentUser user = currentUser.require();
        uses.react(
            user,
            conversations.requireOwnId(user, conversationId),
            request.executionId(),
            request.memoryId(),
            request.reaction());
    }


    /**
     * 작업 과정의 「기억을 떠올렸어요」 줄에 보일 기억 하나다(ADR-20261008 / memory-facts). 본문은 내지 않는다. {@code toolCallIds}
     * 로 그 줄을 찾는다.
     */
    private static MemoryUseView view(MemoryUse use) {
        return new MemoryUseView(use.executionId(), use.memoryId(), use.title(), MemoryScopeView.fromValue(use.scope().name()), use.toolCallIds());
    }
}

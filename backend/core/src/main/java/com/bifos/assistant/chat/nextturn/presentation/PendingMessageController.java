package com.bifos.assistant.chat.nextturn.presentation;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.PendingMessageRequest;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.PendingQueueView;
import com.bifos.assistant.shared.web.OpensRun;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** turn 이 도는 동안 보낸 글의 대기 줄을 읽고, 더하고, 취소하고, 멈춘 줄을 푸는 경로다(ADR-048). */
@RestController
@RequestMapping("/api/v1/chat/conversations/{conversationId}/pending")
@RequiredArgsConstructor
public class PendingMessageController {

    private final PendingMessageService pending;
    private final CurrentUserProvider currentUser;
    private final ConversationAccess access;
    private final ConversationEntry entry;


    @GetMapping
    public PendingQueueView queue(@PathVariable UUID conversationId) {
        CurrentUser user = currentUser.require();
        return PendingQueueView.from(pending.queue(user, access.requireOwnId(user, conversationId)));
    }


    @OpensRun
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PendingQueueView enqueue(
        @PathVariable UUID conversationId, @Valid @RequestBody PendingMessageRequest request) {
        CurrentUser user = currentUser.require();
        Long id = access.requireOwnId(user, conversationId);
        // 비서가 아닌 대화는 읽기 전용이다(스펙 REQ5). 이미 쌓인 대기 줄의 실행은 막지 않는다.
        entry.requireWritable(user, id);
        return PendingQueueView.from(pending.enqueue(user, id, request.text(), Boolean.TRUE.equals(request.steer()), request.replyMessageId(),
            request.planEdit(), request.source(), request.originExecutionId(), request.askMessageId()));
    }


    @DeleteMapping("/{pendingId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID conversationId, @PathVariable Long pendingId) {
        CurrentUser user = currentUser.require();
        pending.cancel(user, access.requireOwnId(user, conversationId), pendingId);
    }


    /** 「지금 반영」. 「답이 끝나면 할게요」 로 둔 글 하나만 도는 답에 넣는다(mid-turn-message 스펙 DECISION3). */
    @PostMapping("/{pendingId}/steer")
    public PendingQueueView steerNow(@PathVariable UUID conversationId, @PathVariable Long pendingId) {
        CurrentUser user = currentUser.require();
        Long id = access.requireOwnId(user, conversationId);
        entry.requireWritable(user, id);
        return PendingQueueView.from(pending.steerNow(user, id, pendingId));
    }


    @OpensRun
    @PostMapping("/send")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PendingQueueView send(@PathVariable UUID conversationId) {
        CurrentUser user = currentUser.require();
        Long id = access.requireOwnId(user, conversationId);
        entry.requireWritable(user, id);
        return PendingQueueView.from(pending.release(user, id));
    }
}

package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** 읽기 전용 대화에서 사용자가 로그인을 마쳤다고 알리면 같은 대화에서 이어 간다. */
@Slf4j
@Service
@RequiredArgsConstructor
class HandoffLoginContinuation {

    private static final String RESUME_FAILED = "로그인 뒤 작업을 이어 가지 못했어요. 다시 맡겨 주세요.";

    private final ConversationAccess access;
    private final ConversationEntry entry;
    private final AgentService agents;
    private final TurnCancellation turns;
    private final ChatService chat;
    private final ConversationEventHub events;
    private final ConversationNotices notices;
    private final BackgroundTasks tasks;


    boolean requiresServerResume(CurrentUser user, Long conversationId) {
        return !entry.writable(user, access.requireOwn(user, conversationId));
    }


    HandoffCloseResult resume(CurrentUser user, Long conversationId, BooleanSupplier close) {
        var conversation = access.requireOwn(user, conversationId);
        var agent = agents.requireById(conversation.agentId());
        agents.requireStartable(user, agent.code());
        TurnHandle handle = turns.open(user.id(), conversationId);
        boolean started = false;
        try {
            if (!close.getAsBoolean()) {
                return HandoffCloseResult.ALREADY_CLOSED;
            }
            tasks.start("login-continuation-" + conversationId, () -> run(user, conversationId, handle));
            started = true;
            return HandoffCloseResult.RESUMED;
        } finally {
            if (!started) {
                turns.close(handle);
            }
        }
    }


    private void run(CurrentUser user, Long conversationId, TurnHandle handle) {
        try {
            chat.runLoginContinuation(user, conversationId, handle, event -> events.publish(conversationId, event));
        } catch (RuntimeException ex) {
            log.warn("로그인 뒤 이어 가기에 실패했다 conversationId={} kind={}", conversationId, ex.getClass().getSimpleName());
            ErrorCode code = ex instanceof ApiException api ? api.code() : ErrorCode.INTERNAL_ERROR;
            events.publish(conversationId, ChatEvent.error(code.name(), RESUME_FAILED));
            notices.post(conversationId, RESUME_FAILED);
        } finally {
            turns.close(handle);
        }
    }
}

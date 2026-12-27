package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.nextturn.application.port.HeldContinuations;
import com.bifos.assistant.chat.nextturn.application.port.RoomCards;
import com.bifos.assistant.chat.room.application.RoomContext;
import com.bifos.assistant.chat.turn.application.port.WaitingAsksSource;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.repository.ConversationSessionExecutions;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

/**
 * 기본 대화에 지금 session 에서 이어질 일이 남았는지 본다. 남은 방의 날을 미리 넘기면 이어 가는 답이 도구 결과 대신 요약만 받는다. 규칙은
 * {@code docs/features/chat/single-chat-ui/design.md} 의 「어제 요약 미리 만들기」 가 갖는다.
 */
@Component
@RequiredArgsConstructor
class RoomOpenEnds {

    private final ChatMessageRepository messages;
    private final ConversationSessionExecutions executions;
    private final RoomContext roomContext;
    private final List<HeldContinuations> held;
    private final WaitingAsksSource asks;
    private final List<RoomCards> cards;


    /** 다시 시도할 답이 있거나, 미뤄 둔 이어 가기가 있거나, 지금 session 의 카드가 사용자의 답을 기다리는가. */
    boolean any(Conversation room) {
        return endsWithoutAnswer(room.id())
            || lastRunUnfinished(room)
            || held.stream().anyMatch(source -> source.conversations().contains(room.id()))
            || cardWaits(room);
    }


    /** 지금 session 에서 띄운 카드나 질문이 열려 있는가. 지난 session 에서 버려 둔 카드까지 세면 그 방은 날마다 미리 넘기지 못한다. */
    private boolean cardWaits(Conversation room) {
        Instant since = roomContext.sessionStartedAt(room).orElse(Instant.EPOCH);
        return cards.stream().anyMatch(source -> source.anyOpen(room.userId(), room.id(), since))
            || asks.waiting(room.userId(), room.id()).stream().anyMatch(ask -> !ask.askedAt().isBefore(since));
    }


    /**
     * 답을 받지 못한 질문으로 끝난 방인가. 요약 줄이 그 질문 뒤에 남으면 화면이 「다시 시도」 를 그리지 않으므로 첫 메시지나 다시 시도에 맡긴다.
     */
    private boolean endsWithoutAnswer(Long conversationId) {
        return lastIdOf(conversationId, MessageRole.USER) > lastIdOf(conversationId, MessageRole.ASSISTANT);
    }


    /** 지금 session 의 마지막 실행이 성공하지 못했는가. 실패하거나 멈춘 답은 다시 시도할 수 있고, 다시 시도는 그 session 에서 이어야 한다. */
    private boolean lastRunUnfinished(Conversation room) {
        return executions.findRootStatusesLatestFirst(room.id(), room.hermesRootSessionId(), PageRequest.of(0, 1)).stream()
            .anyMatch(status -> status != ExecutionStatus.SUCCEEDED);
    }


    private long lastIdOf(Long conversationId, MessageRole role) {
        return messages.findByConversationIdAndRoleOrderByIdDesc(conversationId, role, PageRequest.of(0, 1)).stream()
            .mapToLong(message -> message.id())
            .findFirst()
            .orElse(0L);
    }
}

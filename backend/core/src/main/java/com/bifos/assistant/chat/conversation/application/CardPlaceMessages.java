package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사람 차례가 된 일 카드를 옮겨 그릴 메시지를 고른다(docs/features/agent/work-in-view/design.md 의 "옮길 자리 계산"). 그 시각에 대화의 마지막이던 메시지다.
 *
 * <p>답은 turn 이 끝날 때 저장되어, 그 turn 안에서 생긴 사람 차례보다 저장 시각이 늦다. 그래서 답은 저장 시각이 아니라 그 답을 만든 실행이 시작한 시각으로 본다.
 * 사람 메시지와 알림 줄은 저장 시각이다.
 */
@Component
@RequiredArgsConstructor
public class CardPlaceMessages {

    /** 그 시각 뒤에 저장된 답 가운데 실행 시작 시각을 볼 개수다. 그 시각에 돌던 turn 의 답은 바로 뒤에 저장되므로 앞쪽 몇 줄만 보면 된다. */
    private static final int LATER_ANSWERS = 20;

    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;


    /** 그 대화에서 그 시각에 마지막이던 메시지 번호다. 그 시각 전의 메시지가 없으면 비어 있다. */
    @Transactional(readOnly = true)
    public Optional<Long> lastAt(Long conversationId, Instant at) {
        Long saved = messages.findFirstByConversationIdAndCreatedAtLessThanEqualOrderByIdDesc(conversationId, at)
            .map(ChatMessage::id)
            .orElse(null);
        List<ChatMessage> later = messages.findByConversationIdAndIdGreaterThanAndRoleOrderByIdAsc(conversationId, saved == null ? 0L : saved,
            MessageRole.ASSISTANT, PageRequest.of(0, LATER_ANSWERS));
        List<Long> runIds = later.stream().map(ChatMessage::executionId).filter(Objects::nonNull).distinct().toList();
        Map<Long, Instant> starts = runIds.isEmpty() ? Map.of()
            : executions.findAllById(runIds).stream().collect(Collectors.toMap(AgentExecution::id, AgentExecution::startedAt,
                (first, second) -> first, HashMap::new));
        Long started = later.stream()
            .filter(message -> message.executionId() != null && starts.containsKey(message.executionId())
                && !starts.get(message.executionId()).isAfter(at))
            .map(ChatMessage::id)
            .max(Long::compare)
            .orElse(null);
        return Optional.ofNullable(started != null ? started : saved);
    }

}

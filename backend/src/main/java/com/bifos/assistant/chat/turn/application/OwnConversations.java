package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.delivery.application.dto.FailedDelivery;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.infra.ResultDeliveryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 요청자의 지우지 않은 대화와 그 대화의 turn 을 누가 시작했는지 읽는다. 먼저 알리기의 판정이 읽는다.
 *
 * <p>{@code attention} 이 이 패키지의 저장소를 바로 import 하지 않도록 읽기 메서드만 둔다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class OwnConversations {

    private final ConversationRepository conversations;
    private final ChatMessageRepository messages;
    private final ResultDeliveryRepository deliveries;
    private final ExecutionQuestions questions;


    /**
     * 번호들 가운데 요청자의 것이고 지우지 않은 대화만 번호로 묶어 낸다.
     *
     * <p>빈 {@code in} 절은 데이터베이스마다 다르게 동작하므로 번호가 비면 읽지 않는다.
     */
    public Map<Long, Conversation> activeOf(CurrentUser user, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return conversations.findAllById(ids).stream()
            .filter(conversation -> user.id().equals(conversation.userId()))
            .filter(conversation -> conversation.deletedAt() == null)
            .collect(Collectors.toMap(Conversation::id, Function.identity()));
    }


    /**
     * 번호들 가운데 요청자의 것이고 살펴보기 보고를 보일 대화를 번호로 묶어 낸다. 지우지 않은 대화와, 정리기가 지운 점검 자리다. 점검 자리는 다 쓰면
     * 지운 것이 되지만 그 보고는 사용자가 지운 것이 아니라서다. 사용자가 지운 다른 대화의 보고는 뺀다.
     */
    public Map<Long, Conversation> reportHomesOf(CurrentUser user, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return conversations.findAllById(ids).stream()
            .filter(conversation -> user.id().equals(conversation.userId()))
            .filter(conversation -> conversation.deletedAt() == null || conversation.purpose() == ConversationPurpose.CHECK_RUN)
            .collect(Collectors.toMap(Conversation::id, Function.identity()));
    }


    /**
     * 그 시각에 시작한 그 실행의 turn 을 사용자가 보냈는지 본다. 예약 작업의 turn 은 지시를 사용자 글로 저장하므로 사용자가 보낸 turn 에 든다.
     *
     * <ol>
     * <li>결과 전달 묶음의 마지막 시도가 그 실행이면 결과를 전하는 자동 turn 이라 거짓이다. 그 실패는 묶음의 실패로 따로 센다.
     * <li>실행에 질문 메시지가 이어졌으면 사람이 보낸 질문이나 다시 생성이라 참이다.
     * <li>그 밖에는 그 시각까지 그 대화에 저장된 가장 최근 메시지가 사용자 글일 때만 참이다. 예약 작업은 지시를 저장한 뒤 바로 시작한다.
     * 알림 줄 뒤에 연 자동 turn 과, 알림 줄 없이 맡긴 답 뒤에 연 위임 결과의 turn(multi-task-card 설계 DECISION16)은 거짓이다. 그 turn 을
     * 다시 전달해 마지막 시도가 아니게 돼도 그렇다.
     * </ol>
     *
     * <p>실패한 turn 에는 답 메시지가 없을 수 있어 실행의 시작 시각으로 찾는다.
     */
    public boolean startedByUser(Long conversationId, Long executionId, Instant startedAt) {
        if (deliveries.existsByLastAttemptExecutionId(executionId)) {
            return false;
        }
        if (questions.messageIdOf(executionId).isPresent()) {
            return true;
        }
        return messages.findTopByConversationIdAndCreatedAtLessThanEqualOrderByIdDesc(conversationId, startedAt)
            .map(ChatMessage::role)
            .filter(MessageRole.USER::equals)
            .isPresent();
    }


    /**
     * {@code since} 뒤에 {@code FAILED} 로 바뀐 요청자의 결과 전달 묶음을 대화마다 가장 최근 하나씩 최근 순으로 낸다.
     *
     * <p>지운 대화의 묶음은 뺀다. 묶음의 상태를 저장하거나 고치지 않는다.
     */
    public List<FailedDelivery> failedDeliveriesOf(CurrentUser user, Instant since) {
        Map<Long, FailedDelivery> latest = new LinkedHashMap<>();
        deliveries
            .findFailedOfUser(user.id(), since)
            .forEach(delivery -> latest.putIfAbsent(
                delivery.conversationId(),
                new FailedDelivery(
                    delivery.id(),
                    delivery.conversationId(),
                    delivery.attemptCount(),
                    delivery.updatedAt())));
        return List.copyOf(latest.values());
    }
}

package com.bifos.assistant.chat.nextturn.application;

import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationStarted;
import com.bifos.assistant.chat.nextturn.application.dto.SubtaskDelegationSettled;
import com.bifos.assistant.chat.turn.application.ConversationEventHub;
import com.bifos.assistant.chat.turn.application.DelegationLines;
import com.bifos.assistant.chat.turn.application.TurnResponseTimes;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.dto.DelegationLine;
import java.util.Optional;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * 대화의 turn 이 바로 맡긴 위임이 시작하고 끝날 때 그 대화를 보는 모든 창에 {@code delegation} 사건을 보낸다
 * (docs/features/agent/agent-team/design.md 의 「PR2 협업 보이기」).
 *
 * <p>위임은 turn 의 SSE 와 다른 스레드에서 돌고 turn 이 끝난 뒤에도 끝나므로 대화 단위 SSE 로만 보낸다. 손자 위임은 보내지 않는다.
 * 보내다 실패해도 위임과 결과 전달에는 영향이 없다. 화면은 이력을 다시 읽어 줄을 맞춘다.
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class DelegationLineNotifier {
    private final DelegationLines lines;
    private final ConversationRepository conversations;
    private final ConversationEventHub hub;
    private final TurnResponseTimes responseTimes;


    @EventListener
    public void onStarted(DelegationStarted event) {
        publish(event.conversationId(), event.executionId(), lines::directDelegation);
        // 맡긴 일 카드가 처음 뜬 때는 그 일을 맡긴 turn 의 첫 표시 후보다(응답 시간 추이 스펙 DECISION29)
        responseTimes.cardShown(event.executionId());
    }


    @EventListener
    @Order(Ordered.HIGHEST_PRECEDENCE)
    public void onFinished(DelegationFinished event) {
        publish(event.conversationId(), event.executionId(), lines::finishedStandaloneDelegation);
    }


    @EventListener
    public void onSubtaskSettled(SubtaskDelegationSettled event) {
        publish(event.conversationId(), event.executionId(), lines::settledSubtaskDelegation);
    }


    private void publish(Long conversationId, Long executionId, Function<Long, Optional<DelegationLine>> read) {
        if (conversationId == null || executionId == null) {
            return;
        }
        try {
            read.apply(executionId)
                .ifPresent(line -> conversations.findById(conversationId)
                    .map(Conversation::publicId)
                    .ifPresent(publicId -> hub.publish(conversationId, ChatEvent.delegation(publicId, line))));
        } catch (RuntimeException ex) {
            log.warn(
                "맡긴 줄의 상태를 화면에 알리지 못했다 executionId={} kind={}",
                executionId,
                ex.getClass().getSimpleName());
        }
    }
}

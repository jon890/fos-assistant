package com.bifos.assistant.connector.browserlock.application;

import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.NextTurnDispatcher;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseView;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 열린 카드 하나를 마치고 멈춘 일을 이어 간다(docs/features/browser/browser-lock/flow.md 의 「카드를 마친 뒤 이어 가기」). 대화 번호 없이 요청자와 카드
 * 번호로 찾으므로 화면에서 열 수 없는 대화의 카드도 마친다. 다른 카드는 닫지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserHandoffFinisher {

    private final ConnectorHandoffRepository handoffs;
    private final HandoffButtons buttons;
    private final BrowserTurns turns;
    private final BrowserTurnSeats seats;
    private final AgentExecutionRepository executions;
    private final ConversationRepository conversations;
    private final ConversationEntry entry;
    private final PendingMessageService pending;
    private final NextTurnDispatcher dispatcher;


    /**
     * 요청자의 열린 카드 하나만 닫고 이어 간다.
     *
     * @throws ApiException 요청자의 열린 카드가 아니면 {@code CONVERSATION_NOT_FOUND}. 남의 카드와 없는 카드가 같은 응답이다. 카드를 닫다 실패하면 그
     * 예외를 그대로 던진다
     */
    public HandoffCloseView finish(CurrentUser user, UUID handoffId) {
        ConnectorAction card = handoffs.findByPublicId(handoffId)
            .filter(found -> Objects.equals(found.userId(), user.id()) && open(found))
            .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this handoff does not exist"));
        Resumed done = null;
        try {
            List<Runnable> sends = new ArrayList<>();
            done = closeAndContinue(user, card, sends);
            sends.forEach(Runnable::run);
            return done.view();
        } finally {
            if (done == null || done.key().isEmpty()) {
                // 이어 가지 않았으면 표시를 풀어 그 자리를 보통 판정으로 돌려보낸다
                executions.findById(card.originExecutionId()).map(BrowserTurnKeys::of)
                    .ifPresent(key -> turns.holdForHandOver(user.id(), key, false));
            }
            turns.refresh(user.id());
        }
    }


    /** 그 일의 자리를 이어 가는 중으로 표시하고 카드를 닫는다. 답이 {@code CONTINUE} 면 그 카드의 글을 {@code sends} 에 더한다. 실패는 부르는 쪽에 넘긴다. */
    private Resumed closeAndContinue(CurrentUser user, ConnectorAction card, List<Runnable> sends) {
        Optional<String> key = executions.findById(card.originExecutionId())
            .filter(execution -> Objects.equals(execution.userId(), user.id()))
            .map(BrowserTurnKeys::of);
        key.ifPresent(held -> seats.resuming(user.id(), held, card.conversationId()));
        HandoffCloseView closed = buttons.finishFromBand(user, card);
        if (closed.result() == HandoffCloseResult.CONTINUE) {
            String text = card.handoff().need().doneFor(closed.siteName())
                + turns.resumeNote(user.id(), card.handoff().at()).map(note -> " " + note).orElse("");
            sends.add(() -> send(user, card, text));
            return new Resumed(closed, key);
        }
        return new Resumed(closed, closed.result() == HandoffCloseResult.RESUMED ? key : Optional.empty());
    }


    /** 카드 하나를 닫은 결과와 이어 간 일의 열쇠다. */
    private record Resumed(HandoffCloseView view, Optional<String> key) {
    }


    /**
     * 닫은 카드의 글을 넣는다. 쓸 수 있는 대화는 대기 메시지로, 읽기 전용 대화는 이어 가는 turn 으로 넣는다. 카드는 이미 닫혔으므로 대기 메시지를 넣지 못하면
     * 이어 가는 turn 으로 넣어 멈춘 일이 이어지게 한다. 넣은 뒤 다음 turn 을 열지 못하면 글은 대기 줄에 남아 다음 turn 이 가져가므로 다시 넣지 않는다.
     */
    void send(CurrentUser user, ConnectorAction card, String text) {
        Conversation conversation = conversations.findById(card.conversationId()).orElse(null);
        if (conversation == null || !entry.writable(user, conversation)) {
            buttons.continueAfterFinish(user, card, text);
            return;
        }
        try {
            // 카드 단추가 만든 글이라 화면이 말풍선을 그리지 않는다
            boolean evaluation = card.originExecutionId() != null && executions.findById(card.originExecutionId())
                .map(AgentExecution::quotaScope).orElse(null) == QuotaScope.EVALUATION;
            pending.enqueueCard(user, conversation.id(), text, evaluation);
        } catch (RuntimeException ex) {
            log.warn("browser handoff finish pending message failed actionId={} kind={}", card.publicId(), ex.getClass().getSimpleName());
            buttons.continueAfterFinish(user, card, text);
            return;
        }
        try {
            dispatcher.tryNext(conversation.id());
        } catch (RuntimeException ex) {
            log.warn("browser handoff finish next turn failed actionId={} kind={}", card.publicId(), ex.getClass().getSimpleName());
        }
    }


    private static boolean open(ConnectorAction card) {
        return card.handoff() != null && card.handoff().need() != null && card.handoff().closedAt() == null && card.conversationId() != null;
    }
}

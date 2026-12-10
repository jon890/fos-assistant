package com.bifos.assistant.connector.browserlock.application;

import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.lock.application.dto.BrowserGivenBack;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.NextTurnDispatcher;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseView;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 「돌려주기」 뒤에 멈춘 일을 이어 간다(docs/features/browser/browser-lock/design.md 의 「돌려주기와 이어 가기」, 스펙 REQ7, DECISION18, DECISION31,
 * DECISION32).
 *
 * <p>고르는 카드는 셋이다. 멈춘 일의 카드에서 눌렀으면 그 카드, 이번 가져오기 뒤에 생긴 열린 「사람이 브라우저를 쓰는 중」 카드, 사람 차지를 만드는 열린 브라우저
 * 넘기기 카드다. 카드마다 그 일의 자리를 "돌려주는 중" 으로 표시한 뒤 「다 했어요」 와 같은 길({@link HandoffButtons#closeForGiveBack})로 닫는다. 답이
 * {@code CONTINUE} 면 그 카드의 정해 둔 글을 서버가 넣는다. 쓸 수 있는 대화는 대기 메시지로, 읽기 전용 대화는 이어 가는 turn 으로 넣는다. 카드마다 따로
 * 처리해 하나가 실패해도 다른 카드는 이어 간다. 처리가 끝나면 이어 가지 않은 자리의 표시를 푼다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserGiveBackResumer {

    /** 웹 {@code handoff.ts} 의 {@code HANDOFF_TEXT} 와 같은 「다 했어요」 글이다. 서버가 넣으므로 같은 글을 갖는다. */
    private static final Map<HandoffNeed, String> DONE = Map.ofEntries(
        Map.entry(HandoffNeed.LOGIN, "「내 브라우저」에서 로그인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요."),
        Map.entry(HandoffNeed.SIMPLE_AUTH, "「내 브라우저」에서 간편인증을 마쳤어요. 지금 화면을 다시 읽고 멈춘 단계부터 이어서 해 주세요."),
        Map.entry(HandoffNeed.CAPTCHA, "「내 브라우저」에서 보안 확인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요."),
        Map.entry(HandoffNeed.DEVICE_CHECK, "「내 브라우저」에서 기기 인증을 마쳤어요. 멈춘 단계부터 이어서 해 주세요."),
        Map.entry(HandoffNeed.BOT_CHECK, "「내 브라우저」에서 자동 접속 확인을 마쳤어요. 멈춘 단계부터 이어서 해 주세요."),
        Map.entry(HandoffNeed.UNEXPECTED_PAGE, "「내 브라우저」에서 화면을 확인했어요. 멈춘 단계부터 이어서 해 주세요."),
        Map.entry(HandoffNeed.HUMAN_BROWSER, "「내 브라우저」를 돌려줬어요. 멈춘 단계부터 이어서 해 주세요."),
        Map.entry(HandoffNeed.CONNECTION, "연결을 마쳤어요. 멈춘 단계부터 이어서 해 주세요."),
        Map.entry(HandoffNeed.PAYMENT, "「내 브라우저」에서 결제를 마쳤어요. 주문을 확인해 주세요."),
        Map.entry(HandoffNeed.PAYMENT_AUTH, "「내 브라우저」에서 결제 인증을 마쳤어요. 주문을 확인해 주세요."),
        Map.entry(HandoffNeed.TAB_CHECK, "「내 브라우저」에서 탭을 확인했어요."),
        Map.entry(HandoffNeed.HUMAN_STEP, "「내 브라우저」에서 마지막 단추를 직접 눌렀어요. 그다음부터 이어서 해 주세요."));
    /** 웹 {@code HANDOFF_OTHERS_KEPT} 와 같은 끝 말이다. 대화에 멈춘 일이 여럿이어도 그 사이트의 일만 이어 가게 한다. */
    private static final String OTHERS_KEPT = "다른 일은 그대로 두세요.";

    private final ConnectorHandoffRepository handoffs;
    private final ConnectorBrowserHumanCards humanCards;
    private final HandoffButtons buttons;
    private final BrowserHumanCharge charge;
    private final BrowserTurns turns;
    private final BrowserTurnSeats seats;
    private final AgentExecutionRepository executions;
    private final AppUserRepository users;
    private final ConversationRepository conversations;
    private final ConversationEntry entry;
    private final PendingMessageService pending;
    private final NextTurnDispatcher dispatcher;


    @EventListener
    public void onGivenBack(BrowserGivenBack event) {
        Set<String> resumed = new HashSet<>();
        try {
            // 카드를 모두 닫은 뒤에 글을 넣는다. 앞 카드의 글이 연 turn 이 사람 메시지로 저장되면 뒤 카드의 닫기가 그 글을 사람이 넘어간 것으로 보기 때문이다
            List<Runnable> sends = new ArrayList<>();
            users.findById(event.userId())
                .map(user -> new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role()))
                .ifPresent(user -> cards(event).values().forEach(card -> resume(user, card, sends).key().ifPresent(resumed::add)));
            sends.forEach(send -> {
                try {
                    send.run();
                } catch (RuntimeException ex) {
                    log.warn("browser give back send failed userId={} kind={}", event.userId(), ex.getClass().getSimpleName());
                }
            });
        } catch (RuntimeException ex) {
            log.warn("browser give back resume failed userId={} kind={}", event.userId(), ex.getClass().getSimpleName());
        } finally {
            event.marked().stream().filter(key -> !resumed.contains(key))
                .forEach(key -> turns.holdForHandOver(event.userId(), key, false));
            turns.refresh(event.userId());
        }
    }


    /** 이어 갈 카드다. 멈춘 일의 카드, 이번 가져오기 뒤의 사람이 쓰는 중 카드, 사람 차지를 만드는 카드 순서이고 같은 카드는 한 번이다. */
    private Map<Long, ConnectorAction> cards(BrowserGivenBack event) {
        Map<Long, ConnectorAction> cards = new LinkedHashMap<>();
        Optional.ofNullable(event.handoffId()).flatMap(handoffs::findByPublicId)
            .filter(card -> Objects.equals(card.userId(), event.userId()) && open(card))
            .ifPresent(card -> cards.put(card.id(), card));
        if (event.heldAt() != null) {
            handoffs.findOpenHandoffsSince(event.userId(), event.heldAt()).stream()
                .filter(card -> card.handoff().need() == HandoffNeed.HUMAN_BROWSER)
                .forEach(card -> cards.putIfAbsent(card.id(), card));
        }
        HumanCharge now = charge.read(event.userId());
        if (now.startedAt() != null) {
            handoffs.findOpenHandoffsSince(event.userId(), now.startedAt()).stream()
                .filter(card -> humanCards.charges(card, now.startedAt(), now.activeAt()))
                .forEach(card -> cards.putIfAbsent(card.id(), card));
        }
        return cards;
    }


    /**
     * 띠의 「다 했어요」 다(설계 「PR2 화면과 API」 의 {@code POST /api/v1/handoffs/{handoffId}/finish}). 요청자의 열린 카드 하나만 돌려주기와 같은
     * 처리로 닫고 이어 간다. 사람이 가져온 차례({@code human_held_at})는 건드리지 않고 다른 카드도 닫지 않는다. 대화 번호 없이 찾으므로 화면에서 열 수 없는
     * 대화의 카드도 마친다.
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
            // 돌려주기와 달리 카드 처리의 실패를 삼키지 않는다. 띠가 성공처럼 보이지 않게 오류로 답한다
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


    /**
     * 카드 하나를 닫고 이어 간다. 넣을 글은 {@code sends} 에 모아 모든 카드를 닫은 뒤 넣는다. 이어 간 일의 차례 열쇠를 돌려준다. 실패하면 열쇠가 비어 있고 그
     * 카드는 열린 채 남아 카드의 단추로 다시 할 수 있다.
     */
    private Resumed resume(CurrentUser user, ConnectorAction card, List<Runnable> sends) {
        try {
            return closeAndContinue(user, card, sends);
        } catch (RuntimeException ex) {
            log.warn("browser give back card failed actionId={} kind={}", card.publicId(), ex.getClass().getSimpleName());
            return new Resumed(HandoffCloseView.of(HandoffCloseResult.ALREADY_CLOSED), Optional.empty());
        }
    }


    /** 그 일의 자리를 "돌려주는 중" 으로 표시하고 카드를 닫는다. 답이 {@code CONTINUE} 면 그 카드의 글을 {@code sends} 에 더한다. 실패는 부르는 쪽에 넘긴다. */
    private Resumed closeAndContinue(CurrentUser user, ConnectorAction card, List<Runnable> sends) {
        Optional<String> key = executions.findById(card.originExecutionId())
            .filter(execution -> Objects.equals(execution.userId(), user.id()))
            .map(BrowserTurnKeys::of);
        key.ifPresent(held -> seats.resuming(user.id(), held, card.conversationId()));
        HandoffCloseView closed = buttons.closeForGiveBack(user, card);
        if (closed.result() == HandoffCloseResult.CONTINUE) {
            String text = doneText(closed.siteName(), card.handoff().need())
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
            buttons.continueAfterGiveBack(user, card, text);
            return;
        }
        try {
            pending.enqueue(user, conversation.id(), text);
        } catch (RuntimeException ex) {
            log.warn("browser give back pending message failed actionId={} kind={}", card.publicId(), ex.getClass().getSimpleName());
            buttons.continueAfterGiveBack(user, card, text);
            return;
        }
        try {
            dispatcher.tryNext(conversation.id());
        } catch (RuntimeException ex) {
            log.warn("browser give back next turn failed actionId={} kind={}", card.publicId(), ex.getClass().getSimpleName());
        }
    }


    /** 그 카드의 「다 했어요」 글이다. 웹 {@code handoffDoneText} 와 같은 모양이다. */
    static String doneText(String site, HandoffNeed need) {
        String done = DONE.getOrDefault(need, DONE.get(HandoffNeed.HUMAN_BROWSER));
        return site == null || site.isBlank() ? done + " " + OTHERS_KEPT : "[" + site + "] " + done + " " + OTHERS_KEPT;
    }


    private static boolean open(ConnectorAction card) {
        return card.handoff() != null && card.handoff().need() != null && card.handoff().closedAt() == null && card.conversationId() != null;
    }
}

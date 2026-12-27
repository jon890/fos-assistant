package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.mcp.browser.application.port.EarlierLoginCards;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 실행이 브라우저를 쓰기 직전에 차례를 청하고, 차례가 아니면 모델에게 줄 글을 정한다(docs/features/agent/multi-task-card/design.md 의 「브라우저
 * 차례(PR3)」). 브라우저를 쓰는 플러그인 도구의 판정과 Control Plane 브라우저 도구가 함께 쓴다.
 *
 * <p>하위 작업은 막는 글을 받고 짧게 끝난 뒤 브라우저 대기로 멈췄다가 차례가 오면 같은 session 으로 이어 간다. 그 밖의 실행(사람의 turn, 예약 작업, 먼저
 * 살펴보기)은 {@code browser_turn_wait} 를 되풀이해 그 답 안에서 기다린다.
 */
@Component
@RequiredArgsConstructor
public class BrowserTurnRequests {

    /** 하위 작업이 차례가 아닐 때 받는 글이다. */
    public static final String SUBTASK_BLOCKED = "브라우저 차례가 아니다. 다른 일이 사용자의 브라우저를 쓰고 있다. 지금 단계에서 멈추고 짧게 끝낸다. "
        + "차례가 오면 이어 간다.";
    /** 하위 작업이 아닌 실행이 차례가 아닐 때 받는 글이다. */
    public static final String TURN_BLOCKED = "브라우저 차례가 아니다. 다른 일이 사용자의 브라우저를 쓰고 있다. browser_turn_wait 도구를 불러 차례를 "
        + "기다린 뒤 같은 호출을 다시 한다.";
    /** 사람이 브라우저를 쥔 동안 하위 작업이 받는 글이다. */
    public static final String SUBTASK_HUMAN = "사용자가 다른 카드로 브라우저를 쓰는 중이다. 지금 단계에서 멈추고 짧게 끝낸다. 사용자가 그 카드를 마치면 이어 간다.";
    /** 사람이 브라우저를 쥔 동안 하위 작업이 아닌 실행이 받는 글이다. */
    public static final String TURN_HUMAN = "사용자가 다른 카드로 브라우저를 쓰는 중이다. browser_turn_wait 도구로 기다린 뒤 같은 호출을 다시 한다. 사용자가 그만 기다리라고 하면 "
        + "멈춘다.";
    /** 너무 오래 기다려 포기했을 때의 글이다(browser-lock 스펙 REQ10). */
    public static final String GAVE_UP = "브라우저를 오래 쓸 수 없어 포기했다. 브라우저 도구를 다시 부르지 않는다. 사용자에게 「브라우저를 오래 쓸 수 없어 멈췄어요. "
        + "다시 말씀해 주시면 이어 할게요」 처럼 까닭을 알리고 끝낸다.";
    /** 답 안에서 기다리는 실행은 실행 한도가 이만큼 남으면 먼저 포기한다. 까닭을 알리고 끝낼 시간이다. */
    static final Duration RUN_MARGIN = Duration.ofMinutes(1);
    /** 이 일이 사람에게 넘긴 카드가 열려 있을 때의 글이다. */
    public static final String HANDED = "사용자에게 넘긴 카드가 열려 있다. 브라우저 도구를 다시 부르지 않고 지금 단계에서 짧게 끝낸다. 사용자가 카드를 마치면 이어 간다.";
    /** 하위 작업이 아닌 실행이 제가 띄운 카드로 막혔을 때의 글이다. 카드를 마치면 그 답이 이어 간다. */
    public static final String TURN_HANDED = HANDED + " 이번 부탁에서 아직 하지 못한 일이 있으면 무엇을 못 했는지와, 카드를 마치면 이어 한다는 것을 사용자에게 알린다.";
    /**
     * 같은 대화의 앞 답이 띄운 카드로 막혔을 때의 글이다. 그 카드를 마치면 앞 답의 일이 이어지고 새 부탁은 이어진다는 보장이 없으므로, 이어 한다고 약속하지 않고 다시 말해
     * 달라고 하게 한다.
     */
    public static final String EARLIER_CARD = "사용자가 이 대화에서 먼저 넘긴 카드로 브라우저를 쓰는 중이다. 브라우저 도구를 다시 부르지 않고 지금 단계에서 짧게 끝낸다. 이번 부탁은 저절로 이어지지 "
        + "않는다. 무엇을 못 했는지와, 카드를 마친 뒤 이번 부탁을 다시 말해 달라는 것을 사용자에게 알린다.";

    private final BrowserTurns turns;
    private final LiveProperties<BrowserTurnProperties> properties;
    private final BrowserTurnSeats seats;
    private final LiveProperties<HermesProperties> hermes;
    private final Clock clock;
    private final ObjectProvider<EarlierLoginCards> earlierCards;


    /** 차례를 청한다. 차례이면 비어 있고, 아니면 모델에게 줄 글이다. */
    public Optional<String> refusal(AgentExecution caller) {
        BrowserTurnAnswer answer = request(caller);
        return answer.granted() ? Optional.empty() : Optional.of(text(answer.reason(), caller.subtaskId() != null));
    }


    /** 다른 일이 브라우저 차례를 쥐었는가. 차례를 청하거나 적지 않는다. 아무도 쥐지 않았으면 거짓이다. */
    public boolean otherHolds(AgentExecution caller) {
        String key = BrowserTurnKeys.of(caller);
        return turns.holder(caller.userId()).filter(held -> !held.equals(key)).isPresent();
    }


    /** 차례를 청한 답이다. 사용자가 새로 부탁했는데 앞 답이 띄운 로그인 카드가 막으면, 아직 손대지 않은 카드의 자리를 받아 다시 청한다. */
    public BrowserTurnAnswer request(AgentExecution caller) {
        BrowserTurnAnswer answer = ask(caller);
        return blockedByCard(caller, answer) && earlierCards.getObject().yieldTo(caller) ? ask(caller) : answer;
    }


    private BrowserTurnAnswer ask(AgentExecution caller) {
        return turns.request(caller.userId(), BrowserTurnKeys.of(caller), caller.conversationId(), caller.subtaskId() != null);
    }


    /** 사용자의 글로 시작한 답이 다른 답의 카드로 막혔는가. 이어 가는 답과 예약 작업, 하위 작업은 카드를 거두지 않는다. */
    private static boolean blockedByCard(AgentExecution caller, BrowserTurnAnswer answer) {
        return caller.questionMessageId() != null && caller.subtaskId() == null && caller.parentExecutionId() == null
            && (answer.reason() == BrowserTurnReason.HUMAN || answer.reason() == BrowserTurnReason.HELD || answer.reason() == BrowserTurnReason.EARLIER_CARD);
    }


    /**
     * 차례를 받은 도구가 도는 도중에 사람이 카드로 브라우저를 넘겨받아 끝났다. 차례를 다시 청한 답을 준다. 사람이 벌써 마쳤으면 그대로 이어 간다.
     */
    public BrowserTurnAnswer interrupted(AgentExecution caller) {
        return request(caller);
    }


    /** 사유마다 모델에게 줄 글이다. */
    public static String text(BrowserTurnReason reason, boolean subtask) {
        return switch (reason) {
            case HELD -> "다른 작업이 확인을 기다리며 브라우저 화면을 쓰고 있다. " + (subtask ? SUBTASK_BLOCKED : TURN_BLOCKED);
            case HUMAN -> subtask ? SUBTASK_HUMAN : TURN_HUMAN;
            case HANDED -> subtask ? HANDED : TURN_HANDED;
            case EARLIER_CARD -> EARLIER_CARD;
            case GAVE_UP -> GAVE_UP;
            case GRANTED, OTHER -> subtask ? SUBTASK_BLOCKED : TURN_BLOCKED;
        };
    }


    /** 하위 작업이 아닌 실행이 차례를 기다린다. 상한까지 기다리고 그때의 답을 준다. 받은 차례는 다음 브라우저 호출이 쓴다. */
    public BrowserTurnAnswer await(AgentExecution caller) {
        String key = BrowserTurnKeys.of(caller);
        if (expired(caller, key)) {
            return giveUp(caller, key);
        }
        BrowserTurnAnswer answer = turns.await(caller.userId(), key, caller.conversationId(), properties.current().waitMax());
        return !answer.granted() && answer.reason() != BrowserTurnReason.HANDED && answer.reason() != BrowserTurnReason.EARLIER_CARD && expired(caller, key) ? giveUp(caller, key) : answer;
    }


    /**
     * 기다림 상한이 지났는가. 처음 막힌 때부터 {@code give-up-after} 이거나, 그 실행의 한도가 1분 아래로 남았을 때다(설계 DECISION13). 한도는 실행 줄이
     * 저장하지 않으므로 기동 정리와 같은 규칙으로 고른다. 맡긴 실행과 사람이 없는 루트는 {@code hermes.background-run-timeout}, 나머지는
     * {@code hermes.run-timeout} 이다.
     */
    private boolean expired(AgentExecution caller, String key) {
        Instant now = clock.instant();
        Instant limit = seats.waitingSince(caller.userId(), key).orElse(now).plus(properties.current().giveUpAfter());
        if (caller.startedAt() != null) {
            boolean background = caller.parentExecutionId() != null || caller.delegationKey() != null || caller.unattended();
            HermesProperties limits = hermes.current();
            Instant runEnd = caller.startedAt().plus(background ? limits.backgroundRunTimeout() : limits.runTimeout()).minus(RUN_MARGIN);
            limit = runEnd.isBefore(limit) ? runEnd : limit;
        }
        return !now.isBefore(limit);
    }


    private BrowserTurnAnswer giveUp(AgentExecution caller, String key) {
        seats.giveUp(caller.userId(), key);
        return BrowserTurnAnswer.refused(BrowserTurnReason.GAVE_UP, 0);
    }


    /**
     * 기다리는 줄과 작업 과정에 보일 글이다(browser-lock 스펙 REQ8, REQ9, DECISION12). 사람이 다른 카드로 쓰는 중이면 그 카드를 마쳐 달라는 글이고, 다른 일이 쓰면 앞에 선 수를
     * 붙인다. 앞에 선 일이 없으면 건수를 붙이지 않는다.
     */
    public static String waitingText(int ahead, boolean human) {
        if (human) {
            return "먼저 뜬 카드를 마치시면 이어 할게요";
        }
        return ahead > 0 ? "다른 작업이 브라우저를 쓰는 중이에요 · 앞에 " + ahead + "건" : "다른 작업이 브라우저를 쓰는 중이에요";
    }
}

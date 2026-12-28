package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 실행이 브라우저를 쓰기 직전에 차례를 청하고, 차례가 아니면 모델에게 줄 글을 정한다(docs/features/agent/multi-task-card/design.md 의 「브라우저
 * 차례(PR3)」). 브라우저를 쓰는 플러그인 도구의 판정과 Control Plane 브라우저 도구가 함께 쓴다.
 *
 * <p>하위 작업은 막는 글을 받고 짧게 끝난 뒤 브라우저 대기로 멈췄다가 차례가 오면 같은 session 으로 이어 간다. 그 밖의 실행(사람의 turn, 예약 작업, 먼저
 * 살펴보기)은 {@code browser_turn_wait} 를 되풀이해 그 답 안에서 기다린다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserTurnRequests {

    /** 하위 작업이 차례가 아닐 때 받는 글이다. */
    public static final String SUBTASK_BLOCKED = "브라우저 차례가 아니다. 다른 일이 사용자의 브라우저를 쓰고 있다. 지금 단계에서 멈추고 짧게 끝낸다. "
        + "차례가 오면 이어 간다.";
    /** 하위 작업이 아닌 실행이 차례가 아닐 때 받는 글이다. */
    public static final String TURN_BLOCKED = "브라우저 차례가 아니다. 다른 일이 사용자의 브라우저를 쓰고 있다. browser_turn_wait 도구를 불러 차례를 "
        + "기다린 뒤 같은 호출을 다시 한다.";
    /** 확인을 기다리는 다른 일을 사용자에게 말하기 전에 할 일이다. 앞서 읽은 상태로 이미 끝난 카드를 기다린다고 말하지 않게 한다. */
    private static final String HELD_STATE = " 그 작업이 맡긴 일이면 앞서 본 상태는 바뀌었을 수 있다. 무엇을 기다리는지 사용자에게 말하기 전에 agent_status 로 "
        + "다시 읽고, 읽지 못했으면 무엇을 기다리는지 단정하지 않는다.";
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

    /** 기다릴 수 있는 까닭으로 막혔을 때 고르는 일이다. 고르는 것은 모델이다. */
    private static final String CHOOSE = " 더 기다릴지, 브라우저 없이 할 수 있는 일을 먼저 할지, 알리고 끝낼지는 네가 정한다.";

    private final BrowserTurns turns;
    private final LiveProperties<BrowserTurnProperties> properties;
    private final BrowserTurnSeats seats;
    private final BrowserOwnership ownership;
    private final LiveProperties<HermesProperties> hermes;
    private final Clock clock;


    /**
     * 차례를 청한다. 차례이면 비어 있고, 아니면 모델에게 줄 글이다. 플러그인 도구의 판정은 3초 안에 답해야 해 쥔 일을 읽지 않는다. 이 글이 부르게 하는 {@code browser_turn_wait} 의
     * 답이 쥔 일을 싣는다.
     */
    public Optional<String> refusal(AgentExecution caller) {
        BrowserTurnAnswer answer = request(caller);
        return answer.granted() ? Optional.empty() : Optional.of(text(answer.reason(), caller.subtaskId() != null));
    }


    /** 다른 일이 브라우저 차례를 쥐었는가. 차례를 청하거나 적지 않는다. 아무도 쥐지 않았으면 거짓이다. */
    public boolean otherHolds(AgentExecution caller) {
        String key = BrowserTurnKeys.of(caller);
        return turns.holder(caller.userId()).filter(held -> !held.equals(key)).isPresent();
    }


    /**
     * 그 실행을 막은, 지금 브라우저를 쓰는 일이다. 하위 작업은 다른 일의 상태를 말하지 않고 짧게 끝내므로 비운다. 맡긴 비서가 {@code agent_status} 로 읽는다. 읽다가 실패해도 거절은
     * 그대로 나가게 비운다.
     */
    public Optional<BrowserHolder> holder(AgentExecution caller) {
        return caller.subtaskId() != null ? Optional.empty() : holder(caller.userId(), BrowserTurnKeys.of(caller));
    }


    /** 그 열쇠의 일을 막은, 지금 브라우저를 쓰는 일이다. */
    public Optional<BrowserHolder> holder(Long userId, String key) {
        try {
            return ownership.busy(userId, key).map(BrowserHolder::of);
        } catch (RuntimeException ex) {
            log.warn("browser holder read failed userId={} kind={}", userId, ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** 쥔 일로 사용자에게 할 수 있는 말이다. 기다려도 되는 까닭이면 무엇을 할지 모델이 고르게 한다. */
    public static String guide(BrowserHolder holder, BrowserTurnReason reason) {
        String how = switch (holder.state()) {
            case AWAITING_USER -> "사용자를 기다리는 중이라, 사용자가 " + (holder.link() == null ? "그 카드를" : "link 의 대화에 있는 카드를") + " 끝내거나 그만두면 풀린다.";
            case WORKING -> "하는 중이라 끝나면 풀리고 사용자가 할 일은 없다.";
        };
        String said = " holder 가 지금 브라우저를 쓰는 일이다. " + how + " 사용자에게 알릴 때는 이 값에 있는 이름과 링크로 말하고, 없는 이름을 지어내지 않는다.";
        return switch (reason) {
            case HUMAN, OTHER, HELD -> said + CHOOSE;
            case GRANTED, HANDED, EARLIER_CARD, GAVE_UP -> said;
        };
    }


    /** 차례를 청한 답이다. */
    public BrowserTurnAnswer request(AgentExecution caller) {
        return turns.request(caller.userId(), BrowserTurnKeys.of(caller), caller.conversationId(), caller.subtaskId() != null);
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
            case HELD -> "다른 작업이 확인을 기다리며 브라우저 화면을 쓰고 있다. " + (subtask ? SUBTASK_BLOCKED : TURN_BLOCKED + HELD_STATE);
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

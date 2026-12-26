package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.mcp.application.port.BrowserTakenNotices;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 실행이 브라우저를 쓰기 직전에 차례를 청하고, 차례가 아니면 모델에게 줄 글을 정한다(docs/features/agent/multi-task-card/design.md 의 「브라우저
 * 차례(PR3)」). 브라우저를 쓰는 플러그인 도구의 판정과 Control Plane 브라우저 도구가 함께 쓴다.
 *
 * <p>하위 작업은 막는 글을 받고 짧게 끝난 뒤 브라우저 대기로 멈췄다가 차례가 오면 같은 session 으로 이어 간다. 그 밖의 실행(사람의 turn, 예약 작업, 먼저
 * 살펴보기)은 {@code browser_turn_wait} 를 되풀이해 그 답 안에서 기다린다.
 *
 * <p>사람이 이 일에게서 브라우저를 가져갔으면({@code TAKEN}) 사용자 잠금 안에서 가져오기가 아직 있는지 다시 보고 「사람이 브라우저를 쓰는 중」 넘기기를
 * 적는다. 그사이 돌려줬으면 넘기기를 적지 않고 차례를 다시 청한다(docs/features/browser/browser-lock/design.md 의 「멈춤과 돌려주기의 경합」). 차례를 받은 도구가
 * 도는 도중에 가져간 때({@link #interrupted})도 같은 판정을 지난다.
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
    public static final String SUBTASK_HUMAN = "사용자가 브라우저를 쓰는 중이다. 지금 단계에서 멈추고 짧게 끝낸다. 사용자가 브라우저를 돌려주면 이어 간다.";
    /** 사람이 브라우저를 쥔 동안 하위 작업이 아닌 실행이 받는 글이다. */
    public static final String TURN_HUMAN = "사용자가 브라우저를 쓰는 중이다. browser_turn_wait 도구로 기다린 뒤 같은 호출을 다시 한다. 사용자가 그만 기다리라고 하면 "
        + "멈춘다.";
    /** 사람이 이 일에게서 브라우저를 가져갔을 때의 글이다. */
    public static final String TAKEN = "사용자가 브라우저를 가져갔다. 돌려줄 때까지 브라우저 도구를 다시 부르지 않고 지금 단계에서 짧게 끝낸다. 사용자가 브라우저를 "
        + "직접 쓰는 중이라 멈췄고, 「돌려주기」 를 누르면 멈춘 단계부터 이어 한다고 알린다.";
    /** 너무 오래 기다려 포기했을 때의 글이다(browser-lock 스펙 REQ10). */
    public static final String GAVE_UP = "브라우저를 오래 쓸 수 없어 포기했다. 브라우저 도구를 다시 부르지 않는다. 사용자에게 「브라우저를 오래 쓸 수 없어 멈췄어요. "
        + "다시 말씀해 주시면 이어 할게요」 처럼 까닭을 알리고 끝낸다.";
    /** 답 안에서 기다리는 실행은 실행 한도가 이만큼 남으면 먼저 포기한다. 까닭을 알리고 끝낼 시간이다. */
    static final Duration RUN_MARGIN = Duration.ofMinutes(1);
    /** 이 일이 사람에게 넘긴 카드가 열려 있을 때의 글이다. */
    public static final String HANDED = "사용자에게 넘긴 카드가 열려 있다. 브라우저 도구를 다시 부르지 않고 지금 단계에서 짧게 끝낸다. 사용자가 카드를 마치면 이어 간다.";

    private final BrowserTurns turns;
    private final LiveProperties<BrowserTurnProperties> properties;
    private final BrowserTakenNotices takenNotices;
    private final BrowserLoginHold userLocks;
    private final BrowserHumanCharge charge;
    private final BrowserTurnSeats seats;
    private final LiveProperties<HermesProperties> hermes;
    private final Clock clock;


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


    /** 차례를 청한 답이다. 가져가서 멈춘 일이면 사용자 잠금 안에서 다시 보고 넘기기를 적는다. */
    public BrowserTurnAnswer request(AgentExecution caller) {
        String key = BrowserTurnKeys.of(caller);
        boolean subtask = caller.subtaskId() != null;
        BrowserTurnAnswer answer = turns.request(caller.userId(), key, caller.conversationId(), subtask);
        if (answer.reason() != BrowserTurnReason.TAKEN) {
            return answer;
        }
        return stopOrRequest(caller);
    }


    /**
     * 차례를 받은 도구가 도는 도중에 사람이 브라우저를 쥐어 끝났다. 가져가서 멈췄으면 넘기기를 적고 {@code TAKEN} 을, 그사이 돌려줬으면 차례를 다시 청한 답을 준다.
     */
    public BrowserTurnAnswer interrupted(AgentExecution caller) {
        return stopOrRequest(caller);
    }


    /** 사용자 잠금 안에서 가져오기가 아직 있는지 다시 보고, 있으면 멈춘 일을 적고 없으면 차례를 다시 청한다. */
    private BrowserTurnAnswer stopOrRequest(AgentExecution caller) {
        // 잠금 순서: 사용자 잠금을 먼저 잡고 차례 줄의 잠금은 그 안에서만 잡는다
        return userLocks.exclusive(caller.userId(), () -> {
            if (charge.read(caller.userId()).taken()) {
                takenNotices.record(caller);
                return BrowserTurnAnswer.refused(BrowserTurnReason.TAKEN, 0);
            }
            // 그사이 돌려줬다. 멈추지 않고 차례를 다시 청한다
            return turns.request(caller.userId(), BrowserTurnKeys.of(caller), caller.conversationId(), caller.subtaskId() != null);
        });
    }


    /** 사유마다 모델에게 줄 글이다. */
    public static String text(BrowserTurnReason reason, boolean subtask) {
        return switch (reason) {
            case HELD -> "다른 작업이 확인을 기다리며 브라우저 화면을 쓰고 있다. " + (subtask ? SUBTASK_BLOCKED : TURN_BLOCKED);
            case HUMAN -> subtask ? SUBTASK_HUMAN : TURN_HUMAN;
            case TAKEN -> TAKEN;
            case HANDED -> HANDED;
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
        if (answer.reason() == BrowserTurnReason.TAKEN) {
            // 기다리는 사이 받은 차례를 사람이 가져갔다. 청하기와 같은 길로 넘기기를 적는다
            return request(caller);
        }
        return !answer.granted() && answer.reason() != BrowserTurnReason.HANDED && expired(caller, key) ? giveUp(caller, key) : answer;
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
     * 기다리는 줄과 작업 과정에 보일 글이다(browser-lock 스펙 REQ8, REQ9, DECISION12). 사람이 쥐었으면 돌려달라는 글이고, 다른 일이 쓰면 앞에 선 수를
     * 붙인다. 앞에 선 일이 없으면 건수를 붙이지 않는다.
     */
    public static String waitingText(int ahead, boolean human) {
        if (human) {
            return "브라우저를 돌려주시면 이어 할게요";
        }
        return ahead > 0 ? "다른 작업이 브라우저를 쓰는 중이에요 · 앞에 " + ahead + "건" : "다른 작업이 브라우저를 쓰는 중이에요";
    }
}

package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.application.dto.BrowserTurnReason;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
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
 * <p>일마다 자기 브라우저를 쓰므로 다른 일의 카드는 이 일을 막지 않는다. 막히는 때는 자리가 모자라거나, 이 일이 띄운 카드가 열려 있거나, 이 일의 승인한 실행이 조작하는
 * 동안이다(docs/features/browser/browser-per-subtask/design.md 의 「배정과 대기」).
 */
@Component
@RequiredArgsConstructor
public class BrowserTurnRequests {

    /** 하위 작업이 차례가 아닐 때 받는 글이다. */
    public static final String SUBTASK_BLOCKED = "브라우저 차례가 아니다. 다른 일들이 브라우저를 모두 쓰고 있다. 지금 단계에서 멈추고 짧게 끝낸다. "
        + "차례가 오면 이어 간다.";
    /** 하위 작업이 아닌 실행이 차례가 아닐 때 받는 글이다. */
    public static final String TURN_BLOCKED = "브라우저 차례가 아니다. 다른 일들이 브라우저를 모두 쓰고 있다. browser_turn_wait 도구를 불러 "
        + "기다린 뒤 같은 호출을 다시 한다.";
    /** 너무 오래 기다려 포기했을 때의 글이다(browser-lock 스펙 REQ10). */
    public static final String GAVE_UP = "브라우저를 오래 쓸 수 없어 포기했다. 브라우저 도구를 다시 부르지 않는다. 사용자에게 「브라우저를 오래 쓸 수 없어 멈췄어요. "
        + "다시 말씀해 주시면 이어 할게요」 처럼 까닭을 알리고 끝낸다.";
    /** 답 안에서 기다리는 실행은 실행 한도가 이만큼 남으면 먼저 포기한다. 까닭을 알리고 끝낼 시간이다. */
    static final Duration RUN_MARGIN = Duration.ofMinutes(1);
    /** 이 일이 사람에게 넘긴 카드가 열려 있을 때의 글이다. */
    public static final String HANDED = "사용자에게 넘긴 카드가 열려 있다. 브라우저 도구를 다시 부르지 않고 지금 단계에서 짧게 끝낸다. 사용자가 카드를 마치면 이어 간다.";

    private final BrowserTurns turns;
    private final LiveProperties<BrowserTurnProperties> properties;
    private final EarlierLoginCards earlierLogins;
    private final LiveProperties<HermesProperties> hermes;
    private final Clock clock;


    /** 차례를 청한다. 차례이면 비어 있고, 아니면 모델에게 줄 글이다. */
    public Optional<String> refusal(AgentExecution caller) {
        BrowserTurnAnswer answer = request(caller);
        return answer.granted() ? Optional.empty() : Optional.of(text(answer.reason(), caller.subtaskId() != null));
    }


    /** 차례를 청한 답이다. */
    public BrowserTurnAnswer request(AgentExecution caller) {
        return turns.request(BrowserTurnKeys.browser(caller), caller.subtaskId() != null);
    }


    /** 사유마다 모델에게 줄 글이다. */
    public static String text(BrowserTurnReason reason, boolean subtask) {
        return switch (reason) {
            case HANDED -> HANDED;
            case GAVE_UP -> GAVE_UP;
            case GRANTED, OTHER -> subtask ? SUBTASK_BLOCKED : TURN_BLOCKED;
        };
    }


    /**
     * 그 주소의 사이트를 쓰기 시작하며 차례를 청한다. 같은 대화의 앞 turn 이 남긴 같은 사이트의 로그인 카드가 차례를 쥐고 있으면 먼저 닫아 놓게 한다
     * (docs/features/agent/multi-task-card/design.md 의 「대화가 넘어간 로그인 카드」). 사용자 브라우저를 쓰는 플러그인의 판정이 그 플러그인이 선언한 로그인
     * 주소로 부른다.
     */
    public Optional<String> refusal(AgentExecution caller, String address) {
        earlierLogins.siteUsed(caller, address);
        return refusal(caller);
    }


    /** 하위 작업이 아닌 실행이 차례를 기다린다. 상한까지 기다리고 그때의 답을 준다. 받은 차례는 다음 브라우저 호출이 쓴다. */
    public BrowserTurnAnswer await(AgentExecution caller) {
        BrowserKey browserKey = BrowserTurnKeys.browser(caller);
        if (expired(caller, browserKey)) {
            return giveUp(browserKey);
        }
        BrowserTurnAnswer answer = turns.await(browserKey, properties.current().waitMax());
        return !answer.granted() && answer.reason() != BrowserTurnReason.HANDED && expired(caller, browserKey) ? giveUp(browserKey) : answer;
    }


    /**
     * 기다림 상한이 지났는가. 처음 막힌 때부터 {@code give-up-after} 이거나, 그 실행의 한도가 1분 아래로 남았을 때다(설계 DECISION13). 한도는 실행 줄이
     * 저장하지 않으므로 기동 정리와 같은 규칙으로 고른다. 맡긴 실행과 사람이 없는 루트는 {@code hermes.background-run-timeout}, 나머지는
     * {@code hermes.run-timeout} 이다.
     */
    private boolean expired(AgentExecution caller, BrowserKey browserKey) {
        Instant now = clock.instant();
        Instant limit = turns.waitingSince(browserKey).orElse(now).plus(properties.current().giveUpAfter());
        if (caller.startedAt() != null) {
            boolean background = caller.parentExecutionId() != null || caller.delegationKey() != null || caller.unattended();
            HermesProperties limits = hermes.current();
            Instant runEnd = caller.startedAt().plus(background ? limits.backgroundRunTimeout() : limits.runTimeout()).minus(RUN_MARGIN);
            limit = runEnd.isBefore(limit) ? runEnd : limit;
        }
        return !now.isBefore(limit);
    }


    private BrowserTurnAnswer giveUp(BrowserKey browserKey) {
        turns.giveUp(browserKey);
        return BrowserTurnAnswer.refused(BrowserTurnReason.GAVE_UP, 0);
    }


    /** 기다리는 줄과 작업 과정에 보일 글이다. 앞에 선 일이 없으면 건수를 붙이지 않는다. */
    public static String waitingText(int ahead) {
        return ahead > 0 ? "브라우저가 비기를 기다리고 있어요 · 앞에 " + ahead + "건" : "브라우저가 비기를 기다리고 있어요";
    }
}

package com.bifos.assistant.mcp.browser.application;

import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.browser.application.dto.BrowserTurnAnswer;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.mcp.application.port.EarlierLoginCards;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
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

    private final BrowserTurns turns;
    private final LiveProperties<BrowserTurnProperties> properties;
    private final EarlierLoginCards earlierLogins;


    /** 차례를 청한다. 차례이면 비어 있고, 아니면 모델에게 줄 글이다. */
    public Optional<String> refusal(AgentExecution caller) {
        boolean subtask = caller.subtaskId() != null;
        BrowserTurnAnswer answer = turns.request(caller.userId(), BrowserTurnKeys.of(caller), subtask);
        if (answer.granted()) {
            return Optional.empty();
        }
        return Optional.of(subtask ? SUBTASK_BLOCKED : TURN_BLOCKED);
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
        return turns.await(caller.userId(), BrowserTurnKeys.of(caller), properties.current().waitMax());
    }


    /** 기다리는 줄과 작업 과정에 보일 글이다. 앞에 선 일이 없으면(로그인 탭이 브라우저를 잠갔다) 건수를 붙이지 않는다(스펙 REQ8). */
    public static String waitingText(int ahead) {
        return ahead > 0 ? "브라우저 차례를 기다려요 · 앞에 " + ahead + "건" : "브라우저 차례를 기다려요";
    }
}

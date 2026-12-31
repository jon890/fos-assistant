package com.bifos.assistant.browser.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 자리마다 하나씩 둔 차례 줄의 시간이다. 자리가 하나면 그 사용자의 실행이 같은 줄의 시간을 쓴다
 * (docs/features/browser/browser-per-subtask/design.md 의 DECISION7).
 *
 * @param waitMax {@code browser_turn_wait} 한 번이 기다리는 시간의 상한. 그동안 같은 profile 의 다른 Control Plane MCP 호출이 뒤에 서므로 짧게 둔다
 * @param subtaskStartHold 차례를 받은 하위 작업이 자리가 없어 이 안에 브라우저를 쓰지 못하면 놓고 다음 일에 넘긴다
 * @param grantHold 차례를 넘겨받은 대화 쪽 실행이 이 안에 브라우저를 쓰지 않으면 놓는다
 * @param resumeHold 사람이 돌려줬거나 카드를 마쳐 이어 갈 일의 맡아 둔 자리를, 이어 가는 turn 이 받기를 기다리는 시간
 * (docs/features/browser/browser-lock/design.md 의 「차례 줄의 바뀜」)
 * @param giveUpAfter 차례를 기다리는 일이 처음 막힌 때부터 이만큼 지나면 포기한다. 사람 차지 동안에도 센다(browser-lock 스펙 REQ10, 설계 DECISION13)
 * @param sweepDelay 차례를 쥔 쪽과 기다리는 쪽이 아직 살아 있는지 다시 보는 간격
 */
@Validated
@ConfigurationProperties(prefix = "assistant.browser-turn")
public record BrowserTurnProperties(
    Duration waitMax,
    Duration subtaskStartHold,
    Duration grantHold,
    Duration resumeHold,
    Duration giveUpAfter,
    Duration sweepDelay,
    Duration cardHold,
    Duration heldGiveUpAfter) {

    /** 0 이하이면 기동을 멈춘다. 0 이면 차례를 받자마자 놓아 아무도 브라우저를 쓰지 못한다. */
    public BrowserTurnProperties {
        requirePositive("wait-max", waitMax);
        requirePositive("subtask-start-hold", subtaskStartHold);
        requirePositive("grant-hold", grantHold);
        requirePositive("resume-hold", resumeHold);
        requirePositive("give-up-after", giveUpAfter);
        requirePositive("sweep-delay", sweepDelay);
        requirePositive("card-hold", cardHold);
        requirePositive("held-give-up-after", heldGiveUpAfter);
    }


    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("assistant.browser-turn." + name + " must be positive");
        }
    }
}

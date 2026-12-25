package com.bifos.assistant.browser.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 일마다 브라우저 자리를 나눠 주는 줄의 시간이다(docs/features/browser/browser-per-subtask/design.md 의 「배정과 대기」).
 *
 * @param waitMax {@code browser_turn_wait} 한 번이 기다리는 시간의 상한. 그동안 같은 profile 의 다른 Control Plane MCP 호출이 뒤에 서므로 짧게 둔다
 * @param subtaskStartHold 자리를 받은 하위 작업이 실행을 시작하지 못해 이 안에 브라우저를 쓰지 못하면 놓고 다음 일에 넘긴다
 * @param grantHold 자리를 받은 대화 쪽 실행이 이 안에 브라우저를 쓰지 않으면 놓는다
 * @param resumeHold 카드를 마쳐 이어 갈 일의 자리를, 이어 가는 실행이 시작할 때까지 지키는 시간
 * @param giveUpAfter 자리를 기다리는 일이 처음 청한 때부터 이만큼 지나면 포기한다(browser-per-subtask 스펙 REQ4)
 * @param sweepDelay 자리를 받은 일과 기다리는 일이 아직 살아 있는지 다시 보는 간격
 */
@Validated
@ConfigurationProperties(prefix = "assistant.browser-turn")
public record BrowserTurnProperties(
    @DefaultValue("20s") Duration waitMax,
    @DefaultValue("5m") Duration subtaskStartHold,
    @DefaultValue("1m") Duration grantHold,
    @DefaultValue("3m") Duration resumeHold,
    @DefaultValue("5m") Duration giveUpAfter,
    @DefaultValue("15s") Duration sweepDelay) {

    /** 0 이하이면 기동을 멈춘다. 0 이면 차례를 받자마자 놓아 아무도 브라우저를 쓰지 못한다. */
    public BrowserTurnProperties {
        requirePositive("wait-max", waitMax);
        requirePositive("subtask-start-hold", subtaskStartHold);
        requirePositive("grant-hold", grantHold);
        requirePositive("resume-hold", resumeHold);
        requirePositive("give-up-after", giveUpAfter);
        requirePositive("sweep-delay", sweepDelay);
    }


    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("assistant.browser-turn." + name + " must be positive");
        }
    }
}

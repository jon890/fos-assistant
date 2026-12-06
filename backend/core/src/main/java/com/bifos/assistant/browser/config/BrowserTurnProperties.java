package com.bifos.assistant.browser.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.ConstructorBinding;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 사용자마다 브라우저를 한 건씩 쓰게 하는 차례 줄의 시간이다(docs/features/agent/multi-task-card/design.md 의 「브라우저 차례(PR3)」).
 *
 * @param waitMax {@code browser_turn_wait} 한 번이 기다리는 시간의 상한. 그동안 같은 profile 의 다른 Control Plane MCP 호출이 뒤에 서므로 짧게 둔다
 * @param loginHold 로그인을 기다리며 차례를 쥐는 시간. 넘기기를 만든 때나 사람이 카드에서 마지막으로 보낸 요청부터 센다. 차례를 받은 하위 작업이 이 안에
 * 브라우저를 쓰지 못해도 놓는다(스펙 DECISION22)
 * @param grantHold 차례를 넘겨받은 대화 쪽 실행이 이 안에 브라우저를 쓰지 않으면 놓는다
 * @param sweepDelay 차례를 쥔 쪽과 기다리는 쪽이 아직 살아 있는지 다시 보는 간격
 */
@Validated
@ConfigurationProperties(prefix = "assistant.browser-turn")
public record BrowserTurnProperties(
    @DefaultValue("20s") Duration waitMax,
    @DefaultValue("5m") Duration loginHold,
    @DefaultValue("1m") Duration grantHold,
    @DefaultValue("15s") Duration sweepDelay) {

    /** 0 이하이면 기동을 멈춘다. 0 이면 차례를 받자마자 놓아 아무도 브라우저를 쓰지 못한다. */
    @ConstructorBinding
    public BrowserTurnProperties {
        requirePositive("wait-max", waitMax);
        requirePositive("login-hold", loginHold);
        requirePositive("grant-hold", grantHold);
        requirePositive("sweep-delay", sweepDelay);
    }


    private static void requirePositive(String name, Duration value) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException("assistant.browser-turn." + name + " must be positive");
        }
    }
}

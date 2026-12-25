package com.bifos.assistant.agent.config;

import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 사용자가 에이전트를 만들 때와 지운 에이전트를 정리할 때 지키는 값이다.
 *
 * @param maxPerUser 사용자 한 사람이 가질 수 있는 지우지 않은 에이전트 수. 첫 로그인에 생긴 에이전트도
 * 센다. {@code ADMIN} 은 세지 않는다
 * @param purgeAfter 지운 뒤 행을 실제로 지우기까지 기다리는 기간. 0 보다 커야 한다. 지운 직후에도 늦게 끝난 실행과 지운
 * 대화의 정리가 그 에이전트의 행을 읽기 때문이다
 * @param sandboxSweepOnStart 기동할 때 실행 공간 도구가 켜진 에이전트를 다시 저장하는가. 검사는 끄고 그 메서드를 직접
 * 부른다(ADR-20261120 / no-local-shell)
 */
@Validated
@ConfigurationProperties(prefix = "assistant.agents")
public record AgentProperties(@NotNull Integer maxPerUser, @NotNull Duration purgeAfter, @NotNull Boolean sandboxSweepOnStart) {

    public AgentProperties {
        if (purgeAfter != null && (purgeAfter.isZero() || purgeAfter.isNegative())) {
            throw new IllegalArgumentException("assistant.agents.purge-after must be positive");
        }
    }
}

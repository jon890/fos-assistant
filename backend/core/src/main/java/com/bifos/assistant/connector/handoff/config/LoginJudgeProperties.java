package com.bifos.assistant.connector.handoff.config;

import com.bifos.assistant.model.domain.type.ModelTier;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 로그인 화면 판단 실행의 설정이다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」, 설계 DECISION33). 판단 실행은
 * {@code connector.handoff} 가 돌리므로 값도 여기서 받는다.
 *
 * @param judgeTier 원래 실행의 범주에서 쓸 판단 칸. 비거나 범주를 쓸 수 없으면 공용 범주로 간다. 기본 {@code INSTANT}
 */
@Validated
@ConfigurationProperties(prefix = "assistant.browser.login")
public record LoginJudgeProperties(@DefaultValue("INSTANT") ModelTier judgeTier) {
}

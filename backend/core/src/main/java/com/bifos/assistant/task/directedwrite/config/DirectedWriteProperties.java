package com.bifos.assistant.task.directedwrite.config;

import com.bifos.assistant.model.domain.type.ModelTier;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 예약 작업의 지시가 시킨 쓰기를 읽는 판단의 설정이다(docs/features/proactive/scheduled-write-permission/design.md 의 「시킨 쓰기 읽기」).
 *
 * @param judgeTimeout 판단 한 번의 상한. 넘으면 그 발화는 읽기만 한다
 * @param judgeTier 판단에 쓸 모델 칸
 */
@Validated
@ConfigurationProperties(prefix = "assistant.task.directed-write")
public record DirectedWriteProperties(@NotNull Duration judgeTimeout, @NotNull ModelTier judgeTier) {
}

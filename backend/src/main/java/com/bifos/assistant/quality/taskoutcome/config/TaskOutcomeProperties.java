package com.bifos.assistant.quality.taskoutcome.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * 구매 일 판정 작업의 설정이다(docs/features/memory/task-knowledge/design.md 의 「구매 일 판정(PR1)」).
 *
 * <p>30분, 24시간은 스펙 DECISION28 이 정한 값이다. 근거 없이 정한 값이라 첫 2주 값을 보고 다시 본다.
 *
 * @param cron 판정 작업이 도는 시각. Control Plane 의 시간대를 따르고, 검사에서는 {@code -} 로 끈다
 * @param lookback 이만큼 앞에 시작한 일까지 찾는다
 * @param settle 일의 끝에서 이만큼 지난 일만 판정한다. 끝 사건이 없는 일은 마지막 turn 뒤 이만큼을 끝으로 본다
 * @param retryWindow 끝 뒤 이 안에 같은 대화에서 같은 플러그인 도구를 다시 부르게 하면 다시 맡김이다
 * @param reorderWindow 끝 뒤 이 안에 다른 대화에서 같은 상품의 주문서 준비를 다시 부르면 다시 맡김이다
 */
@Validated
@ConfigurationProperties(prefix = "assistant.quality.task-outcome")
public record TaskOutcomeProperties(
    @DefaultValue("0 23 * * * *") String cron,
    @DefaultValue("14d") Duration lookback,
    @DefaultValue("24h") Duration settle,
    @DefaultValue("30m") Duration retryWindow,
    @DefaultValue("24h") Duration reorderWindow) {

    /** 기간이 0 이하면 기동을 멈춘다. 판정이 바로 끝나거나 아무 일도 찾지 못하는데 기동은 성공해 알아채지 못한다. */
    public TaskOutcomeProperties {
        requirePositive("lookback", lookback);
        requirePositive("settle", settle);
        requirePositive("retry-window", retryWindow);
        requirePositive("reorder-window", reorderWindow);
        if (settle.compareTo(reorderWindow) < 0) {
            throw new IllegalStateException("assistant.quality.task-outcome.settle must not be shorter than reorder-window");
        }
    }


    private static void requirePositive(String name, Duration value) {
        if (value.isZero() || value.isNegative()) {
            throw new IllegalStateException("assistant.quality.task-outcome." + name + " must be positive: " + value);
        }
    }
}

package com.bifos.assistant.usage.responsetime.domain;

import com.bifos.assistant.shared.domain.JsonColumnConverter;
import jakarta.persistence.Converter;
import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;

/**
 * 묶음의 20번째 실행에 적은 왕복 집계를 {@link RoundTripSummary} 로 읽는다. 쓰는 모양은 {@link RoundTripSummary#json} 이 갖는다. 읽지 못하면 경고를
 * 남기고 null 이다.
 */
@Slf4j
@Converter
public class RoundTripSummaryConverter extends JsonColumnConverter<RoundTripSummary> {

    @Override
    protected String write(RoundTripSummary value) {
        return value.json();
    }


    @Override
    protected RoundTripSummary read(String column) {
        try {
            JsonNode node = JSON.readTree(column);
            return new RoundTripSummary(
                nullableLong(node.get("perRunMedian")),
                nullableLong(node.get("durationMedianMs")),
                node.path("cacheReadTokens").asLong(),
                node.path("cacheInputTokens").asLong(),
                node.path("missingRuns").asInt(),
                node.path("cacheUnknownCalls").asInt(),
                nullableLong(node.get("toolTimeMedianMs")),
                nullableInt(node.get("toolTimeUnknownCalls")),
                nullableInt(node.get("describeRoundTrips")));
        } catch (RuntimeException ex) {
            log.warn("왕복 집계를 읽지 못했다 kind={}", ex.getClass().getSimpleName());
            return null;
        }
    }


    private static Integer nullableInt(JsonNode node) {
        return node == null || node.isNull() ? null : node.asInt();
    }


    private static Long nullableLong(JsonNode node) {
        return node == null || node.isNull() ? null : node.asLong();
    }
}

package com.bifos.assistant.usage.responsetime.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.EnumMap;
import java.util.Map;

/**
 * 준비 시간 칸들과 전체(질문을 보낸 때부터 제출까지)다. 칸을 모두 더하면 전체와 같다(응답 시간 추이 스펙 REQ8).
 *
 * <p>칸은 밀리초다. 앞 칸들의 합이 전체를 넘으면 뒤 칸부터 깎아 전체 안에 맞추고, 남는 시간은 그 밖({@code other})이다. 전체는 바꾸지 않는다.
 *
 * <p>{@code response_prep_json} 의 모양 그대로다. 앞 여섯 칸의 뜻은 {@link PrepPart} 가 갖는다. 새로 잰 값은 모든 칸을 갖고, 저장된 글에 없던 칸은 null 이라
 * 0 과 구별된다.
 *
 * @param waited {@code wait} 칸. {@code wait} 는 record 의 칸 이름으로 쓸 수 없다
 * @param other 전체에서 칸들을 뺀 나머지
 * @param total 질문을 보낸 때부터 제출까지
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PrepBreakdown(@JsonProperty("wait") Long waited, Long summary, Long save, Long context, Long memory, Long tier, long other, long total) {

    /** 잰 칸들을 전체 안에 맞춘다. 음수 칸은 0 으로, 전체가 음수면 0 으로 둔다. */
    public static PrepBreakdown of(Map<PrepPart, Long> measured, long total) {
        long budget = Math.max(0, total);
        Map<PrepPart, Long> fitted = new EnumMap<>(PrepPart.class);
        long used = 0;
        for (PrepPart part : PrepPart.values()) {
            long value = Math.max(0, measured.getOrDefault(part, 0L));
            long fit = Math.min(value, budget - used);
            fitted.put(part, fit);
            used += fit;
        }
        return new PrepBreakdown(fitted.get(PrepPart.WAIT), fitted.get(PrepPart.SUMMARY), fitted.get(PrepPart.SAVE),
            fitted.get(PrepPart.CONTEXT), fitted.get(PrepPart.MEMORY), fitted.get(PrepPart.TIER), budget - used, budget);
    }


    /** 그 칸의 밀리초다. 저장된 글에 없던 칸은 0 이다. */
    public long part(PrepPart part) {
        Long value = switch (part) {
            case WAIT -> waited;
            case SUMMARY -> summary;
            case SAVE -> save;
            case CONTEXT -> context;
            case MEMORY -> memory;
            case TIER -> tier;
        };
        return value == null ? 0 : value;
    }
}

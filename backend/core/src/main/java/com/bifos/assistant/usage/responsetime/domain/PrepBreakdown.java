package com.bifos.assistant.usage.responsetime.domain;

import java.util.EnumMap;
import java.util.Map;

/**
 * 준비 시간 칸들과 전체(질문을 보낸 때부터 제출까지)다. 칸을 모두 더하면 전체와 같다(응답 시간 추이 스펙 REQ8).
 *
 * <p>칸은 밀리초다. 앞 칸들의 합이 전체를 넘으면 뒤 칸부터 깎아 전체 안에 맞추고, 남는 시간은 그 밖({@code other})이다. 전체는 바꾸지 않는다.
 *
 * @param parts 칸마다의 밀리초. 새로 잰 값은 모든 칸을 갖고, 저장된 글에 없던 칸은 여기에도 없다
 * @param other 전체에서 칸들을 뺀 나머지
 * @param total 질문을 보낸 때부터 제출까지
 */
public record PrepBreakdown(Map<PrepPart, Long> parts, long other, long total) {

    public PrepBreakdown {
        parts = Map.copyOf(parts);
    }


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
        return new PrepBreakdown(fitted, budget - used, budget);
    }


    public long part(PrepPart part) {
        return parts.getOrDefault(part, 0L);
    }


    /** {@code response_prep_json} 에 적는 글이다. 칸 순서는 {@link PrepPart} 순서이고 끝에 그 밖과 전체가 온다. 없는 칸은 적지 않는다. */
    public String json() {
        StringBuilder out = new StringBuilder("{");
        for (PrepPart part : PrepPart.values()) {
            if (parts.containsKey(part)) {
                out.append('"').append(part.key()).append("\":").append(part(part)).append(',');
            }
        }
        return out.append("\"other\":").append(other).append(",\"total\":").append(total).append('}').toString();
    }
}

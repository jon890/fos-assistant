package com.bifos.assistant.proactive.check.briefing.application;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.BRIEFING;

import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.domain.CheckSafetyRule;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 아침 브리핑의 Control Plane 지시를 조립한다. 글은 {@code briefing} 지시문이 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BriefingInstructions {

    /** 고른 한 벌에서 재료가 있는 구역의 문장만 이어 붙인다. */
    static String briefing(InstructionSet set, BriefingContext context) {
        StringBuilder rules = new StringBuilder(set.part(BRIEFING, "rules")).append("\n").append(CheckSafetyRule.of(set, true));
        if (!context.lines().isEmpty()) {
            String guided = guidedLines(context) ? set.part(BRIEFING, "lines.guided") : "";
            rules.append('\n').append(set.part(BRIEFING, "lines", Map.of("guided", guided)));
        }
        if (!context.guides().isEmpty()) {
            rules.append('\n').append(set.part(BRIEFING, "guides"));
        }
        if (!context.stops().isEmpty()) {
            rules.append('\n').append(set.part(BRIEFING, "stops"));
        }
        if (!context.web().isEmpty()) {
            rules.append('\n').append(set.part(BRIEFING, "web", Map.of("press", set.part(BRIEFING, "web.press"))));
        }
        if (!context.excluded().isEmpty()) {
            rules.append('\n').append(set.part(BRIEFING, "excluded"));
        }
        if (!context.lost().isEmpty()) {
            rules.append('\n').append(set.part(BRIEFING, "lost"));
        }
        if (context.userGuide() != null || !context.userGuides().isEmpty()) {
            // 지침 글은 입력 끝에 있다(BriefingInput). 지침이 바꾸지 못하는 것만 지시 맨 끝에 붙인다.
            rules.append("\n\n").append(set.part(BRIEFING, "user-guides"));
        }
        return rules.toString();
    }


    /**
     * 줄을 뺄 수 있는 사용자 지침이 있는가. 전체 지침이 있거나 줄 구역에 서비스 지침이 있는 서비스의 줄이 있으면 그 지침이 뺀 줄은 빠뜨려도 된다(스펙 REQ3,
     * DECISION27). 전체 지침도 무엇을 넣고 뺄지 바꾸기 때문이다.
     */
    private static boolean guidedLines(BriefingContext context) {
        return context.userGuide() != null || context.lines().stream()
            .anyMatch(plugin -> context.userGuides().stream().anyMatch(guide -> guide.title().equals(plugin.title())));
    }
}

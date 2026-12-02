package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.LocalDate;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 플러그인이 보낸 줄과 안내를 브리핑 입력의 구역으로 만든다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BriefingInput {

    static String sections(BriefingContext context, LocalDate yesterday, String zoneName) {
        StringBuilder input = new StringBuilder();
        if (!context.lines().isEmpty()) {
            StringBuilder lines = new StringBuilder("플러그인 브리핑 줄");
            for (var plugin : context.lines()) {
                lines.append(heading(plugin.title(), plugin.agents()));
                for (var line : plugin.lines()) {
                    lines.append("\n- ").append(line.reference() ? "[참고] " : "").append(line.text());
                }
            }
            input.append("\n\n어제: ").append(yesterday).append(" (").append(zoneName).append(')')
                .append("\n\n").append(ExternalData.wrap(lines.toString()));
        }
        if (!context.guides().isEmpty()) {
            input.append("\n\n플러그인 브리핑 안내");
            for (var guide : context.guides()) {
                input.append(heading(guide.title(), guide.agents())).append('\n').append(guide.instruction());
            }
        }
        if (!context.excluded().isEmpty()) {
            input.append("\n\n브리핑에서 보지 않는 서비스: ").append(String.join(", ", context.excluded()));
        }
        return input.toString();
    }


    private static String heading(String title, List<String> agents) {
        return "\n\n" + title + " (" + (agents.isEmpty() ? "기본 비서가 직접 읽는다" : String.join(", ", agents)) + ")";
    }
}

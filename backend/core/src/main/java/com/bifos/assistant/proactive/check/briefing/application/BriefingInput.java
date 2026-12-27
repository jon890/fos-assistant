package com.bifos.assistant.proactive.check.briefing.application;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.port.BriefingDelegateGuides;
import com.bifos.assistant.shared.util.ExternalData;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 플러그인이 보낸 줄과 안내, 멈춘 일, 미뤄 둔 살펴보기, 웹 서비스, 사용자 지침을 브리핑 입력의 구역으로 만든다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BriefingInput {

    /** 웹 서비스 구역의 머리다. 이름, 주소, 읽을 것은 사용자가 더한 값이라 외부 자료로 감싸지 않는다. */
    static final String WEB_HEADING = "웹 서비스(기본 비서가 내 브라우저로 직접 읽는다)";
    /** 미뤄 둔 살펴보기 구역의 머리다. */
    static final String HELD_HEADING = "미뤄 둔 살펴보기(조용한 시간 등으로 사용자에게 아직 알리지 않은 결과)";
    private static final DateTimeFormatter STOPPED_AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");


    static String sections(BriefingContext context, LocalDate yesterday, ZoneId zone, String zoneName) {
        StringBuilder input = new StringBuilder();
        if (!context.stops().isEmpty()) {
            input.append("\n\n").append(ExternalData.wrap(stops(context.stops(), zone, zoneName)));
        }
        if (!context.held().isEmpty()) {
            input.append("\n\n").append(ExternalData.wrap(held(context.held(), zone, zoneName)));
        }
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
        if (!context.web().isEmpty()) {
            input.append("\n\n").append(WEB_HEADING);
            for (var web : context.web()) {
                input.append("\n- ").append(web.id())
                    .append(" | 이름: ").append(oneLine(web.name()))
                    .append(" | 주소: ").append(oneLine(web.url()))
                    .append(" | 읽을 것: ").append(oneLine(web.read()));
            }
        }
        if (!context.excluded().isEmpty()) {
            input.append("\n\n브리핑에서 보지 않는 서비스: ").append(String.join(", ", context.excluded()));
        }
        if (!context.lost().isEmpty()) {
            input.append("\n\n다시 연결해야 하는 서비스: ").append(String.join(", ", context.lost()));
        }
        return input.append(userGuides(context)).toString();
    }


    /**
     * 사용자가 쓴 지침 구역이다. 없으면 빈 글이다. 지시에만 두면 지침을 바꿔도 입력이 같아 모델이 같은 대화에 남은 지난 브리핑의 순서를 되풀이해서 입력의 맨 끝에
     * 둔다(docs/features/proactive/briefing-personalization/design.md 의 「브리핑 입력과 지시」). 사용자가 시킨 글이라 바깥 글로 감싸지 않는다.
     */
    private static String userGuides(BriefingContext context) {
        if (context.userGuide() == null && context.userGuides().isEmpty()) {
            return "";
        }
        StringBuilder section = new StringBuilder("\n\n").append(BriefingDelegateGuides.HEADING);
        if (context.userGuide() != null) {
            section.append("\n\n[브리핑 전체]\n").append(context.userGuide());
        }
        for (var guide : context.userGuides()) {
            section.append("\n\n[").append(guide.title()).append("]\n").append(guide.instruction());
        }
        return section.toString();
    }


    /**
     * 멈춘 일 구역이다. 이름 후보와 멈춘 자리는 사용자 글과 사이트 이름이라 외부 자료로 감싼다(rule-55). 멈춘 자리는 이름표와 주소를 함께 적어 모델이
     * 사용자에게 보이는 줄에 주소를 옮기게 한다. 줄바꿈은 한 줄로 편다.
     */
    private static String stops(List<BriefingContext.Stop> stops, ZoneId zone, String zoneName) {
        StringBuilder section = new StringBuilder("멈춘 일");
        for (var stop : stops) {
            section.append("\n- ").append(stop.id())
                .append(" | 이름 후보: ").append(oneLine(stop.name()))
                .append(" | 멈춘 자리: ").append(oneLine(stop.place()))
                .append(" | 멈춘 때: ").append(STOPPED_AT.format(stop.stoppedAt().atZone(zone))).append(" (").append(zoneName)
                .append(") | ").append(stop.defaultChat() ? "기본 대화" : "다른 대화");
        }
        return section.toString();
    }


    /** 미뤄 둔 살펴보기 구역이다. 제목과 질문은 모델이 바깥 글을 읽고 쓴 것이라 외부 자료로 감싼다. */
    private static String held(List<BriefingContext.Held> held, ZoneId zone, String zoneName) {
        StringBuilder section = new StringBuilder(HELD_HEADING);
        for (var check : held) {
            section.append("\n\n").append(check.agent() == null ? "에이전트" : oneLine(check.agent()))
                .append(" | 살펴본 때: ").append(STOPPED_AT.format(check.finishedAt().atZone(zone))).append(" (").append(zoneName).append(')');
            check.news().findings().forEach(title -> section.append("\n- 새로 알릴 것: ").append(oneLine(title)));
            check.news().questions().forEach(question -> section.append("\n- 물을 것: ").append(oneLine(question)));
            check.news().sourceFailures().forEach(source -> section.append("\n- 확인하지 못한 출처: ").append(oneLine(source)));
        }
        return section.toString();
    }


    private static String oneLine(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").strip();
    }


    private static String heading(String title, List<String> agents) {
        return "\n\n" + title + " (" + (agents.isEmpty() ? "기본 비서가 직접 읽는다" : String.join(", ", agents)) + ")";
    }
}

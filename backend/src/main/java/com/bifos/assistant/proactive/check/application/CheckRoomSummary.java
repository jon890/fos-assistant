package com.bifos.assistant.proactive.check.application;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 살펴보기 결과를 기본 대화에 남길 요약 알림 줄이다(docs/features/chat/history-removal/design.md 의 「기본 대화의 요약 알림 줄(PR1)」).
 *
 * <p>검사를 마친 결과 블록의 칸으로만 만든다. 모델의 답 글은 넣지 않는다. 첫 줄은 한 줄 요약이고 화면이 접힌 줄의 제목으로 그린다. 본문은 칸마다
 * 몇 개까지만 적은 짧은 Markdown 이다. 모델이 쓴 글은 한 줄로 합치고 {@link CheckAnswerRenderer#escape} 로 이스케이프한다.
 *
 * <p>칸은 {@link #sections()} 의 차례로 더한다. 새 칸(예: 근거가 된 needs)은 칸 하나를 이 목록에 더해 넣는다.
 *
 * @param findings 새로 알릴 발견의 제목
 * @param questions 사용자에게 묻는 질문
 * @param sourceFailures 확인하지 못한 출처
 */
final class CheckRoomSummary {

    /** 칸마다 본문에 적는 항목 수의 상한이다. */
    static final int MAX_ITEMS = 3;

    /** 첫 줄에 적는 첫 발견 제목의 글자 수 상한이다. */
    static final int TITLE_MAX = 40;

    /** 본문 전체의 글자 수 상한이다. 넘으면 자르고 말줄임표를 붙인다. */
    static final int BODY_MAX = 1000;

    private static final String NO_TITLE = "(제목 없음)";

    private static final String NOTHING_NEW = "새로 알릴 것은 없어요";

    private final List<String> findings;

    private final List<String> questions;

    private final List<String> sourceFailures;


    CheckRoomSummary(List<String> findings, List<String> questions, List<String> sourceFailures) {
        this.findings = List.copyOf(findings);
        this.questions = List.copyOf(questions);
        this.sourceFailures = List.copyOf(sourceFailures);
    }


    /** 칸 하나다. 첫 줄에 붙일 한 마디와 본문 제목, 항목이다. */
    private record Section(String headline, String heading, List<String> items) {
    }


    /** 첫 줄이다. 예: "쇼핑 담당" 이 살펴봤어요 · 확인해 보시는 게 좋겠어요: 배송 지연 외 1건 */
    String firstLine(String agentName) {
        StringBuilder line = new StringBuilder("\"" + (agentName == null ? "비서" : agentName) + "\" 이 살펴봤어요");
        sections().forEach(section -> line.append(" · ").append(section.headline()));
        return line.toString();
    }


    /** 본문이다. 칸마다 제목과 항목 몇 개를 적는다. 칸이 없으면(이미 알린 것만 다시 본 단추 살펴보기) 새로 알릴 것이 없다고 적는다. */
    String body() {
        if (sections().isEmpty()) {
            return NOTHING_NEW;
        }
        String body = sections().stream()
            .map(section -> "**" + section.heading() + "**\n" + section.items().stream()
                .limit(MAX_ITEMS)
                .map(item -> "- " + CheckAnswerRenderer.escape(item))
                .collect(Collectors.joining("\n")) + more(section.items().size()))
            .collect(Collectors.joining("\n\n"));
        return body.length() <= BODY_MAX ? body : body.substring(0, BODY_MAX - 1) + "…";
    }


    private List<Section> sections() {
        List<Section> sections = new ArrayList<>();
        if (!findings.isEmpty()) {
            String first = oneLine(findings.getFirst());
            String rest = findings.size() > 1 ? " 외 " + (findings.size() - 1) + "건" : "";
            sections.add(new Section("확인해 보시는 게 좋겠어요: " + first + rest, "확인해 보시면 좋을 것", findings));
        }
        if (!questions.isEmpty()) {
            sections.add(new Section("물어볼 것 " + questions.size() + "개", "물어보고 싶은 것", questions));
        }
        if (!sourceFailures.isEmpty()) {
            sections.add(new Section("확인하지 못한 출처 " + sourceFailures.size() + "곳", "확인하지 못한 출처", sourceFailures));
        }
        return sections;
    }


    private static String more(int size) {
        return size > MAX_ITEMS ? "\n- 외 " + (size - MAX_ITEMS) + "개" : "";
    }


    /** 첫 줄에 넣을 제목이다. 공백을 한 칸으로 합치고 상한에서 자른다. 첫 줄은 화면이 글자 그대로 그려 이스케이프하지 않는다. */
    private static String oneLine(String title) {
        String text = title == null ? "" : title.replaceAll("\\s+", " ").strip();
        if (text.isEmpty()) {
            return NO_TITLE;
        }
        if (text.codePointCount(0, text.length()) <= TITLE_MAX) {
            return text;
        }
        return text.substring(0, text.offsetByCodePoints(0, TITLE_MAX - 1)) + "…";
    }
}

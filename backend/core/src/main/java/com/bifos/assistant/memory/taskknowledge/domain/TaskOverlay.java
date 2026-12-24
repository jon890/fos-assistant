package com.bifos.assistant.memory.taskknowledge.domain;

import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayKind;
import com.bifos.assistant.memory.taskknowledge.domain.type.OverlayMode;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** 공용 절에 덧대는 그 사람의 선택이다. 저장 본문은 서버가 정한 모양의 Markdown 이다({@code docs/features/memory/task-knowledge/design.md} 의 「overlay 의 꼴」). */
public record TaskOverlay(List<Line> lines) {
    private static final Pattern LINE = Pattern.compile("- \\[(%s) · (%s)] ([^:]+): (.+)".formatted(
        Arrays.stream(OverlayKind.values()).map(OverlayKind::label).collect(Collectors.joining("|")),
        Arrays.stream(OverlayMode.values()).map(OverlayMode::label).collect(Collectors.joining("|"))));
    /** {@code -choice} 로 끝나는 절은 접수 방식만 다른 같은 절이라 overlay 하나를 함께 쓴다. */
    private static final String CHOICE = "-choice";


    public TaskOverlay {
        lines = List.copyOf(lines);
    }


    /** overlay 를 저장하고 찾는 절 key 다. */
    public static String sectionKey(String section) {
        return section.endsWith(CHOICE) && section.length() > CHOICE.length()
            ? section.substring(0, section.length() - CHOICE.length()) : section;
    }


    /** 저장한 본문을 줄로 푼다. 정한 모양이 아닌 줄은 버린다. */
    public static TaskOverlay parse(String markdown) {
        return new TaskOverlay(markdown.lines().map(LINE::matcher).filter(Matcher::matches)
            .map(found -> new Line(kind(found.group(1)), mode(found.group(2)), found.group(3), found.group(4))).toList());
    }


    public String markdown() {
        return lines.stream().map(line -> "- [%s · %s] %s: %s".formatted(line.kind().label(), line.mode().label(), line.about(), line.text()))
            .collect(Collectors.joining("\n"));
    }


    private static OverlayKind kind(String label) {
        return Arrays.stream(OverlayKind.values()).filter(value -> value.label().equals(label)).findFirst().orElseThrow();
    }


    private static OverlayMode mode(String label) {
        return Arrays.stream(OverlayMode.values()).filter(value -> value.label().equals(label)).findFirst().orElseThrow();
    }


    /**
     * overlay 한 줄이다.
     *
     * @param about 공용 절의 어느 선택에 관한 것인지
     * @param text 그 사람이 고른 것
     */
    public record Line(OverlayKind kind, OverlayMode mode, String about, String text) {
    }
}

package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.chat.conversation.application.SourceReadSummaries;
import com.bifos.assistant.chat.conversation.domain.RoomResult.Line;
import com.bifos.assistant.chat.conversation.domain.RoomResult.Link;
import com.bifos.assistant.chat.conversation.domain.RoomResult.Source;
import com.bifos.assistant.proactive.check.application.dto.CheckResultFacts;
import com.bifos.assistant.proactive.check.application.dto.CheckResultFacts.Plugin;
import com.bifos.assistant.proactive.check.application.dto.CheckResultMaterial;
import com.bifos.assistant.proactive.check.application.dto.EventBatch;
import com.bifos.assistant.proactive.check.application.dto.JudgedFinding;
import com.bifos.assistant.shared.util.KoreanParticles;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 결과 메시지의 바로 보이는 줄을 만든다. 규칙은 check-result-message 설계의 「줄을 만드는 규칙」 이 갖는다. 저장소를 모르는 순수 함수다.
 *
 * <p>차례는 확인, 발견, 질문, 확인하지 못한 출처, 승인, 제안이다. 줄 글은 화면이 평문으로 그린다. 모델이 쓴 글은 공백을 한 칸으로 합치고
 * 상한에서 자른다. 새 발견, 질문, 확인하지 못한 출처, 제안, 승인 다섯 칸이 모두 비면 남기지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class CheckResultLines {

    /** 칸마다 바로 보이는 줄 수의 상한이다. */
    static final int MAX_ITEMS = 3;

    /** 확인 줄 수의 상한이다. 넘으면 앞의 두 줄과 「그 밖에」 줄이다. */
    static final int MAX_CHECKED = 3;

    /** 줄 글의 길이 상한(공백을 합친 뒤 코드 포인트 수)이다. */
    static final int TITLE_MAX = 80;
    static final int QUESTION_MAX = 120;
    static final int FAILURE_MAX = 80;

    private static final String NO_TITLE = "(제목 없음)";
    private static final String NO_NAME = "연결된 서비스";
    private static final String NO_NOUN = "항목";
    private static final String ALL_FAILURES = "확인하지 못한 출처 전체";

    static final String PLUGIN = "PLUGIN";
    static final String WEB = "WEB";
    static final String UNKNOWN = "UNKNOWN";
    static final String WARNING = "WARNING";


    /** 만든 줄과 자세히 보기다. */
    record Built(List<Line> lines, String detail) {
    }


    /** 줄을 만든다. 다섯 칸이 모두 비면 비어 있다. */
    static Optional<Built> build(CheckResultMaterial material, CheckResultFacts facts) {
        List<Failure> failures = failures(material.sourceFailures(), facts);
        if (material.newFindings().isEmpty()
            && material.questions().isEmpty()
            && failures.isEmpty()
            && facts.suggestions() <= 0
            && facts.approvals() <= 0) {
            return Optional.empty();
        }
        List<Line> lines = new ArrayList<>(checked(facts, failures));
        lines.addAll(findings(material.newFindings(), facts));
        lines.addAll(limited(
            material.questions().stream().map(text -> new Line("QUESTION", oneLine(text, QUESTION_MAX, ""), null, null)).toList(),
            more -> new Line("QUESTION_MORE", "외 " + more + "개", null, null)));
        lines.addAll(limited(
            failures.stream().map(Failure::line).toList(),
            more -> new Line("SOURCE_FAILURE", "외 " + more + "곳", new Source(WARNING, null, null), null)));
        if (facts.approvals() > 0) {
            Link link = facts.spotPublicId() == null ? null : new Link("APPROVAL", null, facts.spotPublicId());
            lines.add(new Line("APPROVALS", "승인을 기다리는 일 " + facts.approvals() + "건", null, link));
        }
        if (facts.suggestions() > 0) {
            lines.add(new Line("SUGGESTIONS", "할 일 " + facts.suggestions() + "건을 제안했어요", null, null));
        }
        if (facts.shellCalls() > 0) {
            lines.add(shellLine(facts.shellCalls()));
        }
        String detail = material.detail();
        if (failures.size() > MAX_ITEMS) {
            // 렌더러의 같은 절은 블록 글만 읽어, 도구 사건으로 찾은 실패가 빠진다
            String all = "**" + ALL_FAILURES + "**\n" + failures.stream()
                .map(failure -> "- " + CheckAnswerRenderer.escape(failure.line().text()))
                .collect(Collectors.joining("\n"));
            detail = detail == null || detail.isBlank() ? all : detail + "\n\n" + all;
        }
        return Optional.of(new Built(lines, detail));
    }


    /** 사람이 없는 실행이 셸 계열을 쓴 줄이다. 링크는 이 결과 메시지의 루트 실행 기록으로 간다(스펙 open-agent-tools REQ7). */
    static Line shellLine(long calls) {
        return new Line("SHELL", "셸 명령 " + calls + "개를 실행했어요", null, new Link("EXECUTION", null, null));
    }


    /** 확인 줄이다. 사건의 플러그인 줄을 맨 앞에 두고, 실패 줄에 든 플러그인은 뺀다. */
    private static List<Line> checked(CheckResultFacts facts, List<Failure> failures) {
        EventBatch event = facts.event();
        List<Line> lines = new ArrayList<>();
        if (event != null) {
            lines.add(new Line(
                "CHECKED",
                nameOf(event.sourceTitle()) + " 새 " + (blank(event.noun()) ? NO_NOUN : event.noun()) + " " + event.newCount() + "건을 확인했어요",
                plugin(event.connectorId(), event.sourceTitle()),
                null));
        }
        for (Plugin plugin : facts.plugins()) {
            boolean eventPlugin = event != null && Objects.equals(event.connectorId(), plugin.connectorId());
            boolean failed = failures.stream().anyMatch(failure -> Objects.equals(failure.connectorId(), plugin.connectorId()));
            if (plugin.succeeded() && !eventPlugin && !failed) {
                lines.add(new Line(
                    "CHECKED",
                    KoreanParticles.attach(nameOf(plugin.title()), "을", "를") + " 확인했어요",
                    plugin(plugin.connectorId(), plugin.title()),
                    null));
            }
        }
        if (facts.webRead()) {
            lines.add(new Line("CHECKED", "웹을 확인했어요", new Source(WEB, null, null), null));
        }
        if (lines.size() <= MAX_CHECKED) {
            return lines;
        }
        List<Line> shown = new ArrayList<>(lines.subList(0, MAX_CHECKED - 1));
        shown.add(new Line("CHECKED_MORE", "그 밖에 " + (lines.size() - shown.size()) + "곳을 확인했어요", null, null));
        return shown;
    }


    /** 발견 줄이다. 원문 링크는 판정을 통과한 주소만 붙인다. */
    private static List<Line> findings(List<JudgedFinding> fresh, CheckResultFacts facts) {
        return limited(
            fresh.stream().map(each -> new Line(
                "FINDING",
                oneLine(each.finding().title(), TITLE_MAX, NO_TITLE),
                findingSource(each, facts),
                each.sourceUrl() == null ? null : new Link("ORIGINAL", each.sourceUrl(), null))).toList(),
            more -> new Line("FINDING_MORE", "외 " + more + "건", null, null));
    }


    /**
     * 발견의 출처 아이콘이다. 사건의 입력 식별자면 사건의 플러그인, 그 트리가 읽은 웹 주소면 웹, 나머지는 일반이다. 플러그인을 하나만 불렀어도 발견이
     * 거기서 왔다고 보지 않는다(설계 DECISION6).
     */
    private static Source findingSource(JudgedFinding judged, CheckResultFacts facts) {
        EventBatch event = facts.event();
        if (event != null && judged.finding().topicKey() != null && event.ids().contains(judged.finding().topicKey())) {
            return plugin(event.connectorId(), event.sourceTitle());
        }
        String key = judged.sourceUrl() == null ? null : SourceReadSummaries.readKey(judged.sourceUrl());
        if (key != null && facts.readUrls().contains(key)) {
            return new Source(WEB, null, null);
        }
        return new Source(UNKNOWN, null, null);
    }


    /**
     * 확인하지 못한 출처다(설계 「확인하지 못한 출처」). 실패만 한 플러그인, 블록 글에 후보 플러그인 이름이 꼭 하나 든 글, 나머지 글 차례다. 같은
     * 플러그인은 한 줄이다.
     */
    private static List<Failure> failures(List<String> texts, CheckResultFacts facts) {
        Map<String, Plugin> candidates = new LinkedHashMap<>();
        facts.plugins().forEach(plugin -> candidates.putIfAbsent(plugin.connectorId(), plugin));
        EventBatch event = facts.event();
        if (event != null && event.connectorId() != null) {
            candidates.putIfAbsent(event.connectorId(), new Plugin(event.connectorId(), event.sourceTitle(), true, false));
        }
        Map<String, Failure> byPlugin = new LinkedHashMap<>();
        facts.plugins().stream()
            .filter(Plugin::onlyFailed)
            .forEach(plugin -> byPlugin.putIfAbsent(plugin.connectorId(), pluginFailure(plugin, event)));
        List<Failure> warnings = new ArrayList<>();
        for (String text : texts) {
            List<Plugin> named = candidates.values().stream()
                .filter(plugin -> mentions(text, plugin.title()))
                .toList();
            if (named.size() == 1) {
                byPlugin.putIfAbsent(named.getFirst().connectorId(), pluginFailure(named.getFirst(), event));
            } else {
                warnings.add(new Failure(null,
                    new Line("SOURCE_FAILURE", oneLine(text, FAILURE_MAX, ""), new Source(WARNING, null, null), null)));
            }
        }
        List<Failure> all = new ArrayList<>(byPlugin.values());
        all.addAll(warnings.stream().filter(failure -> !failure.line().text().isEmpty()).toList());
        return all;
    }


    private static Failure pluginFailure(Plugin plugin, EventBatch event) {
        boolean eventPlugin = event != null && Objects.equals(event.connectorId(), plugin.connectorId());
        String name = nameOf(plugin.title());
        String text = eventPlugin
            ? name + (KoreanParticles.endsWithHangul(name) ? "" : " ") + "의 일부를 확인하지 못했어요"
            : KoreanParticles.attach(name, "을", "를") + " 확인하지 못했어요";
        return new Failure(plugin.connectorId(),
            new Line("SOURCE_FAILURE", text, plugin(plugin.connectorId(), plugin.title()), new Link("CONNECTIONS", null, null)));
    }


    /** 플러그인 이름이다. 카탈로그에 이름이 없으면 작업 과정과 같은 일반 이름을 쓴다. */
    private static String nameOf(String title) {
        return blank(title) ? NO_NAME : title.strip();
    }


    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }


    private static boolean mentions(String text, String title) {
        return text != null && title != null && !title.isBlank()
            && text.toLowerCase(Locale.ROOT).contains(title.strip().toLowerCase(Locale.ROOT));
    }


    private static Source plugin(String connectorId, String title) {
        return new Source(PLUGIN, connectorId, title);
    }


    /** 상한까지의 줄과, 넘으면 남은 수의 줄이다. */
    private static List<Line> limited(List<Line> lines, IntFunction<Line> more) {
        if (lines.size() <= MAX_ITEMS) {
            return lines;
        }
        List<Line> shown = new ArrayList<>(lines.subList(0, MAX_ITEMS));
        shown.add(more.apply(lines.size() - MAX_ITEMS));
        return shown;
    }


    /** 모델이 쓴 글을 한 줄로 합치고 상한에서 자른다. 비면 {@code empty} 다. */
    static String oneLine(String text, int max, String empty) {
        String line = text == null ? "" : text.replaceAll("\\s+", " ").strip();
        if (line.isEmpty()) {
            return empty;
        }
        if (line.codePointCount(0, line.length()) <= max) {
            return line;
        }
        return line.substring(0, line.offsetByCodePoints(0, max - 1)) + "…";
    }


    /** 확인하지 못한 출처 줄 하나와 그 플러그인이다. 플러그인을 모르면 {@code connectorId} 가 null 이다. */
    private record Failure(String connectorId, Line line) {
    }
}

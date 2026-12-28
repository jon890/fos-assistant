package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock;
import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock.Finding;
import com.bifos.assistant.proactive.check.application.dto.JudgedFinding;
import com.bifos.assistant.proactive.check.domain.CheckReport;
import com.bifos.assistant.proactive.check.domain.type.FindingKind;
import com.bifos.assistant.proactive.check.domain.type.FindingReason;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 검사를 마친 살펴보기 결과를 대화에 남길 Markdown 글 하나로 그린다. 틀과 이스케이프할 글자는 이 클래스가 갖고, 「새로 알릴
 * 것」 이 없을 때 그리지 않는 절은 ADR-081 이 정한다.
 *
 * <p>모델이 쓴 글은 신뢰하지 않는다. 글은 모두 한 줄로 합치고 Markdown 문법 글자를 이스케이프해 링크나 이미지, 제목,
 * 목록이 되지 못하게 한다. 링크는 검사를 통과한 원문 주소 하나로만 만들고, 「참고」 로 내린 발견의 주소는 그리지 않는다.
 * 블록 밖의 모델 글은 이 클래스에 들어오지 않는다.
 */
@Component
@RequiredArgsConstructor
public class CheckAnswerRenderer {

    /**
     * 이스케이프할 글자다. 백슬래시, 백틱, 별표, 밑줄, 대괄호와 괄호 두 쌍, {@code #}, {@code !}, {@code <}, {@code >},
     * {@code |} 에 더해 {@code :} 와 {@code .} 를 둔다. 뒤의 둘은 화면의 GFM 이 평문 {@code https://...} 와
     * {@code www.} 를 링크로 바꾸지 못하게 한다. 줄 머리 문법 글자 {@code -}, {@code +}, {@code =}, {@code ~} 도 둔다. 글이
     * 그려지는 자리의 줄 머리에 와도 목록, 제목 밑줄, 취소선이 되지 못하게 한다. CommonMark 는 ASCII 문장부호의 백슬래시
     * 이스케이프를 받고 화면에는 원래 글자가 보인다.
     */
    static final String MARKDOWN_SPECIALS = "\\`*_[]()#!<>|:.-+=~";

    private static final DateTimeFormatter CHECKED_AT_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm XXX");
    private static final String ITEM_JOINER = "; ";
    private static final String NO_TITLE = "(제목 없음)";
    private static final String NO_NEW_LINE = "새로 알릴 것은 없어요";

    private static final Map<FindingReason, String> REASON_TEXT = Map.of(
        FindingReason.NO_SOURCE, "원문을 확인하지 못했어요",
        FindingReason.NOT_IN_EVENT, "이번에 새로 온 항목이 아니에요");

    private final ServiceTimeProperties serviceTime;


    /**
     * 결과를 그린다. 빈 절은 그리지 않는다.
     *
     * <p>「새로 알릴 것」 이 없으면 요약과 할 일 후보를 그리지 않는다. 원문 검사를 거친 발견 없이 모델이 쓴 글이 추천처럼 보이지 않게
     * 하기 위해서다. 질문과 참고와 확인하지 못한 출처는 그대로 그린다.
     */
    public String render(CheckResultBlock block, List<JudgedFinding> judged) {
        return render(block, judged, null);
    }


    /** v2 보고가 있으면 다섯 칸으로 먼저 그린다. URL과 승인 번호는 Control Plane 이 채운 값만 쓴다. */
    public String render(CheckResultBlock block, List<JudgedFinding> judged, CheckReport report) {
        if (report != null) {
            return report(report) + "\n\n" + render(block, judged);
        }
        List<JudgedFinding> fresh = judged.stream().filter(each -> each.kind() == FindingKind.NEW).toList();
        List<JudgedFinding> references = judged.stream()
            .filter(each -> each.kind() == FindingKind.REFERENCE)
            .toList();

        List<String> parts = new ArrayList<>();
        if (!fresh.isEmpty()) {
            addIfPresent(parts, block.summary() == null ? null : escape(block.summary()));
            parts.add("**새로 알릴 것**\n\n" + newFindings(fresh));
        } else if (block.questions().isEmpty()) {
            parts.add(NO_NEW_LINE);
        }
        if (!references.isEmpty()) {
            parts.add("**참고 (새 추천이 아니에요)**\n" + referenceLines(references));
        }
        addSection(parts, "물어보고 싶은 것", block.questions());
        if (!fresh.isEmpty()) {
            addSection(parts, "할 일 후보", block.followUpCandidates());
        }
        addSection(parts, "확인하지 못한 출처", block.sourceFailures().stream().map(CheckResultBlock.SourceFailure::text).toList());
        return String.join("\n\n", parts);
    }


    private static String report(CheckReport report) {
        List<String> parts = new ArrayList<>();
        addSection(parts, "바뀐 점", report.changed());
        addSection(parts, "한 일", report.done());
        if (!report.evidence().isEmpty()) {
            parts.add("**근거**\n"
                + report.evidence().stream().map(url -> "- " + link(url)).collect(Collectors.joining("\n")));
        }
        addSection(parts, "남은 승인", report.needsApproval());
        addSection(parts, "다음에 볼 것", report.next());
        return String.join("\n\n", parts);
    }


    private static String link(String url) {
        return "[" + escape(hostOf(url)) + "](" + linkDestination(url) + ")";
    }


    private String newFindings(List<JudgedFinding> fresh) {
        List<String> blocks = new ArrayList<>();
        for (int i = 0; i < fresh.size(); i++) {
            blocks.add(newFinding(i + 1, fresh.get(i)));
        }
        return String.join("\n", blocks);
    }


    private String newFinding(int number, JudgedFinding judged) {
        Finding finding = judged.finding();
        List<String> lines = new ArrayList<>();
        String heading = titleOf(finding);
        if (finding.area() != null) {
            heading += " · " + escape(finding.area());
        }
        lines.add(number + ". " + heading);
        addIfPresent(lines, sourceLine(finding, judged));
        addIfPresent(lines, line("중요한 이유", finding.whyItMatters() == null ? null : escape(finding.whyItMatters())));
        addIfPresent(lines, line("사실", joinEscaped(finding.facts())));
        addIfPresent(lines, line("추정", joinEscaped(finding.inferences())));
        addIfPresent(lines, line("아직 모르는 것", joinEscaped(finding.unknowns())));
        addIfPresent(
            lines,
            line("지난번과 달라진 점", finding.changeSinceLast() == null ? null : escape(finding.changeSinceLast())));
        String next = finding.next() == null ? null : finding.next().text();
        addIfPresent(lines, line("할 일 후보 또는 논의할 질문", next == null ? null : escape(next)));
        return String.join("\n", lines);
    }


    /** 원문 링크와 확인 시각 줄이다. 시각은 서비스 시간대로 적는다. */
    private String sourceLine(Finding finding, JudgedFinding judged) {
        String url = judged.sourceUrl();
        if (url == null) {
            return null;
        }
        String line = "   - 원문: [" + escape(hostOf(url)) + "](" + linkDestination(url) + ")";
        String checkedAt = formatCheckedAt(finding.checkedAt());
        return checkedAt == null ? line : line + " · 확인 " + checkedAt;
    }


    /** 입력의 시각 줄에는 오프셋이 없어 모델이 그 꼴로 옮겨 적을 수 있다. 시간대가 없는 시각은 서비스 시간대로 읽는다. */
    private String formatCheckedAt(String value) {
        if (value == null) {
            return null;
        }
        try {
            TemporalAccessor parsed = DateTimeFormatter.ISO_DATE_TIME.parseBest(value, OffsetDateTime::from, LocalDateTime::from);
            ZonedDateTime local = parsed instanceof OffsetDateTime at
                ? at.atZoneSameInstant(serviceTime.zone())
                : LocalDateTime.from(parsed).atZone(serviceTime.zone());
            return CHECKED_AT_FORMAT.format(local);
        } catch (DateTimeException ex) {
            return null;
        }
    }


    private static String hostOf(String url) {
        try {
            return new URI(url).getHost();
        } catch (URISyntaxException ex) {
            return url;
        }
    }


    /** 주소 안의 괄호는 링크를 일찍 닫을 수 있어 퍼센트 인코딩한다. 주소가 가리키는 곳은 같다. */
    private static String linkDestination(String url) {
        return url.replace("(", "%28").replace(")", "%29");
    }


    private static String referenceLines(List<JudgedFinding> references) {
        return references.stream()
            .map(each -> "- " + titleOf(each.finding()) + ": " + REASON_TEXT.get(each.reason()))
            .collect(Collectors.joining("\n"));
    }


    /** 모델이 제목을 비울 수 있다. */
    private static String titleOf(Finding finding) {
        return finding.title() == null ? NO_TITLE : escape(finding.title());
    }


    private static void addSection(List<String> parts, String heading, List<String> items) {
        if (items.isEmpty()) {
            return;
        }
        parts.add("**" + heading + "**\n"
            + items.stream().map(item -> "- " + escape(item)).collect(Collectors.joining("\n")));
    }


    private static String line(String label, String value) {
        return value == null ? null : "   - " + label + ": " + value;
    }


    private static String joinEscaped(List<String> items) {
        if (items.isEmpty()) {
            return null;
        }
        return items.stream().map(CheckAnswerRenderer::escape).collect(Collectors.joining(ITEM_JOINER));
    }


    private static void addIfPresent(List<String> target, String value) {
        if (value != null) {
            target.add(value);
        }
    }


    /**
     * 모델이 쓴 글을 평문으로 만든다. 줄바꿈과 연속 공백을 한 칸으로 합쳐 줄 머리의 문법을 막고, 문법 글자 앞에 백슬래시를
     * 둔다.
     */
    static String escape(String text) {
        StringBuilder escaped = new StringBuilder(text.length());
        for (char c : text.replaceAll("\\s+", " ").strip().toCharArray()) {
            if (MARKDOWN_SPECIALS.indexOf(c) >= 0) {
                escaped.append('\\');
            }
            escaped.append(c);
        }
        return escaped.toString();
    }
}

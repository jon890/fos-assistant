package com.bifos.assistant.worktree.application;

import com.bifos.assistant.chat.artifact.application.MessageFileTexts;
import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.finishedwork.application.FinishedWorkService;
import com.bifos.assistant.finishedwork.application.dto.FinishedRange;
import com.bifos.assistant.finishedwork.application.dto.ResultAnswer;
import com.bifos.assistant.shared.contract.chat.FinishedDetail;
import com.bifos.assistant.shared.contract.chat.FinishedItem;
import com.bifos.assistant.shared.contract.chat.FinishedKindView;
import com.bifos.assistant.shared.contract.common.AgentLabelView;
import com.bifos.assistant.shared.contract.common.MessageFile;
import com.bifos.assistant.shared.contract.common.MessageFileType;
import com.bifos.assistant.mcp.application.dto.WorkTreeListQuery;
import com.bifos.assistant.mcp.application.dto.WorkTreeToolResult;
import com.bifos.assistant.mcp.application.port.WorkTreeReads;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.contract.agent.WorkTreeColumnView;
import com.bifos.assistant.shared.contract.agent.WorkTreeItem;
import com.bifos.assistant.shared.contract.agent.WorkTreeStep;
import com.bifos.assistant.shared.contract.agent.WorkTreeView;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 비서의 작업 조회 도구({@code work_tree_list}, {@code work_tree_read})의 응답을 만든다(docs/features/agent/work-tree/design.md 의 「조회 도구(PR1)」,
 * 스펙 REQ4, REQ9).
 *
 * <p>대기와 진행 중은 {@link WorkTreeService}, 완료는 완료한 일의 범위 계산을 그대로 쓴다. 요청자 본인의 작업만 읽고, 남의 열쇠와 없는 열쇠는 같은 「찾지 못했다」
 * 결과다. 링크는 그 작업의 링크 목록에 있는 것만 받는다. 맡긴 일을 바꾸는 번호(일 번호, 하위 작업 번호)는 주지 않는다. 그 일은 {@code agent_status} 가 맡는다.
 */
@Service
@RequiredArgsConstructor
public class WorkTreeToolReads implements WorkTreeReads {
    /** 목록 한 번에 주는 작업 수다. */
    static final int LIST_LIMIT = 30;
    /** 완료 작업의 기본 범위(오늘까지의 날 수)다. 「지난주」 를 덮는다. */
    static final int DEFAULT_DAYS = 14;
    /** 완료 작업 범위의 상한(날 수)이다. 한 번 부를 때 읽는 질의 수를 묶어 둔다. */
    static final int MAX_DAYS = 31;
    /** 링크 하나에서 주는 글의 상한(글자 수)이다. */
    static final int LINK_CHARS = 4000;
    static final String ANSWER_LINK = "answer:";
    static final String FILE_LINK = "file:";
    static final String NOT_FOUND = "그 작업을 찾지 못했다. work_tree_list 로 key 와 day 를 확인한다.";

    private final WorkTreeService workTree;
    private final FinishedWorkService finishedWork;
    private final AnswerTexts answers;
    private final MessageFileTexts fileTexts;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    @Override
    @Transactional(readOnly = true)
    public WorkTreeToolResult list(CurrentUser user, WorkTreeListQuery query) {
        ZoneId zone = serviceTime.zone();
        LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
        LocalDate to = query.to() != null ? query.to() : today;
        LocalDate from = query.from() != null ? query.from() : to.minusDays(DEFAULT_DAYS - 1L);
        if (to.isAfter(today) || from.isAfter(to) || ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
            return WorkTreeToolResult.failed("invalid", "from 과 to 는 오늘까지, from 이 to 보다 앞이고 한 번에 " + MAX_DAYS + "일까지다.");
        }
        String column = query.column();
        List<Map<String, Object>> found = new ArrayList<>();
        if (column == null || !"finished".equals(column)) {
            WorkTreeView view = workTree.of(user);
            Stream.concat(view.waiting().stream(), view.running().stream())
                .filter(item -> column == null || column.equals(columnName(item.column())))
                .filter(item -> matches(titleOf(item), query.query()))
                .forEach(item -> found.add(openSummary(item, zone)));
        }
        if (column == null || "finished".equals(column)) {
            finishedWork.between(user, from, to).view().items().stream()
                .filter(item -> matches(titleOf(item), query.query()))
                .forEach(item -> found.add(finishedSummary(item)));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("items", found.stream().limit(LIST_LIMIT).toList());
        if (found.size() > LIST_LIMIT) {
            body.put("more", found.size() - LIST_LIMIT);
        }
        if (column == null || "finished".equals(column)) {
            body.put("finished_range", Map.of("from", from.toString(), "to", to.toString()));
        }
        return WorkTreeToolResult.ok(body);
    }


    @Override
    @Transactional(readOnly = true)
    public WorkTreeToolResult read(CurrentUser user, String key, LocalDate day, String link) {
        ZoneId zone = serviceTime.zone();
        WorkTreeView view = workTree.of(user);
        Optional<WorkTreeItem> open = Stream.concat(view.waiting().stream(), view.running().stream())
            .filter(item -> item.key().equals(key))
            .findFirst();
        if (open.isPresent()) {
            // 대기와 진행 중 작업은 아직 결과가 없어 링크가 없다
            return link == null ? WorkTreeToolResult.ok(openDetail(open.get(), zone)) : notFound();
        }
        LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
        if (day != null && day.isAfter(today)) {
            return notFound();
        }
        FinishedRange range = day != null ? finishedWork.between(user, day, day)
            : finishedWork.between(user, today.minusDays(MAX_DAYS - 1L), today);
        Optional<FinishedItem> finished = range.view().items().stream().filter(item -> item.key().equals(key)).findFirst();
        if (finished.isEmpty()) {
            return notFound();
        }
        ResultAnswer answer = range.answers().get(key);
        List<MessageFile> files = finished.get().files().stream().filter(file -> !file.deleted()).toList();
        if (link == null) {
            return WorkTreeToolResult.ok(finishedDetail(finished.get(), answer, files, zone));
        }
        return linkText(user, key, link, answer, files);
    }


    /** 링크 하나의 글이다. 그 작업의 링크 목록에 없는 링크는 찾지 못한 것이다. */
    private WorkTreeToolResult linkText(CurrentUser user, String key, String link, ResultAnswer answer, List<MessageFile> files) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("key", key);
        body.put("link", link);
        if (answer != null && link.equals(ANSWER_LINK + answer.messageId())) {
            String text = answers.ofMessages(answer.conversationId(), List.of(answer.messageId())).get(answer.messageId());
            if (text == null) {
                return notFound();
            }
            body.put("text", cut(text));
            return WorkTreeToolResult.ok(body);
        }
        Optional<MessageFile> file = files.stream().filter(it -> link.equals(FILE_LINK + it.id())).findFirst();
        if (file.isEmpty()) {
            return notFound();
        }
        body.put("title", file.get().title());
        body.put("type", file.get().type().value());
        fileTexts.text(user.id(), file.get(), LINK_CHARS).ifPresentOrElse(text -> body.put("text", text),
            () -> body.put("note", file.get().type() == MessageFileType.IMAGE ? "그림이라 제목만 준다." : "글로 읽을 수 없는 파일이라 제목만 준다."));
        return WorkTreeToolResult.ok(body);
    }


    private static Map<String, Object> openSummary(WorkTreeItem item, ZoneId zone) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("key", item.key());
        summary.put("column", columnName(item.column()));
        summary.put("kind", item.kind().name());
        summary.put("title", titleOf(item));
        summary.put("line", WorkTreeLines.text(item, zone));
        if (item.changedAt() != null) {
            summary.put("changed_on", LocalDate.ofInstant(item.changedAt(), zone).toString());
        }
        return summary;
    }


    private static Map<String, Object> openDetail(WorkTreeItem item, ZoneId zone) {
        Map<String, Object> detail = openSummary(item, zone);
        if (item.agent() != null && item.agent().name() != null) {
            detail.put("agent", item.agent().name());
        }
        detail.put("steps", item.steps().stream().map(WorkTreeToolReads::step).toList());
        detail.put("links", List.of());
        return detail;
    }


    /** 단계 한 줄이다. 맡은 에이전트가 올린 질문의 글은 「카드에서 답을 기다리는 질문」 구역이 주므로 여기서는 질문이 있는지와 답했는지만 준다. */
    private static Map<String, Object> step(WorkTreeStep step) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("kind", step.kind().name());
        putIfPresent(line, "title", step.title());
        putIfPresent(line, "report", step.text());
        putIfPresent(line, "state", step.state());
        putIfPresent(line, "need", step.need());
        if (step.agent() != null) {
            putIfPresent(line, "agent", step.agent().name());
        }
        if (step.refusal() != null) {
            line.put("refusal", step.refusal());
            line.put("retry", step.retry());
        }
        if (step.question() != null) {
            line.put("asked", true);
            line.put("answered", step.answered());
        }
        return line;
    }


    private static Map<String, Object> finishedSummary(FinishedItem item) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("key", item.key());
        summary.put("column", "finished");
        summary.put("kind", item.kind().name());
        summary.put("title", titleOf(item));
        summary.put("state", item.state().name());
        summary.put("day", item.day().toString());
        return summary;
    }


    private static Map<String, Object> finishedDetail(FinishedItem item, ResultAnswer answer, List<MessageFile> files, ZoneId zone) {
        Map<String, Object> detail = finishedSummary(item);
        if (item.agent() != null && item.agent().name() != null) {
            detail.put("agent", item.agent().name());
        }
        FinishedDetail more = item.detail();
        if (more != null) {
            putIfPresent(detail, "result", more.result());
            putIfPresent(detail, "error", more.errorCode());
            putIfPresent(detail, "target", more.target());
            if (more.dueAt() != null) {
                detail.put("due_at", more.dueAt().atZone(zone).toOffsetDateTime().toString());
            }
            if (!more.lines().isEmpty()) {
                detail.put("steps", more.lines().stream().map(line -> {
                    Map<String, Object> step = new LinkedHashMap<>();
                    step.put("kind", line.kind().name());
                    putIfPresent(step, "title", line.title());
                    putIfPresent(step, "target", line.target());
                    step.put("state", line.state().name());
                    return step;
                }).toList());
            }
            if (!more.members().isEmpty()) {
                detail.put("members", more.members().stream().map(member -> {
                    Map<String, Object> one = new LinkedHashMap<>();
                    putIfPresent(one, "label", member.label());
                    one.put("state", member.state().name());
                    return one;
                }).toList());
            }
        }
        List<Map<String, Object>> links = new ArrayList<>();
        if (answer != null) {
            links.add(Map.of("link", ANSWER_LINK + answer.messageId(), "title", "결과 답"));
        }
        files.forEach(file -> {
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("link", FILE_LINK + file.id());
            putIfPresent(one, "title", file.title());
            one.put("type", file.type().value());
            links.add(one);
        });
        detail.put("links", links);
        return detail;
    }


    /** 제목이다. 맡긴 일 카드에 제목이 없으면 맡은 에이전트 이름으로 만든다. 화면의 카드 머리와 같은 뜻이다. */
    private static String titleOf(WorkTreeItem item) {
        return item.title() != null ? item.title() : agentTitle(item.agent());
    }


    private static String titleOf(FinishedItem item) {
        return item.title() != null ? item.title() : item.kind() == FinishedKindView.TASK ? agentTitle(item.agent()) : null;
    }


    private static String agentTitle(AgentLabelView agent) {
        return agent != null && agent.name() != null ? agent.name() + "에게 맡긴 일" : "맡긴 일";
    }


    /** 공백과 대소문자를 무시하고 제목에 든 글인가. 검색어가 없으면 모두 맞다. */
    static boolean matches(String title, String query) {
        if (query == null) {
            return true;
        }
        return title != null && fold(title).contains(fold(query));
    }


    private static String fold(String text) {
        return text.replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }


    private static String columnName(WorkTreeColumnView column) {
        return column == WorkTreeColumnView.WAITING ? "waiting" : "running";
    }


    private static String cut(String text) {
        return text.codePointCount(0, text.length()) <= LINK_CHARS ? text : text.substring(0, text.offsetByCodePoints(0, LINK_CHARS));
    }


    private static void putIfPresent(Map<String, Object> map, String name, Object value) {
        if (value != null) {
            map.put(name, value);
        }
    }


    private static WorkTreeToolResult notFound() {
        return WorkTreeToolResult.failed("not_found", NOT_FOUND);
    }
}

package com.bifos.assistant.worktree.application;

import com.bifos.assistant.chat.artifact.application.MessageFileTexts;
import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.finishedwork.application.service.FinishedWorkService;
import com.bifos.assistant.finishedwork.application.dto.FinishedRange;
import com.bifos.assistant.finishedwork.application.dto.ResultAnswer;
import com.bifos.assistant.shared.contract.chat.FinishedDetail;
import com.bifos.assistant.shared.contract.chat.FinishedItem;
import com.bifos.assistant.shared.contract.chat.FinishedKindView;
import com.bifos.assistant.shared.contract.common.AgentLabelView;
import com.bifos.assistant.shared.contract.common.MessageFile;
import com.bifos.assistant.shared.contract.common.MessageFileType;
import com.bifos.assistant.mcp.tool.worktree.application.dto.BoardColumn;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeDetail;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeEntry;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeFailure;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeFound;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeLinkText;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeListArguments;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeReadArguments;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeReply;
import com.bifos.assistant.mcp.tool.worktree.application.port.WorkTreeReads;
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
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
    public WorkTreeReply list(CurrentUser user, WorkTreeListArguments arguments) {
        ZoneId zone = serviceTime.zone();
        LocalDate today = LocalDate.ofInstant(clock.instant(), zone);
        LocalDate to = arguments.to() != null ? arguments.to() : today;
        LocalDate from = arguments.from() != null ? arguments.from() : to.minusDays(DEFAULT_DAYS - 1L);
        if (to.isAfter(today) || from.isAfter(to) || ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
            return new WorkTreeFailure(WorkTreeFailure.Status.INVALID, "from 과 to 는 오늘까지, from 이 to 보다 앞이고 한 번에 " + MAX_DAYS + "일까지다.");
        }
        BoardColumn column = arguments.column();
        boolean finished = column == null || column == BoardColumn.FINISHED;
        List<WorkTreeEntry> found = new ArrayList<>();
        if (column != BoardColumn.FINISHED) {
            WorkTreeView view = workTree.of(user);
            Stream.concat(view.waiting().stream(), view.running().stream())
                .filter(item -> column == null || column == columnOf(item))
                .filter(item -> matches(titleOf(item), arguments.query()))
                .forEach(item -> found.add(openSummary(item, zone)));
        }
        if (finished) {
            finishedWork.between(user, from, to).view().items().stream()
                .filter(item -> matches(titleOf(item), arguments.query()))
                .forEach(item -> found.add(finishedSummary(item)));
        }
        return new WorkTreeFound(found.stream().limit(LIST_LIMIT).toList(), found.size() > LIST_LIMIT ? found.size() - LIST_LIMIT : null,
            finished ? new WorkTreeFound.Range(from, to) : null);
    }


    @Override
    @Transactional(readOnly = true)
    public WorkTreeReply read(CurrentUser user, WorkTreeReadArguments arguments) {
        String key = arguments.key();
        LocalDate day = arguments.day();
        ZoneId zone = serviceTime.zone();
        WorkTreeView view = workTree.of(user);
        Optional<WorkTreeItem> open = Stream.concat(view.waiting().stream(), view.running().stream())
            .filter(item -> item.key().equals(key))
            .findFirst();
        if (open.isPresent()) {
            // 대기와 진행 중 작업은 아직 결과가 없어 링크가 없다
            return arguments.link() == null ? openDetail(open.get(), zone) : notFound();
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
        return arguments.link() == null ? finishedDetail(finished.get(), answer, files, zone) : linkText(user, key, arguments.link(), answer, files);
    }


    /** 링크 하나의 글이다. 그 작업의 링크 목록에 없는 링크는 찾지 못한 것이다. */
    private WorkTreeReply linkText(CurrentUser user, String key, String link, ResultAnswer answer, List<MessageFile> files) {
        if (answer != null && link.equals(ANSWER_LINK + answer.messageId())) {
            String text = answers.ofMessages(answer.conversationId(), List.of(answer.messageId())).get(answer.messageId());
            return text == null ? notFound() : new WorkTreeLinkText(key, link, null, null, cut(text), null);
        }
        Optional<MessageFile> found = files.stream().filter(it -> link.equals(FILE_LINK + it.id())).findFirst();
        if (found.isEmpty()) {
            return notFound();
        }
        MessageFile file = found.get();
        String text = fileTexts.text(user.id(), file, LINK_CHARS).orElse(null);
        String note = text != null ? null : file.type() == MessageFileType.IMAGE ? "그림이라 제목만 준다." : "글로 읽을 수 없는 파일이라 제목만 준다.";
        return new WorkTreeLinkText(key, link, file.title(), file.type(), text, note);
    }


    private static WorkTreeEntry.Open openSummary(WorkTreeItem item, ZoneId zone) {
        return new WorkTreeEntry.Open(item.key(), columnOf(item), item.kind(), titleOf(item), WorkTreeLines.text(item, zone),
            item.changedAt() == null ? null : LocalDate.ofInstant(item.changedAt(), zone));
    }


    private static WorkTreeDetail openDetail(WorkTreeItem item, ZoneId zone) {
        return WorkTreeDetail.builder()
            .entry(openSummary(item, zone))
            .agent(nameOf(item.agent()))
            .steps(item.steps().stream().map(WorkTreeToolReads::step).toList())
            .links(List.of())
            .build();
    }


    /** 단계 한 줄이다. 맡은 에이전트가 올린 질문의 글은 「카드에서 답을 기다리는 질문」 구역이 주므로 여기서는 질문이 있는지와 답했는지만 준다. */
    private static WorkTreeDetail.OpenStep step(WorkTreeStep step) {
        boolean asked = step.question() != null;
        return new WorkTreeDetail.OpenStep(step.kind(), step.title(), step.text(), step.state(), step.need(), nameOf(step.agent()),
            step.refusal(), step.refusal() == null ? null : step.retry(), asked ? true : null, asked ? step.answered() : null);
    }


    private static WorkTreeEntry.Finished finishedSummary(FinishedItem item) {
        return new WorkTreeEntry.Finished(item.key(), BoardColumn.FINISHED, item.kind(), titleOf(item), item.state(), item.day());
    }


    private static WorkTreeDetail finishedDetail(FinishedItem item, ResultAnswer answer, List<MessageFile> files, ZoneId zone) {
        var detail = WorkTreeDetail.builder().entry(finishedSummary(item)).agent(nameOf(item.agent()));
        FinishedDetail more = item.detail();
        if (more != null) {
            detail.result(more.result()).error(more.errorCode()).target(more.target())
                .dueAt(more.dueAt() == null ? null : more.dueAt().atZone(zone).toOffsetDateTime());
            if (!more.lines().isEmpty()) {
                detail.steps(more.lines().stream()
                    .map(line -> new WorkTreeDetail.FinishedStep(line.kind(), line.title(), line.target(), line.state())).toList());
            }
            if (!more.members().isEmpty()) {
                detail.members(more.members().stream().map(member -> new WorkTreeDetail.Member(member.label(), member.state())).toList());
            }
        }
        List<WorkTreeDetail.Link> links = new ArrayList<>();
        if (answer != null) {
            links.add(new WorkTreeDetail.Link(ANSWER_LINK + answer.messageId(), "결과 답", null));
        }
        files.forEach(file -> links.add(new WorkTreeDetail.Link(FILE_LINK + file.id(), file.title(), file.type())));
        return detail.links(links).build();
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


    private static BoardColumn columnOf(WorkTreeItem item) {
        return item.column() == WorkTreeColumnView.WAITING ? BoardColumn.WAITING : BoardColumn.RUNNING;
    }


    private static @Nullable String nameOf(AgentLabelView agent) {
        return agent == null ? null : agent.name();
    }


    private static String cut(String text) {
        return text.codePointCount(0, text.length()) <= LINK_CHARS ? text : text.substring(0, text.offsetByCodePoints(0, LINK_CHARS));
    }


    private static WorkTreeFailure notFound() {
        return new WorkTreeFailure(WorkTreeFailure.Status.NOT_FOUND, NOT_FOUND);
    }
}

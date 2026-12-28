package com.bifos.assistant.mcp.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.attachment.config.AttachmentProperties;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.attachment.infra.AttachmentStore;
import com.bifos.assistant.mcp.application.dto.CaptureOrigin;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.UnaskedRootRuns;
import com.bifos.assistant.mcp.infra.McpPastedTextReadRepository;
import com.bifos.assistant.memory.application.MemoryMerges;
import com.bifos.assistant.memory.application.dto.OrganizeScope;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 모델이 남기는 기억과 지식 문서의 출처 표시를 실행 기록으로 정한다(ADR-20261204 / memory-auto-save). 저장은 막지 않는다. 계약은
 * {@code docs/features/memory/memory/flow.md} 의 「출처 표시」 가 갖는다.
 */
@Service
@RequiredArgsConstructor
public class McpCaptureJudge {
    private static final String PASTED_TEXT_NAME = "붙여넣은 글.txt";
    private static final Set<String> FILE_READING_TOOLS = Set.of("read_file", "terminal");
    private static final Pattern READ_FILE_LINE_RANGE = Pattern.compile(" L\\d+(?:-\\d+)?$");

    /**
     * 바깥 글을 읽지 않는다고 보는 도구다. 대화가 이 밖의 도구를 시작했으면 그 대화에서 남긴 기억에 {@code EXTERNAL} 표시가 붙는다(ADR-20261204 / memory-auto-save).
     *
     * <p>맡은 에이전트가 늘 부르는 {@code agent_report} 는 저장 여부와 서버가 정한 거절 글만 돌려줘 넣는다. {@code skills_list} 는 시스템 지시문의 스킬 색인에 이미 있는
     * 스킬의 이름과 설명만 돌려주고, 색인이 줄인 설명의 뒷부분도 {@code fos-ctx} 가 {@code skill_manage} 를 막아 모델이 바깥 글을 적을 수 없어 넣는다.
     *
     * <p>{@code agent_status} 와 {@code agent_stop} 은 맡긴 실행의 답을 돌려주므로 넣지 않는다. 그 답에 바깥 글이 실릴 수 있다.
     * {@code skill_view} 도 넣지 않는다. 사람이 올리거나 플러그인이 넣은 스킬의 본문과 참고 파일에 바깥 글이 있을 수 있다.
     * 할 일 제목을 돌려주는 {@code follow_up_list} 와 {@code follow_up_done} 도 넣지 않는다. 예약 작업의 실행이 바깥 글을 읽고 적은
     * 제목일 수 있다. {@code memory_search} 는 {@code memory_read} 와 같은 요청자의 기억만 돌려준다. 빠뜨리면 기억을 찾기만 한 대화도
     * 바깥 글을 읽은 대화가 되어 표시가 붙는다. {@code tool_search} 와 {@code tool_describe} 는 도구 정의만 읽는다. 실행을 중계하는 {@code tool_call} 은 넣지 않는다.
     * 작업의 지시문을 돌려주는 {@code task_read} 도 넣지 않는다. 바깥 글을 읽은 실행이 그 글을 지시문에 옮겨 두었을 수 있다.
     *
     * <p>{@code task_suggestion_check} 는 서버가 정한 칸 이름과 까닭만 돌려줘 넣는다.
     *
     * <p>저장한 계좌의 세 도구는 넣는다. 요청자가 저장한 이름표와 뒤 네 자리만 돌려주고, 이름표는 사람이 직접 쓴 메시지에 답하는 실행과 사람의 화면에서만 바뀐다.
     */
    public static final Set<String> INTERNAL_TOOLS = Set.of(
        McpToolName.MEMORY_READ.runName(),
        McpToolName.MEMORY_SEARCH.runName(),
        McpToolName.USER_PROFILE_READ.runName(),
        McpToolName.USER_PROFILE_UPDATE.runName(),
        McpToolName.ACCOUNT_LIST.runName(),
        McpToolName.ACCOUNT_SAVE.runName(),
        McpToolName.ACCOUNT_CARD.runName(),
        McpToolName.MEMORY_REMEMBER.runName(),
        McpToolName.MEMORY_SET_KINDS.runName(),
        McpToolName.FOLLOW_UP_PROPOSE.runName(),
        McpToolName.MEMORY_FORGET.runName(),
        McpToolName.MEMORY_UNDO.runName(),
        McpToolName.KNOWLEDGE_WRITE.runName(),
        McpToolName.TASK_KNOWLEDGE_WRITE.runName(),
        McpToolName.TASK_KNOWLEDGE_RESULT.runName(),
        McpToolName.KNOWLEDGE_ARCHIVE.runName(),
        McpToolName.AGENT_LIST.runName(),
        McpToolName.CONNECTOR_LIST.runName(),
        McpToolName.CONNECTION_RESUME.runName(),
        McpToolName.TASK_LIST.runName(),
        McpToolName.TASK_CREATE.runName(),
        McpToolName.TASK_UPDATE.runName(),
        McpToolName.TASK_SET_STATE.runName(),
        McpToolName.TASK_DELETE.runName(),
        McpToolName.TASK_SUGGESTION_CHECK.runName(),
        McpToolName.AGENT_DELEGATE.runName(),
        McpToolName.AGENT_REPORT.runName(),
        McpToolName.ARTIFACT_WRITE.runName(),
        McpToolName.FILE_SPACE_PUT.runName(),
        "todo",
        "skills_list",
        "tool_search",
        "tool_describe");

    /** 사이트의 overlay 와 제안을 남기기 전에 부르는 읽기를 더한 목록이다. 그 읽기가 무엇을 돌려줬는지는 따로 본다. */
    private static final Set<String> TOOLS_AROUND_SITE_WRITE = Stream.concat(INTERNAL_TOOLS.stream(),
        Stream.of(TaskKnowledgeTrail.READ_TOOL)).collect(Collectors.toUnmodifiableSet());

    private final TaskKnowledgeTrail knowledgeTrail;
    private final TurnQuestions turnQuestions;
    private final ExecutionEventRepository executionEvents;
    private final McpPastedTextReadRepository pastedTextReads;
    private final AttachmentService attachments;
    private final AttachmentProperties attachmentProperties;
    private final ProactiveCheckGuard checkGuard;
    private final List<UnaskedRootRuns> unaskedRootRuns;
    private final MemoryMerges merges;
    private final Clock clock;


    /**
     * 하루 정리 트리의 쓰기가 남길 출처 표시다(ADR-20261204 / memory-job-runs). 그 실행의 질문 없음과 대화로 표시를 붙이지 않고 {@code CLEANUP} 과 옮기는 제안의
     * 출처만 남긴다. 사용자가 직접 말한 기억을 합친 문서가 출처별 지우기의 "사람이 묻지 않은 실행" 에 걸리지 않게 한다. 합친 옛 문서의 표시는 저장이 옮긴다.
     *
     * @param replaces 그 쓰기의 {@code replaces}. 그 가운데 남은 제안의 기록으로 바깥 글과 사람이 묻지 않은 실행을 정한다
     */
    public CaptureOrigin organizeOriginOf(McpCaller caller, List<Long> replaces) {
        AgentExecution origin = caller.originExecution();
        Instant now = clock.instant();
        List<Mark> marks = new ArrayList<>(List.of(new Mark(Kind.CLEANUP, origin.conversationId(), origin.id(), now)));
        List<Long> proposals = merges.proposalsAmong(caller.user(), caller.organizeCollections(), replaces);
        for (MemoryCapture proposal : merges.proposalCapturesOf(proposals)) {
            if (proposal.externalRead()) {
                marks.add(new Mark(Kind.EXTERNAL, proposal.conversationId(), proposal.executionId(), now));
            }
            if (proposal.conversationId() == null || turnQuestions.questionOf(proposal.executionId(), caller.user().id()).isEmpty()) {
                marks.add(new Mark(Kind.UNATTENDED, proposal.conversationId(), proposal.executionId(), now));
            }
        }
        return new CaptureOrigin(List.copyOf(marks), false);
    }


    /** 하루 정리 트리의 쓰기 범위다. 그 실행의 collection 집합과 그 사용자의 오늘 하루 정리 실행이다. 하루 정리 트리가 아니면 null 이다. */
    public OrganizeScope organizeScopeOf(McpCaller caller) {
        if (!caller.organizing()) {
            return null;
        }
        return new OrganizeScope(caller.organizeCollections(), checkGuard.organizeRootsToday(caller.user().id()), checkGuard.organizeDayStart());
    }


    /**
     * 이 호출이 남길 출처 표시다(ADR-20261204 / memory-auto-save). 저장을 막지 않고 {@code /memory} 에 보일 표시만 낸다. 뜻은
     * {@code docs/features/memory/memory/flow.md} 의 「출처 표시」 가 갖는다.
     *
     * <p>{@code UNATTENDED} 는 origin 실행만 본다. 결과 전달 turn 이 있던 기본 대화에서 사용자가 직접 한 말까지 사람 없는 실행에서 온 것으로 보이지 않게 한다.
     * 대화에 섞인 무인 실행의 결과는 바깥 글처럼 {@code EXTERNAL} 로 본다.
     */
    public CaptureOrigin originOf(McpCaller caller, AgentExecution origin) {
        Long conversation = origin.conversationId();
        if (conversation == null) {
            return originOf(caller, origin, null, false);
        }
        Instant since = turnQuestions.externalReadSince(conversation, origin.hermesSessionId()).orElse(null);
        return originOf(caller, origin, since, externalReadOutsidePaste(conversation, since, INTERNAL_TOOLS));
    }


    /**
     * 사이트의 절에 덧대는 overlay 에 남길 출처 표시다. {@link #originOf} 와 두 가지가 다르다. 사건을 다 받지 못한 실행이 있으면 바깥 글을 읽은 것으로 보고,
     * {@code task_knowledge_read} 는 무엇을 돌려줬는지로 센다. 남기기 전에 읽기를 먼저 부르므로 그대로 세면 모든 overlay 에 표시가 붙는다
     * ({@code docs/features/memory/task-knowledge/design.md} 의 "바깥 글을 읽었는지 세는 법").
     */
    public CaptureOrigin siteOriginOf(McpCaller caller, AgentExecution origin) {
        Long conversation = origin.conversationId();
        if (conversation == null) {
            return originOf(caller, origin, null, false);
        }
        Instant since = turnQuestions.externalReadSince(conversation, origin.hermesSessionId()).orElse(null);
        return originOf(caller, origin, since, externalReadOutsidePaste(conversation, since, TOOLS_AROUND_SITE_WRITE)
            || missedEvents(conversation, since)
            || !knowledgeTrail.readOnlyInternal(conversation, since));
    }


    /** @param since 바깥 글을 보기 시작한 시각. 모든 조건이 같은 값을 쓴다. null 이면 대화 전체다 */
    private CaptureOrigin originOf(McpCaller caller, AgentExecution origin, Instant since, boolean externalRead) {
        Instant now = clock.instant();
        List<Mark> marks = new ArrayList<>();
        if (unattended(caller, origin)) {
            marks.add(new Mark(Kind.UNATTENDED, origin.conversationId(), origin.id(), now));
        }
        if (externalRead || origin.conversationId() != null && hasUnaskedRun(origin.conversationId(), origin.id(), since)) {
            marks.add(new Mark(Kind.EXTERNAL, origin.conversationId(), origin.id(), now));
        }
        return new CaptureOrigin(List.copyOf(marks), externalRead);
    }


    /**
     * 사용자가 직접 한 말만 있는 실행인가. 사람이 보낸 질문의 실행이고 그 대화가 바깥 글을 읽지 않았다. 말로 들은 사이트의 사실을 공용 제안으로 받을 때 쓴다
     * ({@code docs/features/memory/task-knowledge/design.md} 의 "공용 제안(PR4c)").
     */
    public boolean spoken(McpCaller caller, AgentExecution origin) {
        return siteOriginOf(caller, origin).marks().isEmpty();
    }


    /** origin 실행이 사람이 보낸 turn 의 루트가 아니다. 맡긴 실행, 대화 밖 실행, 예약 작업 turn, 결과 전달 turn 이 여기 든다. */
    private boolean unattended(McpCaller caller, AgentExecution origin) {
        return origin.parentExecutionId() != null
            || origin.conversationId() == null
            || turnQuestions.questionOf(origin.id(), caller.user().id()).isEmpty();
    }


    /**
     * 대화에 사람의 질문 없는 루트 실행(결과 전달 turn 등)이 있어 그 결과가 Hermes session 이력에 들어왔다. 예약 작업 turn(single-chat-ui 스펙
     * DECISION52)과 아침 브리핑 루트(DECISION50)는 세지 않는다. 예약 turn 을 알아볼 구현이 없으면 예약 turn 도 센다. 바깥 글 조건과 같은 시작 시각부터
     * 본다. 어제 session 의 결과 전달 turn 이 오늘 사용자가 직접 한 말에 표시를 붙이지 않게 한다. origin 실행 자신은 {@code UNATTENDED} 가 따로 보므로
     * 세지 않는다.
     */
    private boolean hasUnaskedRun(Long conversationId, Long originId, Instant since) {
        List<Long> unasked = turnQuestions.runsWithoutQuestion(conversationId, since).stream()
            .filter(id -> !id.equals(originId)).toList();
        if (unasked.isEmpty()) {
            return false;
        }
        Set<Long> excluded = new HashSet<>(checkGuard.briefingRoots(unasked));
        unaskedRootRuns.forEach(runs -> excluded.addAll(runs.scheduledAmong(unasked)));
        return !excluded.containsAll(unasked);
    }


    /**
     * 그 대화가 바깥 글을 읽었는가. 기록({@code memory_capture.external_read})에도 남긴다. 기본 대화의 옮긴 줄을 답장으로 집은 대화도
     * 바깥 글을 읽은 대화다. 그 줄의 원문을 만든 도구 사건은 다른 대화에 있다(single-chat-ui 설계 DECISION3). 비서가 쓴 제안의 시작 글을 누른 대화도 같다.
     *
     * <p>기본 대화는 지금 Hermes session 의 첫 실행부터 본다. 아침 브리핑이 메일을 읽은 날은 그날 내내 표시가 붙고, 다음 날 새 session 에서는
     * 붙지 않는다(single-chat-ui 스펙 REQ12, 사용자 2026-11-30). 그 밖의 대화는 대화 전체를 본다.
     */
    public boolean externalRead(Long conversationId) {
        return externalReadOutsidePaste(conversationId, turnQuestions.externalReadSince(conversationId).orElse(null), INTERNAL_TOOLS);
    }


    /** 붙여넣은 글을 읽은 것은 바깥 글로 세지 않는다. */
    private boolean externalReadOutsidePaste(Long conversationId, Instant since, Set<String> internalTools) {
        if (turnQuestions.outsideTextArrived(conversationId, since)) {
            return true;
        }
        if (!outsideToolStarted(conversationId, since, internalTools)) {
            return false;
        }
        List<ChatAttachment> pasted = attachments.allOf(conversationId).stream()
            .filter(attachment -> attachment.messageId() != null && !attachment.isPhoto()
                && PASTED_TEXT_NAME.equals(attachment.originalName()))
            .toList();
        if (pasted.isEmpty()) {
            return true;
        }
        Set<String> pastedPaths = pasted.stream()
            .map(attachment -> AttachmentStore.agentConversationDirectory(
                attachmentProperties.agentRoot(), attachment.uploadedByUserId(), conversationId) + "/" + attachment.storedName())
            .collect(Collectors.toSet());
        Set<String> pastedNames = pasted.stream().map(ChatAttachment::storedName).collect(Collectors.toSet());
        Set<String> internalOrFileReading = new HashSet<>(internalTools);
        internalOrFileReading.addAll(FILE_READING_TOOLS);
        return outsideToolStarted(conversationId, since, internalOrFileReading)
            || pastedTextReads.readsIn(conversationId, since, FILE_READING_TOOLS).stream()
                .anyMatch(event -> !readsOnlyPastedText(event, pastedPaths, pastedNames));
    }


    /**
     * 기억과 할 일이 함께 쓰는 바깥 글 판정이다. {@code since} 뒤에 그 대화가 {@code internalTools} 밖의 도구를 시작했거나 옮긴 줄을
     * 답장으로 집었으면 참이다. 기억은 지금 session 의 시작과 기억 목록을, 할 일은 바로 앞 session 의 시작과 할 일 목록을
     * 준다(follow-up-confirm-card 설계 「실행 나누기」).
     *
     * @param since 이 시각부터 본다. null 이면 대화 전체다
     */
    public boolean externalRead(Long conversationId, Instant since, Set<String> internalTools) {
        return outsideToolStarted(conversationId, since, internalTools) || turnQuestions.outsideTextArrived(conversationId, since);
    }


    /** 그 대화에서 {@code since} 뒤에 시작한 실행 가운데 사건을 다 받지 못한 것이 있는가. null 이면 대화 전체다. */
    private boolean missedEvents(Long conversationId, Instant since) {
        return executionEvents.existsMissedEventsInConversation(conversationId, since == null ? Instant.EPOCH : since);
    }


    private boolean outsideToolStarted(Long conversationId, Instant since, Set<String> internalTools) {
        return since == null
            ? executionEvents.existsOutsideToolStartInConversation(conversationId, internalTools)
            : executionEvents.existsOutsideToolStartInConversationSince(conversationId, since, internalTools);
    }


    /**
     * 실제 인자가 붙여넣기 파일 하나를 가리키는 경우만 뺀다. 가려지거나 잘린 인자는 기존 판정을 따른다.
     *
     * <p>Hermes 는 {@code read_file} 시작 기록에 경로 대신 파일 이름만 남기고, 줄 범위를 주면 뒤에 {@code " L1-500"} 같은 표시를 붙인다
     * ({@code agent/display.py} 의 {@code _preview_read_file}). 그래서 {@code read_file} 은 저장 파일 이름으로 비교한다.
     */
    private static boolean readsOnlyPastedText(ExecutionEvent event, Set<String> paths, Set<String> names) {
        String detail = event.detail();
        if (detail == null) {
            return false;
        }
        if ("read_file".equals(event.toolName())) {
            return names.contains(READ_FILE_LINE_RANGE.matcher(detail).replaceFirst(""));
        }
        return paths.stream().anyMatch(file -> directCat(detail, file));
    }


    /** 셸의 리다이렉션, 여러 파일, 이어 붙인 명령을 받아들이지 않는다. */
    private static boolean directCat(String command, String file) {
        if (!file.matches("/[-/a-zA-Z0-9_.]+")) {
            return false;
        }
        return command.equals("cat " + file) || command.equals("cat -- " + file)
            || command.equals("cat '" + file + "'") || command.equals("cat -- '" + file + "'")
            || command.equals("cat \"" + file + "\"") || command.equals("cat -- \"" + file + "\"");
    }
}

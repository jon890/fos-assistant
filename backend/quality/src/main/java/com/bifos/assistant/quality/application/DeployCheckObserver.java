package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.domain.VaultFileType;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.orchestration.subtask.application.WorkViews;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkSubtaskView;
import com.bifos.assistant.quality.application.dto.CheckObservation;
import com.bifos.assistant.quality.application.dto.ChildObservation;
import com.bifos.assistant.quality.domain.MidTurnJudgment;
import com.bifos.assistant.quality.domain.ToolObservation;
import com.bifos.assistant.quality.application.dto.TurnObservation;
import com.bifos.assistant.quality.domain.EvalResult.ServedModel;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.ConversationRootExecutions;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionContextSourceRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.util.ArrayList;
import com.bifos.assistant.memory.taskknowledge.application.PlaybookExecutionReads;
import com.bifos.assistant.quality.browserguide.application.BrowserGuideReads;
import com.bifos.assistant.quality.browserguide.domain.type.BrowserGuideVerdict;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 기능 하나가 돈 평가 대화에서 판정에 쓸 값을 모은다. 실행 줄과 사건, 답 메시지, 결과물, 보관 줄을 읽기만 한다.
 *
 * <p>판정은 {@link DeployCheckJudge} 가 이 값만 보고 한다. 모델이 쓴 글은 답 글 말고는 읽지 않는다.
 */
@Component
@RequiredArgsConstructor
class DeployCheckObserver {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 그림 서비스가 한도에 걸렸을 때 도구가 남기는 실패 요약이다. */
    private static final Pattern QUOTA = Pattern.compile("\\bHTTP 429\\b|usage_limit_reached|quota", Pattern.CASE_INSENSITIVE);

    private final AgentExecutionRepository executions;
    private final ConversationRootExecutions rootExecutions;
    private final ExecutionEventRepository events;
    private final ChatService chat;
    private final ResultDeliveryReads deliveries;
    private final ArtifactVaultFinder vault;
    private final ConnectorActionRepository connectorActions;
    private final ExecutionContextSourceRepository contextSources;
    private final WorkViews works;
    private final PlaybookExecutionReads playbookReads;
    private final BrowserGuideReads guideReads;
    private final LoginJudgeExecutions judges;


    /** 그 대화의 루트 실행이다. 만든 순서다. 사진 조회의 두 turn, 위임의 자동 turn 이 모두 든다. */
    List<AgentExecution> roots(Long conversationId) {
        return rootExecutions.findByConversationIdAndParentExecutionIdIsNullOrderByIdAsc(conversationId);
    }


    /** 루트 아래 실행이다. 루트 자신은 들지 않는다. */
    List<AgentExecution> descendants(Collection<Long> rootIds) {
        return rootIds.isEmpty() ? List.of() : executions.findByRootExecutionIdIn(rootIds).stream()
            .filter(execution -> !rootIds.contains(execution.id()))
            .toList();
    }


    /**
     * 그 대화에 아직 전하지 않은 끝난 맡긴 결과가 없는가. 예약 작업이 스킬로 맡긴 실행은 부모가 없어 {@link #delegationSettled} 의 자손에 들지 않으므로 이것으로 본다.
     */
    boolean resultsDelivered(Long conversationId) {
        return executions.findUndeliveredResults(conversationId).isEmpty();
    }


    /** 그 실행 줄의 오류 코드다. 줄이 없거나 실패하지 않았으면 null 이다. */
    String errorCodeOf(Long executionId) {
        return executionId == null ? null : executions.findById(executionId).map(AgentExecution::errorCode).orElse(null);
    }


    /** 그 대화의 실행 트리에 지금까지 적힌 마지막 사건 번호다. 사건이 없으면 0 이다. 차례 동작 뒤 도구를 고르는 경계다. */
    long lastEventId(Long conversationId) {
        List<Long> ids = treeExecutionIds(conversationId);
        return ids.isEmpty() ? 0L : events.lastTreeEventId(ids);
    }


    /** 그 대화의 실행 트리에서 {@code afterEventId} 뒤에 적힌 끝난 도구 사건이다. 동작 뒤 새 루트와, 기존 트리에서 이어 간 하위 작업의 호출을 함께 본다. */
    List<ToolObservation> toolsAfter(Long conversationId, long afterEventId) {
        return treeEvents(conversationId).stream()
            .filter(event -> event.id() > afterEventId && event.eventType() == ExecutionEventType.TOOL_COMPLETED)
            .sorted(Comparator.comparing(ExecutionEvent::id))
            .map(DeployCheckObserver::observedTool)
            .toList();
    }


    /** 간편인증과 할 일 끝내기 도구에 서버가 남긴 상태만 읽는다. 다른 도구의 상세 기록은 평가에 싣지 않는다. */
    static ToolObservation observedTool(ExecutionEvent event) {
        String name = event.calledToolName() == null ? event.toolName() : event.calledToolName();
        if (WithheldToolContent.followUpDone(name)) {
            String status = WithheldToolContent.followUpDoneStatus(event.detail()) ? event.detail() : null;
            return new ToolObservation(name, Boolean.TRUE.equals(event.failed()), status);
        }
        if (WithheldToolContent.simpleAuth(name)) {
            String status = event.detail() == null ? null : event.detail().split(" ", 2)[0];
            return new ToolObservation(name, Boolean.TRUE.equals(event.failed()), status);
        }
        if (DeployCheckJudge.IMAGE_GENERATE.equals(name) && Boolean.TRUE.equals(event.failed()) && quotaExhausted(event.errorSummary())) {
            return new ToolObservation(name, true, DeployCheckJudge.QUOTA_EXHAUSTED);
        }
        return new ToolObservation(event.toolName(), Boolean.TRUE.equals(event.failed()));
    }


    /** 도구의 실패 요약이 서비스 한도를 말하는가. 요약 글은 결과에 남기지 않는다. */
    private static boolean quotaExhausted(String errorSummary) {
        return errorSummary != null && QUOTA.matcher(errorSummary).find();
    }


    /** 그 실행들이 실제로 돈 모델이다. 처음 나온 순서이고 겹치지 않는다. 고정과 상관없이 도는 판단 실행({@link #judgeIds})은 뺀다. */
    List<ServedModel> servedModels(List<AgentExecution> tree) {
        List<Long> ids = tree.stream().map(AgentExecution::id).toList();
        return ids.isEmpty()
            ? List.of()
            : EvalUsageReader.count(tree, events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(ids), judgeIds(ids)).served();
    }


    /** 그 번호의 실행 줄이다. 대화에 붙지 않아 대화로 찾을 수 없는 실행을 읽는다. */
    List<AgentExecution> executions(Collection<Long> executionIds) {
        return executionIds.isEmpty() ? List.of() : executions.findAllById(executionIds);
    }


    /** 그 실행들 가운데 Control Plane 이 부른 화면 판단(로그인, 결제, 주문)과 답 중 글 판단 실행의 번호다. 고정한 모델과 상관없이 판단 단계로 돈다. */
    Set<Long> judgeIds(Collection<Long> executionIds) {
        return judges.judgeIds(executionIds);
    }


    private List<ExecutionEvent> treeEvents(Long conversationId) {
        List<Long> allIds = treeExecutionIds(conversationId);
        return allIds.isEmpty() ? List.of() : events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(allIds);
    }


    private List<Long> treeExecutionIds(Long conversationId) {
        List<Long> rootIds = roots(conversationId).stream().map(AgentExecution::id).toList();
        return Stream.concat(rootIds.stream(), descendants(rootIds).stream().map(AgentExecution::id)).toList();
    }


    /** 모델 호출 수다. 그 대화의 실행 줄 수(루트와 자손)로 센다. */
    int modelCalls(Long conversationId) {
        List<Long> rootIds = roots(conversationId).stream().map(AgentExecution::id).toList();
        return rootIds.size() + descendants(rootIds).size();
    }


    /**
     * 그 대화의 turn 루트 아래에 적힌 {@code INTENT_JUDGED} 사건에서 답 중 글의 판단 결과를 읽는다.
     * 읽지 못한 사건은 판단 실패로 센다(docs/features/chat/mid-turn-message/design.md 의 「판단 기록」).
     */
    List<MidTurnJudgment> midTurnJudgments(Long conversationId) {
        List<Long> childIds = descendants(roots(conversationId).stream().map(AgentExecution::id).toList()).stream()
            .map(AgentExecution::id)
            .toList();
        if (childIds.isEmpty()) {
            return List.of();
        }
        return events.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(childIds, ExecutionEventType.INTENT_JUDGED).stream()
            .map(event -> judgment(event.detail()))
            .toList();
    }


    private static MidTurnJudgment judgment(String detail) {
        try {
            JsonNode node = JSON.readTree(detail == null ? "{}" : detail);
            return new MidTurnJudgment(textOrNull(node.get("intent")), textOrNull(node.get("failure")));
        } catch (JacksonException ex) {
            return new MidTurnJudgment(null, "UNREADABLE");
        }
    }


    private static String textOrNull(JsonNode node) {
        return node == null || node.isNull() ? null : node.asString();
    }


    /** 그 대화의 마지막 하위 작업이 저장한 보고의 확인 여부다. 보고나 확인 여부가 없으면 null 이다. */
    Boolean lastReportVerified(Long conversationId) {
        List<WorkSubtaskView> lines = works.ofConversation(conversationId);
        return lines.isEmpty() || lines.getLast().report() == null ? null : lines.getLast().report().verified();
    }


    boolean hasUnstartedPlan(Long conversationId) {
        return works.ofConversation(conversationId).stream()
            .anyMatch(line -> line.status() == SubtaskStatus.PLANNED);
    }


    /**
     * 위임 기능이 끝났는지다. 루트의 위임 자식이 모두 끝났고, 대화에 전할 결과를 모두 전했고, 도는 전달 묶음이 없는 상태다. 도는 turn 이
     * 없는지는 부르는 쪽이 본다.
     *
     * <p>결과는 두 길로 전해진다. 맡긴 답의 {@code agent_delegate} 가 상한 안에 받아 간 결과는 그 도구 응답으로 전하고 전했다고만 적는다.
     * 묶음을 만들지 않는다. 상한을 넘긴 결과는 자동 답이 묶음으로 전한다(ADR-040). 그래서 묶음이 끝나기를
     * 기다리지 않고 전할 결과마다 전했다는 표시를 본다. 묶음을 만들 때 그 표시도 함께 적으므로 자동 답의 길은 묶음이 도는 동안만 더 기다린다.
     *
     * @return 위임 자식이 없으면 참. 바로 판정해 {@code NO_CHILD} 로 끝낸다
     */
    boolean delegationSettled(Long conversationId) {
        List<Long> rootIds = roots(conversationId).stream().map(AgentExecution::id).toList();
        List<AgentExecution> delegated = delegated(descendants(rootIds));
        List<WorkSubtaskView> lines = works.ofConversation(conversationId);
        if (delegated.isEmpty() && lines.isEmpty()) {
            return true;
        }
        // 줄만 서고 실행이 아직 없는 하위 작업도 있으므로 마무리하지 않은 일이 있으면 끝나지 않았다
        if (lines.stream().anyMatch(line -> line.workFinishedAt() == null && line.workStoppedAt() == null
            && line.status() != SubtaskStatus.PLANNED)) {
            return false;
        }
        // 실행을 만들기 전에 실패한 일은 실행 줄이 없어 아래 조건에 보이지 않는다. 그 까닭을 전하는 자동 turn 이 아직 남았다
        if (lines.stream().anyMatch(line -> line.startFailurePending() && line.workStoppedAt() == null)) {
            return false;
        }
        if (delegated.stream().anyMatch(execution -> execution.status() == ExecutionStatus.RUNNING)) {
            return false;
        }
        if (deliveries.states(conversationId).stream()
            .anyMatch(state -> state.status() == DeliveryStatus.DELIVERING)) {
            return false;
        }
        return delegated.stream()
            .filter(execution -> deliverable(execution, rootIds))
            .allMatch(execution -> execution.resultDeliveredAt() != null);
    }


    /**
     * 위임 결과가 대화에 전해졌는가. 자동 답의 묶음이 {@code DELIVERED} 이거나, 성공한 바로 맡긴 자식의 결과를 그 답의 도구 응답이 전했다.
     * 도구 응답으로 전한 결과는 전했다는 표시가 있고 어느 묶음에도 들지 않은 것으로 가른다. 실패한 묶음도 그 표시를 적기 때문이다.
     */
    private boolean delegationDelivered(Long conversationId, List<Long> rootIds, List<AgentExecution> descendants) {
        if (deliveries.states(conversationId).stream()
            .anyMatch(state -> state.status() == DeliveryStatus.DELIVERED)) {
            return true;
        }
        List<AgentExecution> deliveredInTurn = delegated(descendants).stream()
            .filter(execution -> rootIds.contains(execution.parentExecutionId()))
            .filter(execution -> execution.status() == ExecutionStatus.SUCCEEDED && execution.resultDeliveredAt() != null)
            .toList();
        if (deliveredInTurn.isEmpty()) {
            return false;
        }
        Set<Long> batched = deliveries.delegationResults(conversationId);
        // 일의 결과는 일 묶음(WORK)으로 전한다. 묶음이 있는 일의 실행(실패한 묶음 포함)은 도구 응답으로 전한 것이 아니다
        Set<Long> worksWithDelivery = deliveries.byWork(conversationId).keySet();
        Map<Long, Long> workOfSubtask = new HashMap<>();
        works.ofConversation(conversationId).forEach(line -> workOfSubtask.put(line.subtaskId(), line.workId()));
        return deliveredInTurn.stream()
            .filter(execution -> execution.subtaskId() == null || !worksWithDelivery.contains(workOfSubtask.get(execution.subtaskId())))
            .anyMatch(execution -> !batched.contains(execution.id()));
    }


    private static List<AgentExecution> delegated(List<AgentExecution> descendants) {
        return descendants.stream().filter(execution -> execution.delegationKey() != null).toList();
    }


    /** 대화에 전할 결과인가. 깨우기가 전하는 결과와 같은 조건이다({@code AgentExecutionRepository#findUndeliveredResults}). */
    private static boolean deliverable(AgentExecution execution, List<Long> rootIds) {
        return rootIds.contains(execution.parentExecutionId())
            && (execution.status() == ExecutionStatus.SUCCEEDED || execution.status() == ExecutionStatus.FAILED);
    }


    /** 대화의 마지막 비서 답 번호다. 없으면 null 이다. 평가 문항이 앞 차례의 답을 가리킬 때 쓴다. */
    Long lastAnswerId(CurrentUser evaluation, Long conversationId) {
        return chat.history(evaluation, conversationId, MessageCursor.ALL).messages().stream()
            .filter(message -> message.role() == MessageRole.ASSISTANT)
            .reduce((first, second) -> second)
            .map(ChatMessage::id)
            .orElse(null);
    }


    /** 그 실행이 남긴 답 글이 없는가. 답 메시지가 없거나 글이 비었으면 참이다. */
    boolean answerMissing(CurrentUser evaluation, Long conversationId, Long executionId) {
        return chat.history(evaluation, conversationId, MessageCursor.ALL).messages().stream()
            .filter(message -> message.role() == MessageRole.ASSISTANT && executionId.equals(message.executionId()))
            .allMatch(message -> message.content() == null || message.content().isBlank());
    }


    /**
     * 판정에 쓸 값을 모은다.
     *
     * @param timedOut 기능 마감을 넘겼는가
     */
    CheckObservation observe(CurrentUser evaluation, Long conversationId, boolean timedOut) {
        List<AgentExecution> roots = roots(conversationId);
        List<Long> rootIds = roots.stream().map(AgentExecution::id).toList();
        List<AgentExecution> descendants = descendants(rootIds);
        List<Long> allIds = Stream.concat(rootIds.stream(), descendants.stream().map(AgentExecution::id)).toList();
        Map<Long, List<ExecutionEvent>> eventsByExecution = new HashMap<>();
        if (!allIds.isEmpty()) {
            for (ExecutionEvent event : events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(allIds)) {
                eventsByExecution.computeIfAbsent(event.executionId(), id -> new ArrayList<>()).add(event);
            }
        }
        List<ChatMessage> history = chat.history(evaluation, conversationId, MessageCursor.ALL).messages();
        Map<Long, ChatMessage> answers = new HashMap<>();
        for (ChatMessage message : history) {
            if (message.role() == MessageRole.ASSISTANT && message.executionId() != null) {
                answers.put(message.executionId(), message);
            }
        }
        Map<Long, List<ChatArtifact>> artifacts = chat.artifactsByMessage(history);
        boolean approvalRequested = !connectorActions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(
            conversationId, evaluation.id(), ActionStatus.PENDING).isEmpty();

        Map<Long, BrowserGuideVerdict> guides = guideReads.judge(Stream.concat(roots.stream(), descendants.stream()).toList());
        List<TurnObservation> turns = new ArrayList<>();
        for (AgentExecution root : roots) {
            List<AgentExecution> tree = Stream.concat(
                Stream.of(root), descendants.stream().filter(execution -> root.id().equals(execution.rootExecutionId())))
                .toList();
            // 루트와 위임 자식의 사건을 적힌 순서(사건 번호)로 섞는다. 실패 뒤 다시 부르기 판정이 실제 호출 순서를 본다
            List<ToolObservation> tools = tree.stream()
                .flatMap(execution -> eventsByExecution.getOrDefault(execution.id(), List.of()).stream())
                .filter(event -> event.eventType() == ExecutionEventType.TOOL_COMPLETED)
                .sorted(Comparator.comparing(ExecutionEvent::id))
                .map(DeployCheckObserver::observedTool)
                .toList();
            List<ChildObservation> children = descendants.stream()
                .filter(execution -> root.id().equals(execution.parentExecutionId()))
                .map(execution -> new ChildObservation(execution.delegationKey() != null, execution.status().name(), execution.errorCode()))
                .toList();
            ChatMessage answer = answers.get(root.id());
            List<String> kinds = answer == null ? List.of() : artifacts.getOrDefault(answer.id(), List.of()).stream()
                .map(artifact -> VaultFileType.of(artifact.path()).map(type -> type.kind().name()).orElse(null))
                .filter(Objects::nonNull)
                .toList();
            turns.add(new TurnObservation(
                answer == null ? "" : answer.content(),
                root.status().name(),
                root.errorCode(),
                tools,
                children,
                kinds,
                approvalRequested,
                tree.isEmpty() ? List.of() : playbookReads.sections(contextSources.taskKnowledgeRefs(tree.stream().map(AgentExecution::id).toList())),
                guideVerdicts(tree, guides)));
        }
        int vaultRows = vault.putIdsOf(evaluation.id(), conversationId).size();
        boolean delivered = delegationDelivered(conversationId, rootIds, descendants);
        return new CheckObservation(turns, vaultRows, delivered, null, null, timedOut);
    }


    /** 트리에서 화면 도구를 쓴 실행마다의 브라우저 공통 요령 판정 이름이다. 세지 않는 실행은 뺀다. */
    private static List<String> guideVerdicts(List<AgentExecution> tree, Map<Long, BrowserGuideVerdict> guides) {
        return tree.stream().map(execution -> guides.getOrDefault(execution.id(), BrowserGuideVerdict.NOT_COUNTED))
            .filter(verdict -> verdict != BrowserGuideVerdict.NOT_COUNTED).map(Enum::name).toList();
    }
}

package com.bifos.assistant.orchestration.subtask.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkLine;
import com.bifos.assistant.orchestration.subtask.application.port.BlockedPurchases;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.subtask.application.port.PurchaseComparisonReceipts;
import com.bifos.assistant.orchestration.subtask.application.port.UnconfirmedPayments;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkSubtaskView;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.shared.util.ExternalData;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.orchestration.subtask.infra.SubtaskTexts;
import java.util.List;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.DelegationFailureText;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.subtask.domain.SubtaskReport;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.repository.SubtaskExecutionRepository;
import java.util.ArrayList;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.orchestration.subtask.application.dto.ReportOutcome;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskResult;
import com.bifos.assistant.orchestration.subtask.config.SubtaskReportProperties;
import java.time.Clock;
import java.time.Instant;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.transaction.annotation.Transactional;

/**
 * 하위 작업 줄과 결과를 읽는 쪽에 내고, 맡은 에이전트의 보고를 저장한다. {@code connector} 의 카드 조회, 맡기기 도구의 조회, 앞 결과 넘기기와 일의 결과 답이 쓴다. 끝난 하위 작업의 결과
 * 글은 앞 결과 넘기기와 결과 답이 같은 규칙을 쓴다(docs/features/agent/multi-task-card/design.md 의 「앞 결과 넘기기」, 「일 하나의 결과 답」).
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class WorkViews {

    /** 남은 결제를 두고 끝난 일을 다 끝났다고 전하지 않고, 확인한 결제를 다시 하지 않게 한다. */
    static final String REMAINING_PAYMENT_NOTE = "결제 화면을 사용자에게 넘긴 일이다. 결과에 남은 결제가 적혀 있으면 다 끝났다고 하지 않는다. "
        + "사용자에게 묻지 않고 agent_delegate 로 남은 결제만 새 일로 맡기고, 그 지시에 이미 확인한 결제를 적어 다시 결제하지 않게 한다. ";
    /** 결제가 됐는지 모르는 주문을 다시 결제하지 않게 한다. 닫은 결제가 함께 있어도 늘 준다. */
    static final String UNCONFIRMED_PAYMENT_NOTE = "결과를 확인하지 못한 결제는 새로 맡기지 않고 그렇다고 알린다. "
        + "사용자가 내역의 주문은 다른 주문이라고 분명히 답했을 때만 새 카드로 다시 승인받는다.";

    /** 목표를 이뤘는지 보고하지 않고 끝난 줄의 결과에 붙인다. */
    static final String NO_REPORT_NOTE = "맡은 에이전트가 목표를 이뤘는지 보고하지 않고 끝냈다. 상태가 끝남이어도 이룬 것으로 보지 않고, 이뤘는지는 위 답과 서버가 적은 결제 사실로 정한다. 결제나 신청을 이미 제출했을 수 있으면 다시 하거나 맡기지 않는다.";
    /** 보고는 했지만 목표를 이뤘는지와 확인 여부를 모두 비워 둔 줄의 결과에 붙인다. 이미 제출한 일일 수 있어 다시 해 두 번 제출하지 않게 한다. */
    static final String NO_GOAL_NOTE = "맡은 에이전트가 보고했지만 목표를 이뤘는지는 비워 뒀다. 이룬 것으로 보지 않는다. 이미 제출했고 확인만 못 한 일이면 다시 하거나 맡기지 않고, 제출한 것과 확인하지 못한 것을 말하고 내역 확인을 권한다.";
    /** 제출했지만 확인하지 못했다고 보고한 줄에 붙인다. 뒤에 본 것이나 까닭을 감싸 붙인다. */
    static final String UNVERIFIED_NOTE = "맡은 에이전트가 이미 제출했지만 된 것을 확인하지 못했다고 보고했다. 끝났다고 하지 않고, 본 것과 직접 볼 곳을 그대로 전한다. 되지 않은 것을 봤다고 했으면 되지 않았다고 전한다. 다시 제출하거나 새로 맡기지 않는다.";
    /** 확인했다고 보고한 줄에 붙인다. 뒤에 본 곳과 본 상태를 감싸 붙인다. */
    static final String VERIFIED_NOTE = "맡은 에이전트가 사이트에서 한 일의 결과를 읽어 확인했다고 보고했다.";
    /** 확인 여부를 비워 둔 줄에 붙인다. 사이트에서 쓴 일인지는 서버가 몰라 비서가 정한다. */
    static final String NO_VERIFICATION_NOTE = "맡은 에이전트가 확인 여부를 보고하지 않았다. 사이트에서 신청, 등록, 취소처럼 쓴 일이고 결과에 본 근거가 없으면 직접 한 번 읽고 답한다. 쓰지 않은 일과 결제는 이 말을 따르지 않는다.";
    /** 사이트가 막아 멈춘 줄의 까닭 뒤에 붙인다. 맡은 에이전트의 글이 아니라 서버의 지시라 감싸지 않는다. */
    static final String SITE_BLOCKED_NOTE = "브라우저로 열었을 때 사이트가 접근을 막아 멈췄다. 이 사이트를 직접 다시 열거나 이 사이트를 여는 일을 다시 맡기지 않는다.";

    private final DelegatedSubtaskRepository subtasks;
    private final SubtaskTexts texts;
    private final ExecutionOutputs outputs;
    private final AgentExecutionRepository executions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final AgentService agents;
    private final ObjectMapper json;
    private final SubtaskReportProperties reportProperties;
    private final DelegatedAsks asks;
    private final SubtaskWaits waits;
    private final PurchaseComparisonReceipts comparisons;
    private final BlockedPurchases blockedPurchases;
    /** 결제 쪽이 하위 작업의 일정과 조회를 쓰므로 부를 때 얻는다. */
    private final ObjectProvider<UnconfirmedPayments> payments;
    private final Clock clock;


    /** 이번 지시에서 결제했을 수 있고 결과를 아직 모르면 비서에게 줄 사실이다. 실행이 끝나기 전에 멈춘 줄에도 준다. */
    public Optional<String> unknownPayment(Long subtaskId) {
        return subtasks.findById(subtaskId).flatMap(row -> payments.getObject().unknownPayment(row, row.queuedAt()));
    }


    /** 결제를 할 일로 내려 사용자가 할 일에서 이어 가야 하는 줄이면, 그 결제의 종류에 맞는 사실이다. */
    public Optional<String> paymentDeferred(Long subtaskId) {
        return payments.getObject().deferred(subtaskId);
    }


    /** 구매를 맡기지 않은 줄이 구매 단추를 막은 채 실패했는가. 사 달라고 맡긴 줄은 까닭을 보고 다시 맡길 수 있어 들지 않는다. */
    public boolean purchaseBlocked(DelegatedSubtask row) {
        return row.status() == SubtaskStatus.FAILED && row.purchaseScope() != PurchaseScope.BUY && blockedPurchases.leftBy(row.id());
    }


    /**
     * 맡은 에이전트의 보고를 검사하고 가려 그 하위 작업의 마지막 보고로 저장한다(docs/features/agent/multi-task-card/design.md 의
     * 「맡은 에이전트의 결과 보고(PR2)」). 부른 실행이 그 줄의 지금 실행이고 줄이 돌고 있을 때만 저장한다.
     *
     * @param executionId 보고를 부른 실행
     * @param raw 모델이 보낸 값 그대로의 보고
     * @param connectionNotNeeded 뜬 연결 카드 없이도 맡은 일을 이어 갈 수 있다고 모델이 알렸다. 저장한 보고면 그 하위 작업의 연결 카드를 닫고, 하위 작업 자신이 아닌 맡긴 실행이면 저장하지 않고 그 실행이 띄운 것만 닫는다
     */
    @Transactional
    public ReportOutcome recordReport(Long userId, Long executionId, SubtaskReport raw, boolean connectionNotNeeded) {
        Long subtaskId = subtaskExecutions.findSubtaskId(executionId);
        if (subtaskId == null) {
            // 아직 하위 작업이 아닌 맡긴 실행이다. 사용자에게 물으면 하위 작업이 되어 이 카드를 기다리므로 지금 닫을 수 있게 한다
            boolean delegated = executions.findById(executionId)
                .filter(execution -> execution.userId().equals(userId) && execution.delegationKey() != null)
                .isPresent();
            return delegated ? closeOwnConnections(userId, executionId, connectionNotNeeded) : ReportOutcome.notSubtask();
        }
        Optional<DelegatedSubtask> row = subtasks.findById(subtaskId);
        if (row.isEmpty() || !row.get().userId().equals(userId) || row.get().status() != SubtaskStatus.RUNNING) {
            return ReportOutcome.notSubtask();
        }
        // 답을 받아 이어 가는 손자는 줄의 지금 실행으로 적히므로 번호만 보면 하위 작업의 앞 보고를 덮는다
        if (!executionId.equals(row.get().currentExecutionId())
            || !executions.findById(executionId).map(execution -> ownRun(execution, row.get())).orElse(false)) {
            // 맡긴 하위 작업은 이 실행보다 먼저 끝날 수 있어 대신 보고하지 못한다. 카드를 띄운 실행이 스스로 닫게 한다
            return closeOwnConnections(userId, executionId, connectionNotNeeded);
        }
        Optional<String> problem = reportProperties.rules().problem(raw);
        if (problem.isPresent()) {
            return ReportOutcome.invalid(problem.get());
        }
        String report = json.writeValueAsString(reportProperties.rules().clean(raw).recorded(executionId, clock.instant()));
        SealedText sealed = texts.sealReport(row.get(), report);
        if (subtasks.recordReport(subtaskId, executionId, sealed.content(), sealed.keyId()) == 0) {
            return ReportOutcome.notSubtask();
        }
        if (connectionNotNeeded) {
            waits.dropUnneededConnections(userId, subtaskId);
        }
        return ReportOutcome.saved();
    }


    /** 보고는 저장하지 않고 그 실행이 직접 띄운 연결 카드만 닫는다. 닫은 것이 없으면 거절한다. */
    private ReportOutcome closeOwnConnections(Long userId, Long executionId, boolean connectionNotNeeded) {
        return connectionNotNeeded && waits.dropUnneededConnectionsOf(userId, executionId)
            ? ReportOutcome.connectionClosed() : ReportOutcome.notSubtask();
    }


    /** 하위 작업 자신의 실행이다. 부모가 없거나 부모가 그 하위 작업 밖이다. 아니면 그 안에서 맡긴 실행(손자 이어 가기 포함)이다. */
    boolean ownRun(AgentExecution execution, DelegatedSubtask subtask) {
        return execution.parentExecutionId() == null
            ? !subtask.promoted() || Objects.equals(execution.hermesSessionId(), subtask.correlationSessionId())
            : !subtask.id().equals(subtaskExecutions.findSubtaskId(execution.parentExecutionId()));
    }


    /** 연결 카드에 대한 말이 없는 보고다. 열린 연결 카드는 그대로 기다린다. */
    @Transactional
    public ReportOutcome recordReport(Long userId, Long executionId, SubtaskReport raw) {
        return recordReport(userId, executionId, raw, false);
    }


    /** 그 사용자의 그 대화의 줄이다. 일 번호, 순번 순이다. 대화가 요청자의 것인지는 부르는 쪽이 확인했다. */
    public List<WorkSubtaskView> of(Long userId, Long conversationId) {
        return views(subtasks.findByUserIdAndConversationIdOrderByWorkIdAscSeqAsc(userId, conversationId));
    }


    /** 그 대화의 줄이다. 대화의 주인을 따로 확인한 쪽(품질 평가)만 부른다. */
    public List<WorkSubtaskView> ofConversation(Long conversationId) {
        return views(subtasks.findByConversationIdOrderByWorkIdAscSeqAsc(conversationId));
    }


    private List<WorkSubtaskView> views(List<DelegatedSubtask> rows) {
        return rows.stream()
            .map(row -> new WorkSubtaskView(
                row.id(),
                row.workId(),
                row.seq(),
                texts.name(row),
                row.agentId(),
                row.status(),
                row.dependsOn(),
                row.statusForDependents(),
                row.originExecutionId(),
                row.questionMessageId(),
                row.currentExecutionId(),
                row.queuedAt(),
                row.workStoppedAt(),
                row.workFinishedAt(),
                row.loginExpiredSubtaskId(),
                row.workFinishReason(),
                row.createdAt(),
                texts.title(row),
                shownReport(row),
                row.movedAt(), row.startFailurePending()))
            .toList();
    }


    /** 카드에 보일 보고다. 이어서 도는 줄은 멈추기 전의 보고를 지금 상태처럼 보이지 않는다(docs/features/agent/multi-task-card/design.md 의 「이어서 도는 줄」). */
    private SubtaskReport shownReport(DelegatedSubtask row) {
        SubtaskReport found = report(row).orElse(null);
        if (found == null || row.status() == SubtaskStatus.SUCCEEDED && Boolean.FALSE.equals(found.achieved())
            && !Objects.equals(found.executionId(), row.resultExecutionId())) {
            return null;
        }
        return beforeResume(row, found) ? found.stagesOnly() : found;
    }


    /** 줄이 이어서 돌기 전에 남긴 보고인가. 끝난 줄의 보고는 마지막 보고로 본다. */
    private static boolean beforeResume(DelegatedSubtask row, SubtaskReport report) {
        return switch (row.status()) {
            case WAITING -> true;
            // 새 실행 번호를 적기 전에도 맞도록 그 시도를 시작한 시각과 비교한다
            case RUNNING -> report.reportedAt() != null && report.reportedAt().isBefore(row.updatedAt());
            case PAUSED, BROWSER_WAIT -> report.executionId() != null && !report.executionId().equals(row.currentExecutionId());
            default -> false;
        };
    }


    /** 하위 실행이 시작되지 못한 까닭을 그 줄의 보고에 남긴다. */
    void recordStartFailure(DelegatedSubtask row, String reason) {
        SubtaskReport failure = new SubtaskReport(null, null, reason, List.of(), null, null, null, clock.instant());
        SealedText sealed = texts.sealReport(row, json.writeValueAsString(failure));
        subtasks.recordStartFailure(row.id(), sealed.content(), sealed.keyId());
    }


    /** 맡은 에이전트의 마지막 보고다. 없거나 풀지 못하거나 깨졌으면 빈 값이다. */
    public Optional<SubtaskReport> report(DelegatedSubtask row) {
        return texts.openReport(row).flatMap(text -> {
            try {
                return Optional.of(json.readValue(text, SubtaskReport.class));
            } catch (JacksonException ex) {
                log.warn("하위 작업 보고를 읽지 못했다 subtaskId={}", row.id());
                return Optional.empty();
            }
        });
    }


    /**
     * 요청자의 그 대화의 일 하나를 맡기기 도구가 돌려줄 줄로 읽는다. 다른 사용자나 다른 대화의 일은 없는 일과 같다(rule-47).
     *
     * @param resultMaxChars 끝난 줄의 결과를 이 길이에서 잘라 싣는다. 0 이면 싣지 않는다
     */
    public Optional<List<WorkLine>> work(Long userId, Long conversationId, Long workId, int resultMaxChars) {
        List<DelegatedSubtask> rows = subtasks.findByWorkIdOrderBySeqAsc(workId);
        if (rows.isEmpty() || rows.stream().anyMatch(row -> !owned(row, userId, conversationId))) {
            return Optional.empty();
        }
        return Optional.of(lines(rows, resultMaxChars));
    }


    /**
     * 요청자의 그 대화에서 마무리하지 않은 일마다 줄 목록이다. 일 번호 순이다. 결과는 싣지 않는다. 시작하지 않은 계획은 줄 상태 {@code PLANNED} 로 함께 주고,
     * 기한이 지난 계획은 뺀다(docs/features/agent/plan-preview/design.md 의 「계획 고치기」).
     */
    public List<List<WorkLine>> open(Long userId, Long conversationId) {
        Instant now = clock.instant();
        Map<Long, List<DelegatedSubtask>> works = subtasks.findByConversationIdAndWorkFinishedAtIsNullAndWorkStoppedAtIsNull(conversationId)
            .stream()
            .filter(row -> owned(row, userId, conversationId))
            .filter(row -> row.status() != SubtaskStatus.PLANNED || !WorkPlan.expired(row.plannedAt(), now))
            .sorted(Comparator.comparing(DelegatedSubtask::workId).thenComparing(DelegatedSubtask::seq))
            .collect(Collectors.groupingBy(DelegatedSubtask::workId, LinkedHashMap::new, Collectors.toList()));
        return works.values().stream().map(rows -> lines(rows, 0)).toList();
    }


    /** 줄을 도구가 돌려줄 모양으로 바꾼다. 끝남인 줄의 결과는 다른 에이전트가 쓴 글이라 늘 감싼다. */
    public List<WorkLine> lines(Collection<DelegatedSubtask> rows, int resultMaxChars) {
        Map<Long, Agent> owners = agents.byIds(rows.stream().map(DelegatedSubtask::agentId).distinct().toList());
        return rows.stream()
            .map(row -> new WorkLine(
                row.id(),
                row.workId(),
                texts.name(row),
                Optional.ofNullable(owners.get(row.agentId())).map(Agent::code).orElse(null),
                row.status(),
                row.dependsOn(),
                row.currentExecutionId(),
                lineResult(row, resultMaxChars),
                asking(row),
                resultMaxChars > 0 && row.status() == SubtaskStatus.FAILED && endedPayment(row).isPresent(),
                PurchaseScope.orders(row.purchaseScope()),
                purchaseBlocked(row)))
            .toList();
    }


    /**
     * 구매 범위 없이 맡아 주문서를 사람에게 넘긴 하위 작업이 있을 때 결과와 함께 비서에게 줄 글이다. 요금 두 건처럼 결제가 남은 채 끝날 수 있다. 구매 범위가 있는 일은 결제 한
     * 건이고 새 구매는 계획으로 맡겨 붙이지 않는다. 사용자가 닫은 결제가 있으면 {@link #endedPayment} 의 글이 다른 상품을 잇는 방법을 주므로 남은 결제를 맡기는 글은 빼고, 결과를
     * 모르는 결제를 새로 맡기지 말라는 글만 준다. 일의 결과 답과, 맡긴 답이 결과를 바로 받는 길이 같은 글을 쓴다.
     */
    public Optional<String> remainingPaymentNote(List<DelegatedSubtask> rows) {
        if (rows.stream().noneMatch(row -> row.purchaseScope() == null && waits.handedPayment(row.id()))) {
            return Optional.empty();
        }
        boolean closed = rows.stream().anyMatch(row -> endedPayment(row).isPresent());
        return Optional.of((closed ? "" : REMAINING_PAYMENT_NOTE) + UNCONFIRMED_PAYMENT_NOTE);
    }


    @Transactional(readOnly = true)
    public Optional<String> remainingPaymentNote(Long workId) {
        return remainingPaymentNote(subtasks.findByWorkIdOrderBySeqAsc(workId));
    }


    /** 그 일에 {@code asked} 까지 구매를 등록한 줄이 없는가. 한 질문은 구매를 한 번만 등록하므로, 이미 썼거나 등록할 수 없는 실행이면 구매 범위 없이 일이 만들어진다. */
    @Transactional(readOnly = true)
    public boolean purchaseMissing(Long workId, PurchaseScope asked) {
        return subtasks.findByWorkIdOrderBySeqAsc(workId).stream().map(DelegatedSubtask::purchaseScope)
            .noneMatch(scope -> scope != null && scope.compareTo(asked) >= 0);
    }


    /** 그 일에서 주문서를 열거나 사도록 구매를 등록한 하위 작업의 이름이다. 순번 순이다. */
    @Transactional(readOnly = true)
    public List<String> purchaseSteps(Long workId) {
        return subtasks.findByWorkIdOrderBySeqAsc(workId).stream().filter(row -> PurchaseScope.orders(row.purchaseScope())).map(texts::name).toList();
    }


    private String lineResult(DelegatedSubtask row, int maxChars) {
        if (maxChars <= 0) {
            return null;
        }
        return switch (row.status()) {
            case SUCCEEDED -> ExternalData.wrap(clip(resultOf(row), maxChars)) + Stream.of(reportFact(row), paymentFacts(row), comparisonFacts(row)).flatMap(Optional::stream)
                .map(fact -> "\n" + fact).collect(Collectors.joining());
            case FAILED -> failureOf(row, maxChars).orElse("하위 작업을 시작하지 못했다.")
                + comparisonFacts(row).map(fact -> "\n" + fact).orElse("");
            default -> null;
        };
    }


    /** 그 줄에서 답을 기다리는 질문의 이름과 묻는 까닭을 한 글로 감싼다. 맡은 에이전트가 쓴 글이다. 없으면 null 이다. */
    private String asking(DelegatedSubtask row) {
        List<String> questions = asks.openQuestions(row);
        return questions.isEmpty() ? null : ExternalData.wrap(String.join(" / ", questions));
    }


    /**
     * 요청자의 그 대화의 그 일의 줄 하나와 그 결과 글이다. 다른 사용자, 다른 대화, 다른 일의 줄은 없는 줄과 같다(rule-47). 결과 글은 앞 결과 넘기기와 결과 답이
     * 쓰는 같은 글이고, 끝남이 아니라 결과 실행이 없으면 비어 있다(docs/features/agent/multi-task-card/design.md 의 「일 하나의 결과 답」).
     */
    @Transactional(readOnly = true)
    public Optional<SubtaskResult> result(Long userId, Long conversationId, Long workId, Long subtaskId) {
        return line(userId, conversationId, workId, subtaskId)
            .map(row -> new SubtaskResult(row.id(), row.status(), row.resultExecutionId() == null ? null : resultOf(row)));
    }


    /** 요청자의 그 대화의 그 일의 줄인가. 작업 과정 읽기가 줄의 주인을 확인한다. */
    @Transactional(readOnly = true)
    public boolean owns(Long userId, Long conversationId, Long workId, Long subtaskId) {
        return line(userId, conversationId, workId, subtaskId).isPresent();
    }


    private Optional<DelegatedSubtask> line(Long userId, Long conversationId, Long workId, Long subtaskId) {
        if (workId == null || subtaskId == null) {
            return Optional.empty();
        }
        return subtasks.findById(subtaskId).filter(row -> owned(row, userId, conversationId) && workId.equals(row.workId()));
    }


    private static boolean owned(DelegatedSubtask row, Long userId, Long conversationId) {
        return Objects.equals(row.userId(), userId) && Objects.equals(row.conversationId(), conversationId);
    }


    /** 결과 실행의 답과, 그 뒤에 끝난 그 하위 작업 안의 위임 답이다. 결과 실행이 없으면 빈 글이다. */
    public String resultOf(DelegatedSubtask subtask) {
        AgentExecution result = subtask.resultExecutionId() == null
            ? null
            : executions.findById(subtask.resultExecutionId()).orElse(null);
        if (result == null) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        parts.add(nonNull(outputs.open(result)));
        for (AgentExecution inside : subtaskExecutions.findSucceededInside(subtask.id())) {
            if (result.finishedAt() != null && inside.finishedAt() != null && inside.finishedAt().isAfter(result.finishedAt())) {
                parts.add(nonNull(outputs.open(inside)));
            }
        }
        return String.join("\n\n", parts);
    }


    /**
     * 실패했거나 목표를 이루지 못한 그 줄의 마지막 시도가 못 한 까닭이다. 다시 하는 시도의 입력({@link #retryCause})과 일의 결과 답이 같은 글을 쓴다
     * (docs/features/agent/multi-task-card/design.md 의 「실패한 하위 작업 다시 하기」). 오류로 끝났으면 코드와 뜻, 멈추기 전까지 쓴 답이 있으면 그
     * 일부이고, 목표를 이루지 못했다고 보고했으면 보고한 까닭과 마지막 답이다. 실행 없이 끝났으면 시작하지 못한 까닭이다. 맡은 에이전트가 쓴 글은 감싼다. 사람의 고침
     * 앞의 실행은 옛 지시의 것이라 보지 않는다.
     *
     * @return 남은 까닭이 없으면 빈 값
     */
    public Optional<String> failureOf(DelegatedSubtask row, int maxChars) {
        return withNotes(row, attemptFailure(row, maxChars).orElse(null));
    }


    /**
     * 다시 하는 시도에 줄 앞 시도의 까닭이다. 사람(질문의 답, 로그인, 고르기, 승인)이나 브라우저 차례를 기다렸다 이어 가는 시도는 실패한 일을 다시 하는 것이 아니라
     * 빈 값이다. 이때 까닭을 주면 맡은 에이전트가 이미 한 일을 다른 방법으로 되풀이한다.
     *
     * @param handed 마지막 실행 뒤에 끝난 기다림이나 받은 답, 답을 받아 이어 간 손자의 결과를 이번 시도에 넘기는가
     */
    Optional<String> retryCause(DelegatedSubtask row, boolean handed, int maxChars) {
        AgentExecution last = subtaskExecutions.findLastEndedOwn(row.id());
        // 실행이 도는 동안 기다림이 끝났으면 멈추지 않고 이어 간다
        boolean waited = last != null && (pausedBy(row, last) || handed && last.status() == ExecutionStatus.SUCCEEDED);
        return waited ? Optional.empty() : attemptFailure(row, maxChars).flatMap(cause -> withNotes(row, cause));
    }


    /**
     * 그 실행이 사람이나 브라우저 차례를 기다리며 끝나 줄이 멈췄는가. 멈춘 시각은 지우지 않으므로 그 실행 앞의 멈춤과 가린다. 실패한 실행 뒤에 시작한 손자가 멈춘 것도 같은 칸에
     * 적히지만, 부모는 실패한 일을 다시 하는 것이라 뺀다. 실패한 때 열려 있던 카드를 사람이 그 뒤에 끝냈으면 부모도 그것을 기다린 것이라 손자가 또 멈춰도 빼지 않는다.
     */
    private boolean pausedBy(DelegatedSubtask row, AgentExecution last) {
        if (row.pausedAt() == null || !row.pausedAt().isAfter(last.startedAt())) {
            return false;
        }
        return last.status() != ExecutionStatus.FAILED
            || !subtaskExecutions.startedBetween(row.id(), last.finishedAt(), row.pausedAt())
            || waits.waitedAt(row.id(), last.finishedAt());
    }


    /** 까닭 뒤에 사이트 막힘, 제출의 확인 여부, 결제의 안내를 붙인다. 까닭이 없으면 안내만 준다. */
    private Optional<String> withNotes(DelegatedSubtask row, String cause) {
        Optional<String> note = waits.failureResultReason(row.id(), row.queuedAt());
        String blocked = siteBlocked(row) ? SITE_BLOCKED_NOTE : null;
        List<String> parts = Stream.of(cause, blocked, currentReport(row).flatMap(WorkViews::verification).orElse(null), note.orElse(null)).filter(Objects::nonNull).toList();
        return parts.isEmpty() ? Optional.empty() : Optional.of(String.join("\n", parts));
    }


    /**
     * 끝난 줄의 결과를 낸 실행이 보고한 확인 여부와 본 근거, 사이트가 막았다는 사실, 또는 보고에 빠진 것이다. 실행이 답을 내면 줄은 끝남이 되므로, 이 말이 없으면 비서가 끝남을 목표를 이룬 것으로
     * 읽는다. 서버는 답의 글을 보고 짐작하지 않는다. 질문을 올려 일이 된 실행은 보고하라는 안내를 받지 않고 시작했으므로 빠진 것은 알리지 않는다.
     *
     * @return 질문을 올려 일이 된 줄이 확인 여부를 보고하지 않았으면 빈 값
     */
    public Optional<String> reportFact(DelegatedSubtask row) {
        Optional<SubtaskReport> own = report(row).filter(found -> Objects.equals(found.executionId(), row.resultExecutionId()));
        Optional<String> verification = own.flatMap(WorkViews::verification);
        if (own.filter(SubtaskReport::siteBlocked).isPresent()) {
            // 제출한 뒤 사이트가 막아 확인하지 못한 줄도 끝남이다. 막혔다는 사실이 없으면 비서가 확인하려고 그 사이트를 다시 연다
            return Optional.of(verification.map(fact -> fact + "\n").orElse("") + SITE_BLOCKED_NOTE);
        }
        if (verification.isPresent() || row.promoted()) {
            return verification;
        }
        return Optional.of(own.map(found -> found.achieved() == null ? NO_GOAL_NOTE : NO_VERIFICATION_NOTE).orElse(NO_REPORT_NOTE));
    }


    /** 보고한 확인 여부와 본 근거다. 근거는 맡은 에이전트가 쓴 글이라 감싼다. 확인 여부를 비웠으면 빈 값이다. */
    private static Optional<String> verification(SubtaskReport report) {
        if (report.verified() == null) {
            return Optional.empty();
        }
        String evidence = nonNull(report.evidence());
        if (Boolean.TRUE.equals(report.verified()) && evidence.isBlank()) {
            return Optional.of("맡은 에이전트가 확인했다고 보고했지만 본 곳과 상태를 적지 않았다. 실제 결과의 확인 근거가 없어 미확인이다. "
                + "이미 제출했을 수 있는 일은 실제 결과를 확인하기 전 다시 제출하거나 새로 맡기지 않는다.");
        }
        String told = evidence.isBlank() ? " 본 근거나 까닭은 적지 않았다." : (report.unverified() ? " 본 것이나 까닭:\n" : " 본 곳과 본 상태:\n") + ExternalData.wrap(evidence);
        return Optional.of((report.unverified() ? UNVERIFIED_NOTE : VERIFIED_NOTE) + told);
    }


    /** 이번 지시 뒤에 사용자가 끝냄이나 그만둠으로 닫은 결제의 사실이다. 끝난 줄의 결과 글과 뒤 작업이 받는 앞 결과에 덧붙인다. 실패한 줄은 {@link #failureOf} 가 같은 글을 준다. */
    public Optional<String> endedPayment(DelegatedSubtask row) {
        return waits.endedPayment(row.id(), row.queuedAt());
    }


    /** 사용자가 결제를 닫은 구매가 그 하위 작업에 있으면 그 사실이다. */
    public Optional<String> closedPayment(Long subtaskId) {
        return subtasks.findById(subtaskId).flatMap(this::endedPayment);
    }


    /** 끝남인 줄의 결과에 덧붙이는 결제의 사실이다. 완료를 확인했거나, 결과를 모른 채 닫혔거나, 사용자가 닫은 결제다. 맡은 에이전트의 마지막 답에 빠져도 비서가 받는다. */
    public Optional<String> paymentFacts(DelegatedSubtask row) {
        return waits.paymentFacts(row.id(), row.queuedAt());
    }


    /** 같은 하위 작업의 최근 후보 카드 당시 금액이다. 결제 결과나 주문 확인과는 다른 사실로 전달한다. */
    public Optional<String> comparisonFacts(DelegatedSubtask row) {
        return comparisons.of(row);
    }


    /**
     * 그 줄의 지금(마지막) 실행이 사이트가 막아 멈췄다고 보고했는가. 막혔는지는 화면을 본 에이전트가 보고의 칸으로 정하고, 서버는 결과 글을 읽어 짐작하지 않는다
     * (docs/features/agent/multi-task-card/design.md 의 「실패한 하위 작업 다시 하기」).
     */
    public boolean siteBlocked(DelegatedSubtask row) {
        return currentReport(row).filter(SubtaskReport::siteBlocked).isPresent();
    }


    /** 그 줄의 지금(마지막) 실행이 이미 제출했지만 확인하지 못했다고 보고했는가. 실행이 그 뒤 오류로 끝나도 다시 하면 두 번 제출된다. */
    boolean unverified(DelegatedSubtask row) {
        return currentReport(row).filter(SubtaskReport::unverified).isPresent();
    }


    private Optional<SubtaskReport> currentReport(DelegatedSubtask row) {
        return report(row).filter(found -> Objects.equals(found.executionId(), row.currentExecutionId()));
    }


    /** 승인 상태가 실제 시도의 실패 이유를 가리지 않도록 따로 읽는다. */
    private Optional<String> attemptFailure(DelegatedSubtask row, int maxChars) {
        AgentExecution last = subtaskExecutions.findLastEndedOwn(row.id());
        Optional<SubtaskReport> report = report(row);
        if (last == null || last.startedAt().isBefore(row.queuedAt())
            || report.filter(found -> found.executionId() == null && found.reportedAt() != null && !found.reportedAt().isBefore(last.finishedAt())).isPresent()) {
            return report.filter(found -> found.executionId() == null).map(SubtaskReport::summary)
                .filter(reason -> reason != null && !reason.isBlank())
                .map(reason -> "실행을 시작하지 못했다: " + reason);
        }
        if (last.status() == ExecutionStatus.FAILED) {
            String partial = nonNull(outputs.open(last));
            return Optional.of("실행이 오류로 끝났다. " + DelegationFailureText.of(last.errorCode())
                + (partial.isBlank() ? "" : "\n멈추기 전까지 쓴 답:\n" + ExternalData.wrap(clip(partial, maxChars))));
        }
        Optional<String> reported = report.filter(found -> last.id().equals(found.executionId()) && Boolean.FALSE.equals(found.achieved()))
            .map(found -> {
                String reason = found.summary() == null ? "" : found.summary();
                if (row.purchaseScope() != null || "shopping".equals(found.kind())) {
                    // 끝내지 못한 조회와 이미 확인한 결제 사실을 함께 전달한다.
                    List<String> facts = found.fields().stream()
                        .filter(field -> !field.sensitive() && SubtaskReport.APPLIED.equals(field.state()) && field.after() != null && !field.after().isBlank())
                        .map(field -> field.name() + ": " + field.after()).toList();
                    if (!facts.isEmpty()) {
                        reason = reason + "\n확인한 사실:\n" + String.join("\n", facts);
                        return "구매 작업에서 일부 단계가 끝나지 않았다. 보고한 결과:\n" + ExternalData.wrap(clip(reason, maxChars));
                    }
                }
                return "맡은 에이전트가 목표를 이루지 못했다고 보고했다." + (reason.isBlank() ? ""
                    : " 보고한 까닭:\n" + ExternalData.wrap(clip(reason, maxChars)));
            });
        if (reported.isEmpty() && row.status() != SubtaskStatus.FAILED) {
            // 성공한 실행의 답은 못 한 까닭이 아니다. 결제 결과를 몰라 실패로 끝낸 줄만 보고가 없어도 마지막 답을 준다
            return Optional.empty();
        }
        // 보고한 까닭에는 사용자가 이어서 할 일이 빠질 수 있다. 그 안내는 맡은 에이전트의 마지막 답에 있다
        String answer = nonNull(outputs.open(last));
        List<String> parts = Stream.of(reported.orElse(null),
            answer.isBlank() ? null : "맡은 에이전트의 마지막 답:\n" + ExternalData.wrap(clip(answer, maxChars))).filter(Objects::nonNull).toList();
        return parts.isEmpty() ? Optional.empty() : Optional.of(String.join("\n", parts));
    }


    /** 결과 글을 상한에서 자르고 잘렸다고 적는다. */
    public static String clip(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars) + "\n(앞 작업 결과가 길어 " + maxChars + "자에서 잘랐다)";
    }


    private static String nonNull(String text) {
        return text == null ? "" : text;
    }
}

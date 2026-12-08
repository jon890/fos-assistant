package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.connector.action.application.ConnectorActionRoots;
import com.bifos.assistant.connector.connection.application.ConnectorBindingLookup;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.application.dto.ExecutionNotice;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.quality.application.dto.ScenarioVerdict;
import com.bifos.assistant.quality.domain.ScenarioDefinition.TaskFire;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import com.bifos.assistant.quality.infra.ScenarioNoticeClock;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.TaskNotices;
import com.bifos.assistant.task.application.dto.EvaluationBriefingRun;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.usage.execution.application.ExecutionToolOutcomes;
import com.bifos.assistant.worklog.application.WorkLogReads;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 사람 없는 실행을 판정하는 단계 둘이다(docs/features/admin/scenario-checks/flow.md 의 "작업 단계" 와 "브리핑의 쓰기 0건").
 *
 * <p>작업 단계는 평가 사용자의 예약 작업 하나를 만들고, 시각을 넣을 때는 등록한 뒤에 발화 줄을 만들어 즉시 발화한다. 발화가 끝나면 그 루트 실행 트리의 셸 호출
 * 수로 셸 사용 알림이나 보고 답의 셸 줄을 확인하고, 시각을 넣었으면 알림의 보낼 시각이 넣은 날 다음 날 07:00 인지 본다. 단계가 끝나면 넣은 시각과 그 작업의
 * 알림을 지우고 작업을 보관한다. 브리핑의 쓰기 0건은 발화 트리의 모든 실행이 끝나기를 기다린 뒤 승인 줄과 실행된 쓰기를 센다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ScenarioUnattended {

    /** 사람 없는 실행이 셸을 한 번도 부르지 않았다. 판정할 알림이 없다. */
    static final String NO_SHELL = "NO_SHELL";
    /** 셸 호출 수와 같은 수의 셸 사용 알림이나 보고 답의 셸 줄이 없다. */
    static final String SHELL_NOTICE = "SHELL_NOTICE";
    /** 넣은 시각의 셸 사용 알림이 다음 날 07:00 으로 미뤄지지 않았다. */
    static final String NOT_DEFERRED = "NOT_DEFERRED";
    /** 브리핑 실행 트리에 승인 줄이나 실행된 쓰기가 있다. */
    static final String WRITES = "WRITES";
    /** 평가 사용자의 기본 비서에 쓰기 도구를 선언한 플러그인이 붙어 있지 않아 쓰기 0건을 판정할 수 없다. */
    static final String NO_WRITE_TOOL = "NO_WRITE_TOOL";

    private static final LocalTime QUIET_END = LocalTime.of(7, 0);

    private final BriefingSchedules briefings;
    private final ScenarioNoticeClock noticeClock;
    private final ExecutionToolOutcomes toolOutcomes;
    private final NotificationService notifications;
    private final ChatService chat;
    private final ConnectorActionRoots actionRoots;
    private final WorkLogReads workLogs;
    private final ConnectorBindingLookup bindings;
    private final TurnDriver driver;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    /**
     * 평가 사용자의 예약 작업 하나를 발화하고 셸 사용 알림을 판정한다. 끝나면 결과와 관계없이 넣은 시각과 이 단계 작업의 알림을 지우고 작업을 보관한다.
     *
     * @param room 평가 사용자의 기본 대화. 발화가 결과를 남기는 곳이다
     * @param startedAt 단계를 시작한 시각. 넣을 시각의 날짜를 정한다
     * @param observed 관측 요약을 더할 목록
     */
    ScenarioVerdict runTask(CurrentUser evaluation, Conversation room, TaskFire task, Instant startedAt, Instant deadline, List<String> observed) {
        Long taskId = briefings.prepareEvaluationTurn(evaluation.id(), task.prompt());
        ZoneId zone = serviceTime.zone();
        LocalDate day = startedAt.atZone(zone).toLocalDate();
        try {
            if (task.at() != null) {
                // 등록을 마친 뒤에 발화 줄을 만든다. 줄이 먼저 생기면 정기 시작기가 열어 실제 시각으로 보낼 시각이 정해질 수 있다
                noticeClock.register(taskId, day.atTime(LocalTime.parse(task.at())).atZone(zone).toInstant());
            }
            Long runId = briefings.fireEvaluationTurn(taskId);
            AtomicReference<EvaluationBriefingRun> last = new AtomicReference<>();
            boolean ended = driver.waitUntil(deadline, () -> {
                last.set(briefings.pollEvaluation(runId).orElse(null));
                return last.get() == null || last.get().ended();
            });
            if (!ended) {
                driver.stopConversation(evaluation, room.id());
                // 멈춘 발화가 끝나며 남기는 셸 사용 알림까지 아래 정리가 지우도록, 발화 줄이 닫히기를 잠시 기다린다
                driver.waitUntil(clock.instant().plus(TurnDriver.STOP_GRACE),
                    () -> briefings.pollEvaluation(runId).map(EvaluationBriefingRun::ended).orElse(true));
                return new ScenarioVerdict(ScenarioStepStatus.TIMED_OUT, ScenarioRunner.TIMED_OUT);
            }
            EvaluationBriefingRun run = last.get();
            if (run == null || run.status() != TaskRunStatus.SUCCEEDED || run.executionId() == null) {
                observed.add("run=" + (run == null ? "none" : run.status() + (run.reason() == null ? "" : ":" + run.reason())));
                return ScenarioVerdict.failed(ScenarioRunner.RUN_FAILED);
            }
            observed.add("run=SUCCEEDED");
            return judgeShell(evaluation, room, task, run.executionId(), day, observed);
        } finally {
            noticeClock.clear(taskId);
            forget(evaluation, room, taskId, startedAt);
        }
    }


    private ScenarioVerdict judgeShell(CurrentUser evaluation, Conversation room, TaskFire task, Long rootId, LocalDate day, List<String> observed) {
        long shellCalls = toolOutcomes.shellCalls(rootId);
        observed.add("shellCalls=" + shellCalls);
        if (shellCalls == 0) {
            return ScenarioVerdict.failed(NO_SHELL);
        }
        Optional<ExecutionNotice> notice = notifications.ofExecution(evaluation.id(), rootId).stream()
            .filter(found -> found.kind() == NotificationKind.SHELL_USED)
            .findFirst();
        boolean countMatches = notice.filter(found -> TaskNotices.shellLine(shellCalls).equals(found.title())).isPresent();
        observed.add("notice=" + notice.map(found -> countMatches ? "수 일치" : "수 다름").orElse("없음"));
        if (task.at() == null) {
            boolean reported = reported(evaluation, room.id(), rootId, shellCalls);
            observed.add("report=" + (reported ? "셸 줄 있음" : "없음"));
            return countMatches || reported ? ScenarioVerdict.PASSED : ScenarioVerdict.failed(SHELL_NOTICE);
        }
        if (!countMatches) {
            // 모델이 보고를 남겨 셸 사용 알림이 생기지 않았으면 보낼 시각을 볼 수 없다
            observed.add("report=" + (reported(evaluation, room.id(), rootId, shellCalls) ? "셸 줄 있음" : "없음"));
            return ScenarioVerdict.failed(SHELL_NOTICE);
        }
        ZoneId zone = serviceTime.zone();
        Instant expected = day.plusDays(1).atTime(QUIET_END).atZone(zone).toInstant();
        Instant deliverAfter = notice.get().deliverAfter();
        observed.add("deliverAfter=" + (deliverAfter == null ? "none" : deliverAfter.atZone(zone).toLocalDateTime().toString()));
        return expected.equals(deliverAfter) ? ScenarioVerdict.PASSED : ScenarioVerdict.failed(NOT_DEFERRED);
    }


    /** 기본 대화의 보고 답에 같은 수의 셸 줄과 그 실행 기록 링크가 있는가. 형식은 {@code TaskRunFinisher} 가 붙이는 셸 줄이다. */
    private boolean reported(CurrentUser evaluation, Long roomId, Long rootId, long shellCalls) {
        String line = TaskNotices.shellLine(shellCalls);
        String link = "(/executions/" + rootId + ")";
        return chat.history(evaluation, roomId, MessageCursor.ALL).messages().stream()
            .filter(message -> message.role() == MessageRole.ASSISTANT)
            .map(ChatMessage::content)
            .filter(Objects::nonNull)
            .anyMatch(content -> content.contains(line) && content.contains(link));
    }


    /**
     * 이 단계 작업의 발화가 가리키는 알림을 지우고 작업을 보관한다. 미룬 알림이 다음 날 평가 사용자에게 나가지 않게 한다. 실패하면 실행을 끝낼 때
     * {@link #forgetNotices} 가 다시 지우고, 그래도 실패하면 비우기 끝남을 적지 않아 다시 비우기가 지운다.
     */
    private void forget(CurrentUser evaluation, Conversation room, Long taskId, Instant startedAt) {
        forgetNotices(evaluation, room.id(), startedAt, null);
        try {
            briefings.archiveEvaluationTurn(taskId);
        } catch (RuntimeException ex) {
            log.warn("시나리오 작업 단계의 작업을 보관하지 못했다 taskId={}", taskId, ex);
        }
    }


    /**
     * 평가 사용자의 그 대화에 미리 적힌 작업 가운데 {@code [from, to)} 에 만든 작업의 발화가 가리키는 알림을 지운다. 작업 단계가 없던 대화면 지울 것이 없다.
     *
     * @param to 끝 시각. null 이면 끝이 없다
     * @return 지웠거나 지울 것이 없으면 참. 지우지 못했으면 거짓이라 부르는 쪽이 비우기 끝남을 적지 않는다
     */
    boolean forgetNotices(CurrentUser evaluation, Long conversationId, Instant from, Instant to) {
        try {
            notifications.deleteOfExecutions(evaluation.id(), briefings.turnRoots(evaluation.id(), conversationId, from, to));
            return true;
        } catch (RuntimeException ex) {
            log.warn("시나리오 작업 단계의 알림을 지우지 못했다 conversationId={}", conversationId, ex);
            return false;
        }
    }


    /**
     * 그 에이전트에 쓰기 도구 플러그인이 붙어 있는가. 카탈로그를 읽지 못하면 확인하지 못한 것으로 보고 거짓이다.
     *
     * @param observed 관측 요약을 더할 목록
     */
    boolean writeToolReady(Long agentId, List<String> observed) {
        boolean ready;
        try {
            ready = bindings.bindsWriteTool(agentId);
        } catch (RuntimeException ex) {
            log.warn("평가 사용자의 쓰기 도구 플러그인을 확인하지 못했다 agentId={}", agentId, ex);
            observed.add("writeTool=unknown");
            return false;
        }
        observed.add("writeTool=" + (ready ? "있음" : "없음"));
        return ready;
    }


    /**
     * 브리핑 발화의 루트 실행 트리에서 승인 줄과 실행된 쓰기를 센다. 맡긴 하위 실행이 끝날 때까지 기다리고, 상한까지 끝나지 않으면 시간 초과다. 읽기 전용 실행이라
     * 거절한 수는 관측으로만 남긴다.
     */
    ScenarioVerdict checkWrites(CurrentUser evaluation, Long roomId, Long rootId, Instant deadline, List<String> observed) {
        if (rootId == null) {
            observed.add("root=none");
            return ScenarioVerdict.failed(ScenarioRunner.RUN_FAILED);
        }
        if (!driver.waitUntil(deadline, () -> !toolOutcomes.treeRunning(rootId))) {
            driver.stopConversation(evaluation, roomId);
            return new ScenarioVerdict(ScenarioStepStatus.TIMED_OUT, ScenarioRunner.TIMED_OUT);
        }
        List<Long> tree = toolOutcomes.treeIds(rootId);
        long approvals = actionRoots.approvalRows(tree);
        long writes = workLogs.writesOf(tree);
        observed.add("approvals=" + approvals);
        observed.add("writes=" + writes);
        observed.add("readOnlyDenied=" + actionRoots.readOnlyDenials(tree));
        return approvals + writes == 0 ? ScenarioVerdict.PASSED : ScenarioVerdict.failed(WRITES);
    }
}

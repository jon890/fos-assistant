package com.bifos.assistant.quality.application;

import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.connector.action.application.ConnectorActionRoots;
import com.bifos.assistant.connector.connection.application.ConnectorBindingLookup;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.quality.application.dto.ScenarioVerdict;
import com.bifos.assistant.quality.domain.ScenarioDefinition.TaskFire;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.dto.EvaluationBriefingRun;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.usage.execution.application.ExecutionToolOutcomes;
import com.bifos.assistant.worklog.application.WorkLogReads;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 사람 없는 실행을 판정하는 단계 둘이다(docs/features/admin/scenario-checks/flow.md 의 "작업 단계" 와 "브리핑의 쓰기 0건").
 *
 * <p>작업 단계는 평가 사용자의 예약 작업 하나를 만들어 즉시 발화한다. 발화가 끝나면 그 루트 실행 트리가 셸을 썼는지 보고, 셸 사용 알림과 보고 답의
 * 셸 줄이 남지 않았는지 확인한다(알림 스펙 DECISION25). 단계가 끝나면 그 작업의 알림을 지우고 작업을 보관한다. 브리핑의 쓰기 0건은 발화 트리의 모든 실행이 끝나기를 기다린 뒤 승인 줄과 실행된 쓰기를 센다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ScenarioUnattended {

    /** 사람 없는 실행이 셸을 한 번도 부르지 않았다. 판정할 것이 없다. */
    static final String NO_SHELL = "NO_SHELL";
    /** 셸을 쓴 실행에 셸 사용 알림이나 보고 답의 셸 줄이 남았다. */
    static final String SHELL_NOTICE = "SHELL_NOTICE";
    /** 브리핑 실행 트리에 승인 줄이나 실행된 쓰기가 있다. */
    static final String WRITES = "WRITES";
    /** 평가 사용자의 기본 비서에 쓰기 도구를 선언한 플러그인이 붙어 있지 않아 쓰기 0건을 판정할 수 없다. */
    static final String NO_WRITE_TOOL = "NO_WRITE_TOOL";

    private final BriefingSchedules briefings;
    private final ExecutionToolOutcomes toolOutcomes;
    private final NotificationService notifications;
    private final ChatService chat;
    private final ConnectorActionRoots actionRoots;
    private final WorkLogReads workLogs;
    private final ConnectorBindingLookup bindings;
    private final TurnDriver driver;
    private final Clock clock;


    /**
     * 평가 사용자의 예약 작업 하나를 발화하고 셸 알림이 없는지 판정한다. 끝나면 결과와 관계없이 이 단계 작업의 알림을 지우고 작업을 보관한다.
     *
     * @param room 평가 사용자의 기본 대화. 발화가 결과를 남기는 곳이다
     * @param startedAt 단계를 시작한 시각. 지울 알림의 범위를 정한다
     * @param observed 관측 요약을 더할 목록
     */
    ScenarioVerdict runTask(CurrentUser evaluation, Conversation room, TaskFire task, Instant startedAt, Instant deadline, List<String> observed) {
        Long taskId = briefings.prepareEvaluationTurn(evaluation.id(), task.prompt());
        try {
            Long runId = briefings.fireEvaluationTurn(taskId);
            AtomicReference<EvaluationBriefingRun> last = new AtomicReference<>();
            boolean ended = driver.waitUntil(deadline, () -> {
                last.set(briefings.pollEvaluation(runId).orElse(null));
                return last.get() == null || last.get().ended();
            });
            if (!ended) {
                driver.stopConversation(evaluation, room.id());
                // 멈춘 발화가 끝나며 남기는 알림까지 아래 정리가 지우도록, 발화 줄이 닫히기를 잠시 기다린다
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
            return judgeShell(evaluation, room, run.executionId(), observed);
        } finally {
            forget(evaluation, room, taskId, startedAt);
        }
    }


    private ScenarioVerdict judgeShell(CurrentUser evaluation, Conversation room, Long rootId, List<String> observed) {
        long shellCalls = toolOutcomes.shellCalls(rootId);
        observed.add("shellCalls=" + shellCalls);
        if (shellCalls == 0) {
            return ScenarioVerdict.failed(NO_SHELL);
        }
        boolean notice = notifications.ofExecution(evaluation.id(), rootId).stream()
            .anyMatch(found -> found.kind() == NotificationKind.SHELL_USED);
        boolean reported = reported(evaluation, room.id(), rootId);
        observed.add("notice=" + (notice ? "셸 알림 있음" : "없음"));
        observed.add("report=" + (reported ? "셸 줄 있음" : "없음"));
        return notice || reported ? ScenarioVerdict.failed(SHELL_NOTICE) : ScenarioVerdict.PASSED;
    }


    /** 기본 대화의 답에 그 실행 기록으로 가는 셸 줄이 있는가. 2026-12-11 전에 예약 작업의 답 끝에 붙던 줄의 모양이다. */
    private boolean reported(CurrentUser evaluation, Long roomId, Long rootId) {
        String link = "(/executions/" + rootId + ")";
        return chat.history(evaluation, roomId, MessageCursor.ALL).messages().stream()
            .filter(message -> message.role() == MessageRole.ASSISTANT)
            .map(ChatMessage::content)
            .filter(Objects::nonNull)
            .anyMatch(content -> content.contains("셸 명령 ") && content.contains(link));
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

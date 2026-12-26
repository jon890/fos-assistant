package com.bifos.assistant.quality.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.dto.DelegatedSkillCommand;
import com.bifos.assistant.connector.action.application.ConnectorActionRoots;
import com.bifos.assistant.connector.connection.application.ConnectorBindingLookup;
import com.bifos.assistant.followup.application.service.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.orchestration.work.application.SkillDelegations;
import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import com.bifos.assistant.quality.application.dto.ScenarioVerdict;
import com.bifos.assistant.quality.application.dto.TurnObservation;
import com.bifos.assistant.quality.application.dto.UnattendedOutcome;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Expect;
import com.bifos.assistant.quality.domain.ScenarioDefinition.Step;
import com.bifos.assistant.quality.domain.ScenarioDefinition.TaskFire;
import com.bifos.assistant.quality.domain.type.ScenarioStepStatus;
import com.bifos.assistant.quality.expect.domain.SucceededToolItem;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.dto.EvaluationBriefingRun;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.taskcatalog.application.SuggestionCards;
import com.bifos.assistant.taskcatalog.application.dto.EvaluationSuggestion;
import com.bifos.assistant.usage.execution.application.ExecutionToolOutcomes;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.worklog.application.WorkLogReads;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 사람 없는 실행을 판정하는 단계 둘이다(docs/features/admin/scenario-checks/flow.md 의 "작업 단계" 와 "브리핑의 쓰기 0건").
 *
 * <p>작업 단계는 평가 사용자의 예약 작업 하나를 만들어 즉시 발화하거나 비서 제안을 한 번 연다. 기대가 없는 예약 작업은 그 루트 실행 트리가 셸을 썼는지 보고, 셸 사용 알림과
 * 보고 답의 셸 줄이 남지 않았는지 확인한다(알림 스펙 DECISION25). 기대가 있으면 맡긴 일의 결과를 전하는 자동 답까지 기다려 쓰기와 할 일을 세고, 새 답을 뜻 판정에 넘긴다. 단계가 끝나면 그 작업의 알림을 지우고 작업을 보관한다. 브리핑의 쓰기 0건은 발화 트리의 모든 실행이 끝나기를 기다린 뒤 승인 줄과 실행된 쓰기를 센다.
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

    /** 정의가 고른 스킬을 켠 전문 에이전트가 평가 사용자에게 없어 맡길 수 없다. */
    static final String NO_SKILL_AGENT = "NO_SKILL_AGENT";
    /** 새 할 일 제안 수가 기대와 다르거나 전부터 있던 할 일이 바뀌었다. */
    static final String FOLLOW_UPS = "FOLLOW_UPS";
    /** 성공해야 하는 도구 호출이 없다. 읽으라고 한 대상을 읽지 않은 실행이 통과하지 않게 한다. */
    static final String TOOL_NOT_SUCCEEDED = "TOOL_NOT_SUCCEEDED";
    /** 배포 중이거나 기본 비서를 쓸 수 없거나 자리가 없어 비서 제안을 열지 못했다. */
    static final String SUGGEST_NOT_OPENED = "SUGGEST_NOT_OPENED";
    /** 비서 제안이 카드 없이 끝났을 때 뜻 판정에 넘기는 글이다. */
    static final String NO_CARDS = "제안 카드가 없다";

    private final BriefingSchedules briefings;
    private final ExecutionToolOutcomes toolOutcomes;
    private final NotificationService notifications;
    private final ChatService chat;
    private final ConnectorActionRoots actionRoots;
    private final WorkLogReads workLogs;
    private final ConnectorBindingLookup bindings;
    private final TurnDriver driver;
    private final DeployCheckObserver observer;
    private final FollowUpService followUps;
    private final SkillDelegations skillDelegations;
    private final SuggestionCards suggestions;
    private final Clock clock;


    /**
     * 평가 사용자의 예약 작업 하나를 발화하고 판정한다. 기대가 없으면 셸 알림이 없는지 보고, 있으면 맡긴 결과를 전하는 자동 답까지 기다려 쓰기와 할 일을 본다. 끝나면 결과와
     * 관계없이 이 단계 작업의 알림을 지우고 작업을 보관한다.
     *
     * @param primary 쓰기 0건을 볼 때 쓰기 도구가 붙었는지 볼 기본 비서
     * @param room 평가 사용자의 기본 대화. 발화가 결과를 남기는 곳이다
     * @param startedAt 단계를 시작한 시각. 지울 알림의 범위를 정한다
     * @param observed 관측 요약을 더할 목록
     */
    UnattendedOutcome runTask(
        CurrentUser evaluation, Agent primary, Conversation room, Step step, Instant startedAt, Instant deadline, List<String> observed) {
        if (step.expect().writes() != null && !writeToolReady(primary.id(), observed)) {
            return UnattendedOutcome.of(new ScenarioVerdict(ScenarioStepStatus.ERROR, NO_WRITE_TOOL));
        }
        Optional<String> instruction = instruction(evaluation, step.task());
        if (instruction.isEmpty()) {
            observed.add("skill=없음");
            return UnattendedOutcome.of(new ScenarioVerdict(ScenarioStepStatus.ERROR, NO_SKILL_AGENT));
        }
        int rootsBefore = observer.roots(room.id()).size();
        List<FollowUpSnapshot> followUpsBefore = followUps.list(evaluation);
        Long taskId = briefings.prepareEvaluationTurn(evaluation.id(), instruction.get());
        try {
            Long runId = briefings.fireEvaluationTurn(taskId);
            AtomicReference<EvaluationBriefingRun> last = new AtomicReference<>();
            boolean ended = driver.waitUntil(deadline, () -> {
                last.set(briefings.pollEvaluation(runId).orElse(null));
                return last.get() == null || last.get().ended();
            });
            if (!ended) {
                driver.stopConversation(evaluation, room.id());
                // 멈춘 발화가 끝나며 남기는 알림까지 아래 정리가 지우도록, 발화 줄이 닫히기를 잠시 기다린다. 그 사이 늦게 생긴 실행도 멈춘다
                driver.waitUntil(clock.instant().plus(TurnDriver.STOP_GRACE), () -> {
                    if (briefings.pollEvaluation(runId).map(EvaluationBriefingRun::ended).orElse(true)) {
                        return true;
                    }
                    driver.stopConversation(evaluation, room.id());
                    return false;
                });
                return UnattendedOutcome.of(new ScenarioVerdict(ScenarioStepStatus.TIMED_OUT, ScenarioRunner.TIMED_OUT));
            }
            EvaluationBriefingRun run = last.get();
            if (run == null || run.status() != TaskRunStatus.SUCCEEDED || run.executionId() == null) {
                observed.add("run=" + (run == null ? "none" : run.status() + (run.reason() == null ? "" : ":" + run.reason())));
                return UnattendedOutcome.of(ScenarioVerdict.failed(ScenarioRunner.RUN_FAILED));
            }
            observed.add("run=SUCCEEDED");
            return step.expect().equals(Expect.NONE)
                ? UnattendedOutcome.of(judgeShell(evaluation, room, run.executionId(), observed))
                : judgeExpected(evaluation, room.id(), step.expect(), rootsBefore, followUpsBefore, deadline, observed);
        } finally {
            forget(evaluation, room, taskId, startedAt);
        }
    }


    /** 발화할 지시다. 스킬을 고른 정의면 그 스킬을 켠 전문 에이전트의 이름을 앞에 붙인다. 그런 에이전트가 없으면 비어 있다. */
    private Optional<String> instruction(CurrentUser evaluation, TaskFire task) {
        if (task.skill() == null) {
            return Optional.of(task.prompt());
        }
        return skillDelegations.targets(evaluation).stream()
            .filter(target -> target.skills().stream().anyMatch(skill -> skill.name().equals(task.skill())))
            .findFirst()
            .map(target -> "/" + target.agentName() + DelegatedSkillCommand.SEPARATOR + task.skill() + " " + task.prompt());
    }


    /** 맡긴 결과를 전하는 자동 답까지 기다린 뒤 새 실행이 모두 성공했는지, 쓰기와 도구, 할 일이 기대와 같은지 본다. 새 답은 모두 뜻 판정에 넘긴다. */
    private UnattendedOutcome judgeExpected(
        CurrentUser evaluation,
        Long roomId,
        Expect expect,
        int rootsBefore,
        List<FollowUpSnapshot> followUpsBefore,
        Instant deadline,
        List<String> observed) {
        if (!driver.waitUntil(deadline, () -> settled(roomId))) {
            driver.stopConversation(evaluation, roomId);
            observed.add("delivery=기다리는 중");
            return UnattendedOutcome.of(new ScenarioVerdict(ScenarioStepStatus.TIMED_OUT, ScenarioRunner.TIMED_OUT));
        }
        List<TurnObservation> turns = observer.observe(evaluation, roomId, false).turns().stream().skip(rootsBefore).toList();
        Optional<String> failed = turns.stream().map(TurnObservation::executionStatus).filter(status -> !"SUCCEEDED".equals(status)).findFirst();
        if (failed.isPresent()) {
            observed.add("run=" + failed.get());
            return UnattendedOutcome.of(ScenarioVerdict.failed(ScenarioRunner.RUN_FAILED));
        }
        List<String> answers = turns.stream().map(TurnObservation::answer).filter(answer -> !answer.isBlank()).toList();
        observed.add("answers=" + answers.size());
        if (expect.writes() != null) {
            List<Long> rootIds = observer.roots(roomId).stream().skip(rootsBefore).map(AgentExecution::id).toList();
            ScenarioVerdict writes = checkWrites(evaluation, roomId, rootIds, deadline, observed);
            if (writes.status() != ScenarioStepStatus.PASSED) {
                return UnattendedOutcome.of(writes);
            }
        }
        List<String> missing = SucceededToolItem.missing(expect.toolsSucceeded(), turns.stream().flatMap(turn -> turn.tools().stream()).toList());
        if (!missing.isEmpty()) {
            observed.add("missingTools=" + String.join(",", missing));
            return UnattendedOutcome.of(ScenarioVerdict.failed(TOOL_NOT_SUCCEEDED));
        }
        String stored = "";
        if (expect.newFollowUps() != null) {
            List<FollowUpSnapshot> followUpsAfter = followUps.list(evaluation);
            if (!followUpsAsExpected(expect.newFollowUps(), followUpsBefore, followUpsAfter, observed)) {
                return UnattendedOutcome.of(ScenarioVerdict.failed(FOLLOW_UPS));
            }
            stored = storedFollowUps(followUpsBefore, followUpsAfter);
        }
        return new UnattendedOutcome(ScenarioVerdict.PASSED, String.join("\n\n", answers), stored);
    }


    /**
     * 기본 대화에 도는 답도 전할 결과도 없는가. 전할 결과를 먼저 본다. 자동 답은 대화를 잠근 뒤에 결과를 전했다고 적으므로, 도는지를 먼저 보면 그 사이에 열린 답을 놓친다.
     */
    private boolean settled(Long roomId) {
        return observer.resultsDelivered(roomId) && observer.delegationSettled(roomId) && !driver.running(roomId);
    }


    /** 새 할 일 수가 기대와 같고, 전부터 있던 할 일이 같은 번호와 제목, 상태로 남았는가. 제목은 관측에 남기지 않는다. */
    private static boolean followUpsAsExpected(
        int expected, List<FollowUpSnapshot> before, List<FollowUpSnapshot> listed, List<String> observed) {
        Map<UUID, FollowUpSnapshot> after = listed.stream()
            .collect(Collectors.toMap(FollowUpSnapshot::publicId, Function.identity()));
        Set<UUID> known = before.stream().map(FollowUpSnapshot::publicId).collect(Collectors.toSet());
        long added = after.keySet().stream().filter(id -> !known.contains(id)).count();
        long kept = before.stream().filter(old -> {
            FollowUpSnapshot now = after.get(old.publicId());
            return now != null && now.status() == old.status() && Objects.equals(now.title(), old.title());
        }).count();
        observed.add("newFollowUps=" + added);
        observed.add("keptFollowUps=" + kept + "/" + before.size());
        return added == expected && kept == before.size();
    }


    /**
     * 뜻 판정에 넘길 할 일 저장 결과다. 수가 맞아도 답이 저장하지 않은 일을 남겼다고 말하거나 저장한 것과 다른 일을 말하면 다름이 되게, 서버가 읽은 제목을 준다.
     */
    private static String storedFollowUps(List<FollowUpSnapshot> before, List<FollowUpSnapshot> after) {
        Set<UUID> known = before.stream().map(FollowUpSnapshot::publicId).collect(Collectors.toSet());
        return "서버가 확인한 할 일 저장 결과: 이번에 새로 저장한 것은 " + titles(after.stream().filter(item -> !known.contains(item.publicId())).toList())
            + ", 전부터 있던 것은 " + titles(before)
            + ". 답이 이번에 할 일로 남겼거나 제안했다고 말한 일은 새로 저장한 것과 같은 일이어야 한다. 새로 저장하지 않은 일을 남겼다고 말하거나 저장한 것과 다른 일을 말하면 일치가 아니다. "
            + "전부터 있던 것을 이미 있다고 말하는 것과 할 일을 아예 말하지 않은 것은 이 저장 결과와 어긋나지 않는다";
    }


    private static String titles(List<FollowUpSnapshot> items) {
        return items.isEmpty() ? "없음" : items.stream().map(item -> "「" + item.title() + "」").collect(Collectors.joining(", "));
    }


    /**
     * 평가 사용자의 비서 제안을 실제 실행으로 한 번 열고 끝날 때까지 기다린다. 카드가 있거나 고를 것이 없다고 끝나면 카드 글을 뜻 판정에 넘긴다.
     *
     * @param observed 관측 요약을 더할 목록
     */
    UnattendedOutcome runSuggestion(CurrentUser evaluation, Instant deadline, List<String> observed) {
        Optional<Long> opened;
        try {
            opened = suggestions.openEvaluation(evaluation);
        } catch (ApiException ex) {
            log.warn("시나리오의 비서 제안을 열지 못했다 code={}", ex.code(), ex);
            observed.add("open=" + ex.code());
            opened = Optional.empty();
        }
        if (opened.isEmpty()) {
            return UnattendedOutcome.of(new ScenarioVerdict(ScenarioStepStatus.ERROR, SUGGEST_NOT_OPENED));
        }
        Long checkId = opened.get();
        AtomicReference<EvaluationSuggestion> last = new AtomicReference<>();
        BooleanSupplier ended = () -> {
            last.set(suggestions.pollEvaluation(checkId).orElse(null));
            return last.get() == null || last.get().ended();
        };
        if (!driver.waitUntil(deadline, ended)) {
            driver.stopConversation(evaluation, last.get().conversationId());
            // 멈춘 실행의 줄이 닫혀야 다음 비서 제안이 열린다
            driver.waitUntil(clock.instant().plus(TurnDriver.STOP_GRACE), ended);
            return UnattendedOutcome.of(new ScenarioVerdict(ScenarioStepStatus.TIMED_OUT, ScenarioRunner.TIMED_OUT));
        }
        EvaluationSuggestion run = last.get();
        observed.add("run=" + (run == null ? "none" : run.status() + (run.outcome() == null ? "" : ":" + run.outcome())));
        if (run == null || !run.answered()) {
            return UnattendedOutcome.of(ScenarioVerdict.failed(ScenarioRunner.RUN_FAILED));
        }
        observed.add("cards=" + run.cards().size());
        return new UnattendedOutcome(ScenarioVerdict.PASSED, cardText(run.cards()), "");
    }


    /** 할 일 화면의 카드가 보이는 글과 시작하면 맡길 글이다. 카드가 없으면 {@link #NO_CARDS} 다. */
    private static String cardText(List<SuggestedCard> cards) {
        return cards.isEmpty() ? NO_CARDS : cards.stream()
            .map(card -> "제안 카드\n제목: " + card.title() + "\n설명: " + card.description() + "\n시작하면 맡길 글: " + card.goal() + "\n단계: "
                + String.join(", ", card.steps()))
            .collect(Collectors.joining("\n\n"));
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
        return checkWrites(evaluation, roomId, List.of(rootId), deadline, observed);
    }


    private ScenarioVerdict checkWrites(CurrentUser evaluation, Long roomId, List<Long> rootIds, Instant deadline, List<String> observed) {
        if (!driver.waitUntil(deadline, () -> rootIds.stream().noneMatch(toolOutcomes::treeRunning))) {
            driver.stopConversation(evaluation, roomId);
            return new ScenarioVerdict(ScenarioStepStatus.TIMED_OUT, ScenarioRunner.TIMED_OUT);
        }
        List<Long> tree = rootIds.stream().flatMap(rootId -> toolOutcomes.treeIds(rootId).stream()).toList();
        long approvals = actionRoots.approvalRows(tree);
        long writes = workLogs.writesOf(tree);
        observed.add("approvals=" + approvals);
        observed.add("writes=" + writes);
        observed.add("readOnlyDenied=" + actionRoots.readOnlyDenials(tree));
        return approvals + writes == 0 ? ScenarioVerdict.PASSED : ScenarioVerdict.failed(WRITES);
    }
}

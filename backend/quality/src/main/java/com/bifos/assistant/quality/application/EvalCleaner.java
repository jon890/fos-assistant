package com.bifos.assistant.quality.application;

import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.application.StoppedWorkRelease;
import com.bifos.assistant.connector.handoff.application.dto.StopReleaseResult;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.quality.application.dto.DeployCheckItems;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultFinder;
import com.bifos.assistant.chat.artifact.application.ArtifactVaultService;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.chat.conversation.application.service.EvaluationSessions;
import com.bifos.assistant.chat.conversation.domain.EvaluationConversation;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession.MadeThing;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession.Uncleaned;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.FeatureResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.ScenarioResult.StepResult;
import com.bifos.assistant.quality.domain.type.EvalCleanupOutcome;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.screenaction.application.EvalMadeCleaner;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.domain.Task;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 평가 문항 하나의 대화로 평가 전용 사용자에게 생긴 것을 지운다(docs/features/admin/agent-quality/design.md 의 「비우기」).
 *
 * <p>시각이 아니라 문항의 대화 번호로 찾는다. 함께 도는 배포 뒤 확인은 대화가 달라 그것이 만든 것을 지우지 않는다. 하나가 실패해도 나머지를 계속 지우고
 * 경고 로그만 남긴다. 부르는 쪽은 결과를 보고 「비우기 끝남」 을 적을지 정한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class EvalCleaner {

    private final TaskService tasks;
    private final FollowUpService followUps;
    private final ConnectorActionRepository connectorActions;
    private final ConnectorActionService actionService;
    private final ArtifactVaultFinder vaultFinder;
    private final ArtifactVaultService vault;
    private final DeployCheckCleaner deployCheckCleaner;
    private final EvalRuns evalRuns;
    private final QualityRunSlot slot;
    private final EvalRunStore runs;
    private final EvalDatabase database;
    private final ConversationRepository conversations;
    private final EvaluationUserService evaluationUsers;
    private final LiveProperties<QualityProperties> properties;
    private final Clock clock;
    private final BriefingSchedules briefings;
    private final NotificationService notifications;
    private final ConnectorHandoffRepository handoffs;
    private final StoppedWorkRelease stoppedWork;
    private final BrowserTurnSeats browserSeats;
    private final EvalMadeCleaner madeCleaner;
    private final EvaluationSessions sessions;
    private final DeployCheckRuns deployCheckRuns;


    /**
     * 문항 대화가 만든 예약 작업, 기억, 할 일, 보관본을 지우고 기다리는 승인 줄을 거절로 닫는다. 그 대화가 붙잡은 평가 사용자의 브라우저도 놓는다. 대화 자체는
     * 지우지 않는다.
     *
     * @param questionStartedAt 문항을 시작한 시각. 위임 자식이 만들어 대화 칸이 빈 예약 작업을 이 시각 뒤로 찾는다
     * @param questionEndedAt 다시 비울 때 그 문항이 끝난 뒤의 시각(다음 문항의 시작이나 줄이 끝난 시각). 지금 도는 문항의 것을 고르지 않게 한다. 없으면 null
     * @return 모두 지웠으면 참
     */
    public boolean cleanQuestion(CurrentUser evaluation, Long conversationId, Instant questionStartedAt, Instant questionEndedAt) {
        boolean all = archiveTasks(evaluation, conversationId, questionStartedAt, questionEndedAt);
        all &= rejectPending(evaluation, conversationId);
        all &= releaseBrowser(evaluation, conversationId);
        all &= deployCheckCleaner.forgetCaptured(evaluation, conversationId);
        all &= deleteFollowUps(evaluation, conversationId);
        all &= deleteVaultItems(evaluation, conversationId);
        return all;
    }


    /**
     * 문항이 쓴 대화를 다 비운 뒤 판정 직후에 부른다. 대화 밖에 만든 것을 되돌리고, 다 비운 대화의 자리에서 이 평가의 줄을 없앤다.
     *
     * @param cleaned 문항이 쓴 대화와, 그 대화를 {@link #cleanQuestion} 이 모두 비웠는지
     */
    EvalCleanupOutcome finishQuestionCleanup(Long runId, CurrentUser evaluation, Map<Long, Boolean> cleaned) {
        return finishCleanup(evaluation, runs.findById(runId).orElseThrow().publicId(), cleaned);
    }


    /**
     * 실행이 쓴 대화 하나를 비운 뒤 그 자리에서 이 실행의 줄을 없앤다.
     *
     * @param cleaned 대화를 모두 비웠으면 참
     * @return 남은 것이 없으면 참. 거짓이면 다시 비우기가 이어 비운다
     */
    boolean finishCleanup(Long runId, CurrentUser evaluation, Long conversationId, boolean cleaned) {
        return finishQuestionCleanup(runId, evaluation, Map.of(conversationId, cleaned)) == EvalCleanupOutcome.CLEANED;
    }


    /**
     * 그 주인이 대화 밖에 만든 것({@link Uncleaned#made()})을 종류마다 되돌리고, 다 비운 대화의 줄을 없앤다. 줄을 없애면 고정한 모델도 풀린다. 만든 것은 그 주인의
     * 대화를 모두 비운 뒤 되돌린다. 넘기기 카드가 놓여 문항의 일이 다시 돌지 않는다. 종류와 되돌리는 길은 {@link EvalMadeCleaner} 가 갖는다.
     *
     * @return 비우기 결과. 권한 도우미가 거절한 경로가 있으면 다시 보내지 않도록 줄에 남긴다
     */
    private EvalCleanupOutcome finishCleanup(CurrentUser evaluation, UUID owner, Map<Long, Boolean> cleaned) {
        EvalCleanupOutcome all = EvalCleanupOutcome.CLEANED;
        for (Map.Entry<Long, Boolean> entry : cleaned.entrySet()) {
            Long conversationId = entry.getKey();
            // 대화를 비우지 못해도 다른 종류는 되돌린다
            List<MadeThing> made = sessions.find(conversationId).flatMap(session -> session.of(owner)).map(Uncleaned::made).orElse(List.of())
                .stream().filter(thing -> !DeployCheckCleaner.FIRED_TASK.equals(thing.kind())).toList();
            EvalCleanupOutcome outcome = EvalCleanupOutcome.of(entry.getValue())
                .and(madeCleaner.clean(evaluation, made, rejected -> sessions.made(conversationId, owner, rejected)));
            if (outcome == EvalCleanupOutcome.CLEANED) {
                outcome = EvalCleanupOutcome.of(release(evaluation, owner, conversationId));
            }
            all = all.and(outcome);
        }
        return all;
    }


    /** 다 비운 줄을 없애고 지울 때를 적는다. 남기지 않기로 한 대화면 바로 지우고, 지우지 못하면 줄을 남긴다. */
    private boolean release(CurrentUser evaluation, UUID owner, Long conversationId) {
        try {
            if (sessions.find(conversationId).filter(session -> session.due(clock.instant())).isPresent()) {
                return deployCheckCleaner.dropConversation(evaluation, conversationId);
            }
            sessions.cleaned(conversationId, owner, keptUntil());
            return true;
        } catch (RuntimeException ex) {
            log.warn("다 비운 평가 대화의 자리를 고치지 못했다 conversationId={}", conversationId, ex);
            return false;
        }
    }


    /** 지금 끝난 실행의 대화를 남겨 둘 끝이다. */
    private Instant keptUntil() {
        return clock.instant().plus(properties.current().linkRetention());
    }


    /** 그 대화의 기다리는 승인 줄을 거절로 닫는다. 판정 직후 대화를 지우기 전에도 부른다. 줄은 기록으로 남는다. */
    boolean rejectPending(CurrentUser evaluation, Long conversationId) {
        boolean all = true;
        for (ConnectorAction action : connectorActions.findByConversationIdAndUserIdAndStatusOrderByIdAsc(
            conversationId, evaluation.id(), ActionStatus.PENDING)) {
            try {
                actionService.reject(evaluation, action.publicId());
            } catch (RuntimeException ex) {
                all = false;
                log.warn("평가 문항의 승인 줄을 거절하지 못했다 actionId={}", action.publicId(), ex);
            }
        }
        return all;
    }


    /**
     * 그 대화가 붙잡은 평가 사용자의 브라우저를 놓는다. 열린 브라우저 넘기기 카드는 이어 가지 않고 놓고(하위 작업의 카드면 그 하위 작업을 그만둔다), 브라우저 차례 줄에서
     * 그 대화의 일을 뺀다. 놓지 않으면 결제 카드나 확인을 기다리는 일이 사람 차지나 맡아 둔 자리로 남아, 다음 문항의 브라우저 호출이 "다른 작업이 확인을 기다린다" 로
     * 막힌다(docs/features/admin/agent-quality/design.md 의 「비우기」). 연결 카드는 브라우저를 붙잡지 않아 남긴다.
     */
    private boolean releaseBrowser(CurrentUser evaluation, Long conversationId) {
        boolean all = true;
        for (ConnectorAction card : handoffs.findOpen(conversationId, evaluation.id())) {
            if (card.handoff().need() == HandoffNeed.CONNECTION) {
                continue;
            }
            try {
                // 승인한 실행이 아직 돌아 카드를 놓지 못했으면 비우기를 끝내지 않는다. 다시 비우기가 실행이 끝난 뒤 다시 놓는다
                all &= stoppedWork.release(evaluation, card.publicId()) != StopReleaseResult.APPROVED_RUNNING;
            } catch (RuntimeException ex) {
                all = false;
                log.warn("평가 문항의 넘기기 카드를 놓지 못했다 actionId={}", card.publicId(), ex);
            }
        }
        try {
            browserSeats.dropConversation(evaluation.id(), conversationId);
        } catch (RuntimeException ex) {
            all = false;
            log.warn("평가 문항의 브라우저 차례를 놓지 못했다 conversationId={}", conversationId, ex);
        }
        return all;
    }


    /**
     * 그 대화의 예약 작업을 보관 처리한다. 루트 실행이 만든 작업은 대화 칸이 그 대화다. 위임 자식이 만든 작업은 대화 칸이 비므로, 문항 시작 뒤 생긴 대화 칸 빈 작업
     * 가운데 배포 뒤 확인의 고정 지시문이 아닌 것을 함께 보관 처리한다.
     */
    private boolean archiveTasks(CurrentUser evaluation, Long conversationId, Instant questionStartedAt, Instant questionEndedAt) {
        boolean all = true;
        for (TaskDetail detail : tasks.list(evaluation)) {
            Task task = detail.task();
            boolean ownConversation = Objects.equals(task.conversationId(), conversationId);
            boolean detachedChild = task.conversationId() == null
                && questionStartedAt != null
                && task.createdAt() != null
                && !task.createdAt().isBefore(questionStartedAt)
                && (questionEndedAt == null || task.createdAt().isBefore(questionEndedAt))
                && !DeployCheckItems.TASK_INSTRUCTION.equals(task.instruction());
            if (!ownConversation && !detachedChild) {
                continue;
            }
            try {
                tasks.archive(evaluation, task.publicId());
            } catch (RuntimeException ex) {
                all = false;
                log.warn("평가 문항이 만든 예약 작업을 보관 처리하지 못했다 taskId={}", task.publicId(), ex);
            }
        }
        return all;
    }


    /**
     * 시나리오를 돌리기 전에 평가 사용자의 열린 할 일과 제안을 지운다. 끝난 줄과 다른 사용자는 남긴다. 쌓인 할 일이 아침 브리핑을 채워 가상 소식이
     * 묻히지 않게 한다. 지우지 못하면 예외를 그대로 둬, 부르는 쪽이 첫 단계를 실행 오류로 적게 한다.
     */
    void clearOpenFollowUps(CurrentUser evaluation) {
        followUps.deleteOpenAndProposed(evaluation);
    }


    private boolean deleteFollowUps(CurrentUser evaluation, Long conversationId) {
        try {
            followUps.deleteForConversation(evaluation, conversationId);
            return true;
        } catch (RuntimeException ex) {
            log.warn("평가 문항이 만든 할 일을 지우지 못했다 conversationId={}", conversationId, ex);
            return false;
        }
    }


    private boolean deleteVaultItems(CurrentUser evaluation, Long conversationId) {
        try {
            for (Long id : vaultFinder.putIdsOf(evaluation.id(), conversationId)) {
                vault.delete(evaluation.id(), id);
            }
            return true;
        } catch (RuntimeException ex) {
            log.warn("평가 문항이 넣은 보관본을 지우지 못했다 conversationId={}", conversationId, ex);
            return false;
        }
    }


    /**
     * 끊긴 실행이 쓰던 대화에 지울 때를 적는다. 기동 처리가 실행을 닫기 전에 부른다. 이미 적혀 있으면 바꾸지 않는다. 기본 대화방에는 적지 않고, 그
     * 실행의 모델 고정만 먼저 푼다. 이어 비우다 실패해도 다음 확인이 끊긴 실행의 모델로 돌지 않게 한다.
     *
     * @param owner 끊긴 실행의 공개 번호
     */
    public void keepInterrupted(CurrentUser evaluation, UUID owner) {
        sessions.of(evaluation.id()).stream()
            .filter(conversation -> conversation.session().of(owner).isPresent())
            .forEach(conversation -> {
                if (conversation.room()) {
                    sessions.unpin(conversation.id(), owner);
                } else {
                    sessions.deleteAfter(conversation.id(), keptUntil());
                }
            });
    }


    /**
     * 끝난 실행이 비우지 못한 것을 다시 비우고, 지울 때가 지난 대화를 지운다. 평가 전용 사용자의 대화 가운데 자리({@code conversation.evaluation_session})가 있는 것만
     * 본다. 도는 실행의 것은 건드리지 않는다. 끊긴 평가와 비우기에 실패한 평가가 남긴 예약 작업이 발화하지 않게 한다. 평가 시작, 재기동, 하루 정리가 부른다.
     */
    public synchronized void recleanFinished() {
        try {
            // 대화보다 먼저 읽는다. 다시 비우는 사이에 끝난 실행을 비웠다고 적지 않는다
            List<Long> evals = evalRuns.uncleaned();
            List<Long> scenarios = evalRuns.uncleanedScenarios();
            List<CurrentUser> evaluations = evaluationUsers.all();
            Map<UUID, EvalCleanupOutcome> outcomes = new HashMap<>();
            evaluations.forEach(evaluation -> recleanLines(evaluation, outcomes));
            evals.forEach(runId -> settle(runId, outcomes, outcome -> evalRuns.settleCleanup(runId, outcome)));
            scenarios.forEach(runId -> settle(runId, outcomes, outcome -> evalRuns.markScenarioCleaned(runId)));
            evaluations.forEach(evaluation -> dropDue(evaluation, outcomes));
        } catch (RuntimeException ex) {
            log.warn("끝난 평가를 다시 비우다 멈췄다. 다음 시작과 하루 정리가 다시 비운다", ex);
        }
    }


    private void recleanLines(CurrentUser evaluation, Map<UUID, EvalCleanupOutcome> outcomes) {
        Map<UUID, List<EvaluationConversation>> byOwner = new LinkedHashMap<>();
        for (EvaluationConversation conversation : sessions.of(evaluation.id())) {
            conversation.session().uncleaned().forEach(line -> byOwner.computeIfAbsent(line.owner(), owner -> new ArrayList<>()).add(conversation));
        }
        byOwner.forEach((owner, conversations) -> {
            try {
                outcomes.put(owner, reclean(evaluation, owner, conversations));
            } catch (RuntimeException ex) {
                outcomes.put(owner, EvalCleanupOutcome.RETRY);
                log.warn("끝난 실행이 남긴 것을 다시 비우지 못했다 owner={}", owner, ex);
            }
        });
    }


    /** 끝난 주인 하나가 남긴 것을 비운다. 실행 줄이 없는 주인도 끝난 것으로 본다. */
    private EvalCleanupOutcome reclean(CurrentUser evaluation, UUID owner, List<EvaluationConversation> conversations) {
        Optional<QualityRun> run = runs.findByPublicId(owner);
        if (run.filter(QualityRun::running).isPresent()) {
            return EvalCleanupOutcome.RETRY;
        }
        Map<Long, Boolean> cleaned = new LinkedHashMap<>();
        for (EvaluationConversation conversation : conversations) {
            sessions.deleteAfter(conversation.id(), keptUntil());
            boolean shared = conversation.session().uncleaned().stream()
                .anyMatch(line -> !line.owner().equals(owner) && runs.findByPublicId(line.owner()).filter(QualityRun::running).isPresent());
            // 도는 실행이 함께 쓰는 기본 대화방은 다음 정리가 비운다
            cleaned.put(conversation.id(), !shared && clean(evaluation, conversation, conversation.session().of(owner).orElseThrow(), run.orElse(null)));
        }
        return finishCleanup(evaluation, owner, cleaned);
    }


    private boolean clean(CurrentUser evaluation, EvaluationConversation conversation, Uncleaned line, QualityRun run) {
        if (run == null || run.kind() == QualityRunKind.DEPLOY_CHECK) {
            // 배포 뒤 확인은 평가와 함께 돌 수 있어 대화 번호가 없는 예약 작업을 시각으로 찾지 않는다
            return conversation.room() ? deployCheckCleaner.cleanFired(evaluation, conversation.id(), DeployCheckCleaner.firedTasks(line))
                : cleanQuestion(evaluation, conversation.id(), null, null);
        }
        if (run.kind() == QualityRunKind.SCENARIO) {
            // 작업 단계의 미룬 셸 사용 알림이 다음 날 나가지 않게, 이 실행이 그 대화에 미리 적은 작업의 발화 알림만 지운다
            notifications.deleteOfExecutions(evaluation.id(),
                briefings.turnRoots(evaluation.id(), conversation.id(), line.since(), run.finishedAt()));
        }
        return cleanQuestion(evaluation, conversation.id(), line.since(), run.finishedAt());
    }


    /** 끝난 줄에 비우기 결과를 적는다. 남은 자리가 없는 실행은 다 비운 것이다. 평가 사용자를 지웠으면 그 사용자의 것도 함께 지워졌다. */
    private void settle(Long runId, Map<UUID, EvalCleanupOutcome> outcomes, Consumer<EvalCleanupOutcome> writer) {
        EvalCleanupOutcome outcome = outcomes.getOrDefault(runs.findById(runId).orElseThrow().publicId(), EvalCleanupOutcome.CLEANED);
        if (outcome != EvalCleanupOutcome.RETRY) {
            writer.accept(outcome);
        }
    }


    /** 다시 비울 것이 없는 대화 가운데 지울 때가 지난 것을 지운다. 끝난 실행의 대화인데 지울 때가 없으면 지금을 기준으로 적는다. */
    private void dropDue(CurrentUser evaluation, Map<UUID, EvalCleanupOutcome> outcomes) {
        for (EvaluationConversation conversation : sessions.of(evaluation.id())) {
            // 삭제 요청이 거절된 파일은 다시 보내지 않으므로, 실행에 거절을 적은 뒤 그 줄을 없앤다
            conversation.session().uncleaned().stream().map(Uncleaned::owner)
                .filter(owner -> outcomes.get(owner) == EvalCleanupOutcome.REJECTED)
                .forEach(owner -> sessions.cleaned(conversation.id(), owner, keptUntil()));
            if (conversation.room() || !conversation.session().uncleaned().isEmpty()) {
                continue;
            }
            if (conversation.session().due(clock.instant())) {
                deployCheckCleaner.dropConversation(evaluation, conversation.id());
            } else {
                sessions.deleteAfter(conversation.id(), keptUntil());
            }
        }
    }


    /**
     * 하루 한 번 비우기가 끝나지 않은 평가와 시나리오를 다시 비우고, 그래도 정리 기한이 지나 실행 슬롯을 쥔 줄은 격리한다. 보관 기간이 지난 대화를 지운 뒤 링크를 비운다. 줄과
     * 숫자는 남는다.
     */
    @Scheduled(cron = "${assistant.quality.cleanup-cron}")
    void sweep() {
        if (!database.open()) {
            return;
        }
        recleanFinished();
        slot.isolateExpired();
        dropDeadLinks();
    }


    /** 끝난 실행의 결과에서 지운 대화로 가는 링크를 뺀다. 지운 직후 멈췄어도 다음에 다시 찾는다. */
    public void dropDeadLinks() {
        dropDeadLinks(QualityRunKind.EVAL, run -> run.evalResult().items().stream().map(ItemResult::conversationPublicId), evalRuns::dropLinks);
        dropDeadLinks(QualityRunKind.SCENARIO, run -> run.scenarioResult().steps().stream().map(StepResult::conversationPublicId),
            evalRuns::dropScenarioLinks);
        dropDeadLinks(QualityRunKind.DEPLOY_CHECK, run -> run.results().stream().map(FeatureResult::conversationPublicId), deployCheckRuns::dropLinks);
    }


    private void dropDeadLinks(QualityRunKind kind, Function<QualityRun, Stream<UUID>> links, BiConsumer<Long, Set<UUID>> drop) {
        for (QualityRun run : runs.findEnded(kind)) {
            Set<UUID> dead = links.apply(run).filter(Objects::nonNull).collect(Collectors.toSet());
            if (dead.isEmpty()) {
                continue;
            }
            conversations.findActivePublicIds(dead).forEach(dead::remove);
            if (!dead.isEmpty()) {
                drop.accept(run.id(), dead);
            }
        }
    }
}

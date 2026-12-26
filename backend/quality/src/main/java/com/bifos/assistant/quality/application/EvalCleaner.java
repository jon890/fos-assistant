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
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.quality.config.QualityProperties;
import com.bifos.assistant.quality.domain.EvalResult.ItemResult;
import com.bifos.assistant.quality.domain.EvalResult.MadeThing;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.ScenarioResult.StepResult;
import com.bifos.assistant.quality.domain.type.EvalCleanupOutcome;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import com.bifos.assistant.quality.screenaction.application.EvalMadeCleaner;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.user.domain.AppUser;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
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
    private final RoomConversations rooms;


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
     * 문항이 대화 밖에 만든 것({@link ItemResult#made()})을 종류마다 되돌린다. 판정 직후와 다시 비우기가 대화 비우기({@link #cleanQuestion}) 뒤에 부른다.
     * 그래야 사람이 쥔 브라우저를 돌려주기 전에 그 대화의 넘기기 카드가 놓여 문항의 일이 다시 돌지 않는다. 종류와 되돌리는 길은 {@link EvalMadeCleaner} 가 갖는다.
     *
     * @param conversationsCleaned 그 문항의 대화 비우기가 끝났다. 거짓이면 넘기기 카드가 남았을 수 있어 사람이 쥔 브라우저는 돌려주지 않고 다음 비우기로 미룬다
     * @return 비우기 결과. 권한 도우미가 거절한 경로는 다시 보내지 않도록 문항에 기록한다
     */
    EvalCleanupOutcome cleanMade(Long runId, String bundle, String question, CurrentUser evaluation, List<MadeThing> made,
        boolean conversationsCleaned) {
        return madeCleaner.clean(evaluation, made, conversationsCleaned,
            rejected -> evalRuns.recordCleanupRejection(runId, bundle, question, rejected));
    }


    /** 판정 직후 그 문항이 적은 목록을 읽어 대화 비우기와 합친 결과를 돌려준다. */
    EvalCleanupOutcome finishQuestionCleanup(Long runId, String bundle, String question, CurrentUser evaluation, boolean conversationsCleaned) {
        EvalCleanupOutcome cleanup = EvalCleanupOutcome.of(conversationsCleaned);
        List<MadeThing> made = evalRuns.madeOf(runId, bundle, question);
        return made.isEmpty() ? cleanup : cleanup.and(cleanMade(runId, bundle, question, evaluation, made, conversationsCleaned));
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
     * 비우기가 끝나지 않은 끝난 평가 줄의 문항 대화를 다시 비운다. 끊긴 평가와 비우기에 실패한 평가가 남긴 예약 작업이 발화하지 않게 한다. 평가 시작, 재기동,
     * 하루 정리가 부른다.
     */
    public synchronized void recleanFinished() {
        for (Long runId : evalRuns.uncleaned()) {
            try {
                QualityRun run = runs.findById(runId).orElseThrow();
                Optional<AppUser> evaluation = evaluationUsers.find(run.groupId());
                if (evaluation.isEmpty()) {
                    // 평가 사용자를 지울 때 그 사용자의 것도 함께 지워졌다.
                    evalRuns.settleCleanup(runId, EvalCleanupOutcome.CLEANED);
                    continue;
                }
                CurrentUser user = EvaluationUserService.asCurrentUser(evaluation.get());
                EvalCleanupOutcome outcome = EvalCleanupOutcome.CLEANED;
                List<ItemResult> items = run.evalResult().items();
                for (int index = 0; index < items.size(); index++) {
                    ItemResult item = items.get(index);
                    Instant ended = index + 1 < items.size() && items.get(index + 1).startedAt() != null
                        ? items.get(index + 1).startedAt()
                        : run.finishedAt();
                    boolean conversationsCleaned = true;
                    for (Long conversationId : item.conversationIds()) {
                        conversationsCleaned &= cleanQuestion(user, conversationId, item.startedAt(), ended);
                    }
                    // 대화를 비우지 못해도 다른 종류는 되돌린다
                    outcome = outcome
                        .and(EvalCleanupOutcome.of(conversationsCleaned))
                        .and(cleanMade(runId, item.bundle(), item.question(), user, item.made(), conversationsCleaned));
                    for (Long setupId : item.setupConversationIds()) {
                        // 앞 대화는 판정에 쓰지 않아 보관하지 않는다. 지우지 못했으면 비우기 끝남을 적지 않아 다음에 다시 지운다
                        outcome = outcome.and(EvalCleanupOutcome.of(deployCheckCleaner.dropConversation(user, setupId)));
                    }
                }
                Set<Long> recorded = items.stream().flatMap(item -> item.conversationIds().stream()).collect(Collectors.toSet());
                outcome = outcome.and(EvalCleanupOutcome.of(dropUnrecorded(user, run, recorded)));
                if (outcome != EvalCleanupOutcome.RETRY) {
                    evalRuns.settleCleanup(runId, outcome);
                }
            } catch (RuntimeException ex) {
                log.warn("끝난 평가를 다시 비우지 못했다 runId={}", runId, ex);
            }
        }
        recleanScenarios();
    }


    /** 비우기가 끝나지 않은 끝난 시나리오 줄의 대화를 대화 번호로 다시 비운다. 다 비우면 비우기 끝남을 적고 슬롯을 놓는다. */
    private void recleanScenarios() {
        for (Long runId : evalRuns.uncleanedScenarios()) {
            try {
                QualityRun run = runs.findById(runId).orElseThrow();
                Optional<AppUser> evaluation = evaluationUsers.find(run.groupId());
                boolean all = true;
                if (evaluation.isPresent()) {
                    CurrentUser user = EvaluationUserService.asCurrentUser(evaluation.get());
                    // 작업 단계가 기본 대화 밖에 적은 대화는 비서 제안에 넣은 지난 부탁이다. 남으면 다음 비서 제안에 섞이므로 지운다
                    Set<Long> seeded = run.scenarioResult().taskConversationIds();
                    rooms.find(user.id()).map(Conversation::id).ifPresent(seeded::remove);
                    for (Long conversationId : run.scenarioResult().conversationIds()) {
                        if (seeded.contains(conversationId)) {
                            all &= deployCheckCleaner.dropConversation(user, conversationId);
                            continue;
                        }
                        // 작업 단계의 미룬 셸 사용 알림이 다음 날 나가지 않게, 이 실행이 그 대화에 미리 적은 작업의 발화 알림만 지운다
                        notifications.deleteOfExecutions(user.id(),
                            briefings.turnRoots(user.id(), conversationId, run.startedAt(), run.finishedAt()));
                        all &= cleanQuestion(user, conversationId, run.startedAt(), run.finishedAt());
                    }
                    all &= dropUnrecorded(user, run, Set.copyOf(run.scenarioResult().conversationIds()));
                }
                if (all) {
                    evalRuns.markScenarioCleaned(runId);
                }
            } catch (RuntimeException ex) {
                log.warn("끝난 시나리오를 다시 비우지 못했다 runId={}", runId, ex);
            }
        }
    }


    /** 대화를 열고 그 번호를 평가 DB 에 적기 전에 멈춘 대화를 session 에 든 평가 번호로 찾아 지운다. 말을 보내기 전이라 다른 것은 만들지 않았다. */
    private boolean dropUnrecorded(CurrentUser evaluation, QualityRun run, Set<Long> recorded) {
        boolean all = true;
        for (Conversation conversation : conversations.findByUserIdAndHermesRootSessionIdStartingWithAndDeletedAtIsNull(
            evaluation.id(), RunSession.qualityPrefix(run.publicId()))) {
            if (!recorded.contains(conversation.id())) {
                all &= deployCheckCleaner.dropConversation(evaluation, conversation.id());
            }
        }
        return all;
    }


    /**
     * 하루 한 번 비우기가 끝나지 않은 평가와 시나리오를 다시 비우고, 그래도 정리 기한이 지나 실행 슬롯을 쥔 줄은 격리한다. 보관 기간이 지난 실패·남긴 문항의 대화를 지운 뒤
     * 링크를 비운다. 줄과 숫자는 남는다.
     */
    @Scheduled(cron = "${assistant.quality.cleanup-cron}")
    void sweep() {
        if (!database.open()) {
            return;
        }
        recleanFinished();
        slot.isolateExpired();
        Instant before = clock.instant().minus(properties.current().linkRetention());
        for (QualityRunStatus status : List.of(QualityRunStatus.PASSED, QualityRunStatus.FAILED)) {
            for (QualityRun run : runs.findStartedBefore(QualityRunKind.EVAL, status, before)) {
                List<UUID> conversations = run.evalResult().items().stream()
                    .map(ItemResult::conversationPublicId)
                    .filter(Objects::nonNull)
                    .toList();
                if (conversations.isEmpty()) {
                    continue;
                }
                Optional<AppUser> evaluation = evaluationUsers.find(run.groupId());
                Set<UUID> removed = new HashSet<>();
                if (evaluation.isPresent()) {
                    CurrentUser user = EvaluationUserService.asCurrentUser(evaluation.get());
                    conversations.stream().filter(publicId -> deployCheckCleaner.dropConversation(user, publicId)).forEach(removed::add);
                } else {
                    removed.addAll(conversations);
                }
                evalRuns.dropLinks(run.id(), removed);
            }
            for (QualityRun run : runs.findStartedBefore(QualityRunKind.SCENARIO, status, before)) {
                Set<UUID> conversations = new HashSet<>();
                run.scenarioResult().steps().stream().map(StepResult::conversationPublicId).filter(Objects::nonNull).forEach(conversations::add);
                if (!conversations.isEmpty()) {
                    evalRuns.dropScenarioLinks(run.id(), drop(run.groupId(), conversations));
                }
            }
        }
    }


    /** 평가 사용자의 대화를 지운다. 지웠거나 평가 사용자가 없어 이미 없는 대화의 공개 식별자를 낸다. */
    private Set<UUID> drop(Long groupId, Set<UUID> conversations) {
        Optional<AppUser> evaluation = evaluationUsers.find(groupId);
        if (evaluation.isEmpty()) {
            return conversations;
        }
        CurrentUser user = EvaluationUserService.asCurrentUser(evaluation.get());
        Set<UUID> removed = new HashSet<>();
        conversations.stream().filter(publicId -> deployCheckCleaner.dropConversation(user, publicId)).forEach(removed::add);
        return removed;
    }
}

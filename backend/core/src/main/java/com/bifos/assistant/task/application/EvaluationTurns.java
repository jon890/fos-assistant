package com.bifos.assistant.task.application;

import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 평가 시나리오의 {@code task} 단계가 평가 전용 사용자의 예약 작업 하나를 예정 시각을 기다리지 않고 한 번 발화하는 진입점이다
 * (docs/features/admin/scenario-checks/design.md 의 "사람 없는 실행의 셸 알림과 조용한 시간").
 *
 * <p>작업 만들기와 발화 줄 만들기를 나눈다. 그 사이에 품질 모듈이 그 작업 번호에 넣을 시각을 등록한다. 발화 줄이 없으면 정기 시작기
 * ({@link TaskRunStarter#startQueued})가 고를 것이 없으므로, 등록이 끝나기 전에 turn 이 돌아 실제 시각으로 보낼 시각이 정해지는 일이 없다. 발화는
 * 정해 둔 발화와 같은 {@link TaskRunStarter#advanceOne} 으로 열고, 상태 읽기와 회복은 {@link BriefingSchedules#pollEvaluation} 을 쓴다.
 */
@Service
@RequiredArgsConstructor
public class EvaluationTurns {

    static final String TITLE = "평가 실행 공간 확인";

    private final TaskRepository tasks;
    private final TaskRunRepository taskRuns;
    private final TaskRunStarter starter;
    private final AppUserRepository users;
    private final PrimaryAgents primaryAgents;
    private final RoomConversations rooms;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /**
     * 평가 전용 사용자 소유의 {@code TURN} 작업 하나를 만들고 번호를 돌려준다. 발화 줄은 만들지 않는다. 예정 시각을 비워 정해 둔 발화가 고르지 않게 하고, 알림
     * 설정은 {@code NEVER} 로 두어 완료 알림 없이 셸 사용 알림만 남게 한다. 결과를 쌓을 대화는 그 사용자의 기본 대화로 미리 적는다.
     *
     * @param prompt 모델에 줄 지시. 실행기가 명령으로 돌리지 않는다
     * @throws IllegalArgumentException 평가 전용 사용자가 아니다
     */
    public Long prepareEvaluationTurn(Long userId, String prompt) {
        return transactions.execute(status -> {
            AppUser user = evaluationUser(userId);
            CurrentUser owner = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
            Agent primary = primaryAgents.of(owner)
                .orElseThrow(() -> new ApiException(ErrorCode.AGENT_NOT_FOUND, "the evaluation user has no primary assistant"));
            Conversation room = rooms.findOrCreate(owner);
            Task task = Task.create(userId, primary.id(), TITLE, Objects.requireNonNull(prompt, "prompt"), ConversationMode.SINGLE, NotifyPolicy.NEVER);
            task.presetConversation(room.id());
            task.reschedule(TriggerType.CRON, ProactiveScheduleService.cron(LocalTime.of(7, 0)), null, null);
            task.changeMissedPolicy(MissedPolicy.SKIP);
            return tasks.saveAndFlush(task).id();
        });
    }


    /**
     * 그 평가 작업의 발화 줄을 지금 시각으로 만들고 정해 둔 발화와 같은 시작으로 연다. 바쁘거나 배포 중이면 줄이 기다림으로 남아
     * {@link BriefingSchedules#pollEvaluation} 이나 다음 간격이 다시 연다.
     *
     * @return 만든 발화 줄 번호
     * @throws IllegalArgumentException 평가 전용 사용자의 보관하지 않은 {@code TURN} 작업이 아니다
     */
    public Long fireEvaluationTurn(Long taskId) {
        Instant now = clock.instant();
        Long runId = transactions.execute(status -> {
            Task task = tasks.findById(taskId).filter(found -> found.kind() == TaskKind.TURN && !found.archived())
                .orElseThrow(() -> new IllegalArgumentException("no evaluation task to fire"));
            evaluationUser(task.ownerUserId());
            return taskRuns.saveAndFlush(TaskRun.queued(task.id(), task.ownerUserId(), now, now)).id();
        });
        starter.advanceOne(runId, now);
        return runId;
    }


    /** 그 평가 작업의 남은 기다림 줄을 건너뜀으로 닫고 작업을 보관한다. 평가 사용자의 작업이 아니면 아무것도 하지 않는다. */
    public void archiveEvaluationTurn(Long taskId) {
        Instant now = clock.instant();
        transactions.executeWithoutResult(status -> tasks.findById(taskId)
            .filter(task -> task.kind() == TaskKind.TURN)
            .filter(task -> users.findById(task.ownerUserId()).filter(AppUser::evaluation).isPresent())
            .ifPresent(task -> {
                taskRuns.skipQueuedOfTask(task.id(), TaskRunStatus.QUEUED, TaskRunStatus.SKIPPED, TaskRunReason.PAUSED,
                    now.truncatedTo(ChronoUnit.MICROS));
                tasks.findByIdForUpdate(task.id()).ifPresent(locked -> locked.archive(now));
            }));
    }


    /**
     * 평가 사용자의 그 대화에 결과를 쌓도록 미리 적힌 {@code TURN} 작업 가운데 {@code [from, to)} 에 만든 작업의 발화 루트 실행 번호다. 재기동 정리가 그
     * 실행을 가리키는 알림만 지울 때 쓴다. 보관한 작업도 든다.
     *
     * @param to 끝 시각. null 이면 끝이 없다
     */
    public List<Long> turnRoots(Long userId, Long conversationId, Instant from, Instant to) {
        return transactions.execute(status -> {
            if (users.findById(userId).filter(AppUser::evaluation).isEmpty()) {
                return List.<Long>of();
            }
            return tasks.findByOwnerUserIdAndKindAndConversationId(userId, TaskKind.TURN, conversationId).stream()
                .filter(task -> task.createdAt() != null && !task.createdAt().isBefore(from) && (to == null || task.createdAt().isBefore(to)))
                .flatMap(task -> taskRuns.findByTaskIdOrderByScheduledForDescIdDesc(task.id(), Pageable.unpaged()).stream())
                .map(TaskRun::executionId)
                .filter(Objects::nonNull)
                .toList();
        });
    }


    private AppUser evaluationUser(Long userId) {
        return users.findById(userId).filter(AppUser::evaluation)
            .orElseThrow(() -> new IllegalArgumentException("only the evaluation user can fire an evaluation task"));
    }
}

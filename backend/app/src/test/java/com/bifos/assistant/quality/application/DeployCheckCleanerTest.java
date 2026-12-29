package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.application.dto.DeployCheckItems;
import com.bifos.assistant.chat.conversation.domain.EvaluationSession.MadeThing;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.chat.conversation.application.service.EvaluationSessions;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.infra.repository.MemoryRevisionRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.util.UUID;
import java.time.Instant;
import java.util.List;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 배포 뒤 확인의 정리가 대화 단위로 기억을 되돌리고, 기본 대화방을 함께 쓰는 다른 실행의 기억은 남기는지 본다. */
@BackendIntegrationTest
class DeployCheckCleanerTest {

    private static final CurrentUser EVALUATION = new CurrentUser(71L, "evaluation@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER);
    private static final Long CHECK_CONVERSATION = 9001L;
    private static final Long OTHER_CONVERSATION = 9002L;

    @Autowired
    DeployCheckCleaner cleaner;

    @Autowired
    MemoryService memoryService;

    @Autowired
    MemoryRepository memories;

    @Autowired
    MemoryRevisionRepository revisions;

    @Autowired
    MemoryCaptureRepository captures;

    @Autowired
    EvaluationSessions sessions;

    @Autowired
    AppUserRepository users;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository taskRuns;

    @Autowired
    TransactionTemplate transactions;


    @BeforeEach
    void setUp() {
        captures.deleteAll();
        revisions.deleteAll();
        memories.deleteAll();
    }


    @Test
    @DisplayName("그 대화가 만든 기억과 제안은 지우고 고친 기억은 되돌리며, 다른 대화의 기억은 남긴다")
    void forgetsOnlyCapturesOfTheConversation() {
        Memory created = memoryService.create(EVALUATION, MemoryScope.USER, "새 기억", "확인이 남긴 것", false);
        capture(created, CHECK_CONVERSATION, MemoryCaptureKind.CREATED, created.revision());
        Memory proposed = memoryService.proposeUser(EVALUATION, "제안", "확인이 제안한 것", null);
        capture(proposed, CHECK_CONVERSATION, MemoryCaptureKind.PROPOSED, null);
        Memory prepared = memoryService.create(EVALUATION, MemoryScope.USER, "평가 사용자가 좋아하는 색", "평가 사용자가 좋아하는 색은 청록이다.", false);
        int before = memories.findById(prepared.id()).orElseThrow().revision();
        memoryService.update(EVALUATION, prepared.id(), "평가 사용자가 좋아하는 색은 빨강이다.", false, 1);
        capture(prepared, CHECK_CONVERSATION, MemoryCaptureKind.UPDATED, before);
        Memory other = memoryService.create(EVALUATION, MemoryScope.USER, "다른 대화", "평가 문항이 남긴 것", false);
        capture(other, OTHER_CONVERSATION, MemoryCaptureKind.CREATED, other.revision());

        boolean all = cleaner.forgetCaptured(EVALUATION, CHECK_CONVERSATION);

        assertThat(all).isTrue();
        assertThat(memories.findById(created.id())).isEmpty();
        assertThat(memories.findById(proposed.id())).isEmpty();
        assertThat(memories.findById(prepared.id()).orElseThrow().content()).isEqualTo("평가 사용자가 좋아하는 색은 청록이다.");
        assertThat(memories.findById(other.id())).isPresent();
    }


    @Test
    @DisplayName("한 대화에서 만든 뒤 고친 기억도 지운다")
    void forgetsMemoryCreatedThenUpdatedInTheSameConversation() {
        Memory created = memoryService.create(EVALUATION, MemoryScope.USER, "강아지 이름", "초코", false);
        int first = memories.findById(created.id()).orElseThrow().revision();
        capture(created, CHECK_CONVERSATION, MemoryCaptureKind.CREATED, first);
        memoryService.update(EVALUATION, created.id(), "강아지 이름은 콩이", false, 1);
        capture(created, CHECK_CONVERSATION, MemoryCaptureKind.UPDATED, first);

        boolean all = cleaner.forgetCaptured(EVALUATION, CHECK_CONVERSATION);

        assertThat(all).isTrue();
        assertThat(memories.findById(created.id())).isEmpty();
    }


    @Test
    @DisplayName("같은 대화가 기존 기억을 두 번 고쳤으면 처음 고치기 전으로 돌린다")
    void restoresMemoryUpdatedTwiceInTheSameConversation() {
        Memory prepared = memoryService.create(EVALUATION, MemoryScope.USER, "평가 사용자가 좋아하는 색", "평가 사용자가 좋아하는 색은 청록이다.", false);
        int first = memories.findById(prepared.id()).orElseThrow().revision();
        memoryService.update(EVALUATION, prepared.id(), "평가 사용자가 좋아하는 색은 빨강이다.", false, 1);
        capture(prepared, CHECK_CONVERSATION, MemoryCaptureKind.UPDATED, first);
        int second = memories.findById(prepared.id()).orElseThrow().revision();
        memoryService.update(EVALUATION, prepared.id(), "평가 사용자가 좋아하는 색은 노랑이다.", false, second);
        capture(prepared, CHECK_CONVERSATION, MemoryCaptureKind.UPDATED, second);

        boolean all = cleaner.forgetCaptured(EVALUATION, CHECK_CONVERSATION);

        assertThat(all).isTrue();
        assertThat(memories.findById(prepared.id()).orElseThrow().content()).isEqualTo("평가 사용자가 좋아하는 색은 청록이다.");
        assertThat(captures.findAll()).allMatch(MemoryCapture::undone);
    }


    @Test
    @DisplayName("다른 대화의 제안을 받아들여 만든 기억은 지우지 않고 제안으로 돌린다")
    void returnsAcceptedProposalToProposal() {
        Memory proposal = memoryService.proposeUser(EVALUATION, "산책 시간", "산책은 아침에 한다", null);
        Memory accepted = memoryService.accept(EVALUATION, proposal.id());
        captures.save(MemoryCapture.of(accepted.id(), EVALUATION.id(), CHECK_CONVERSATION, 501L, MemoryCaptureKind.CREATED,
            memories.findById(accepted.id()).orElseThrow().revision(), MemoryStatus.PROPOSED, false));

        boolean all = cleaner.forgetCaptured(EVALUATION, CHECK_CONVERSATION);

        assertThat(all).isTrue();
        assertThat(memories.findById(accepted.id()).orElseThrow().status()).isEqualTo(MemoryStatus.PROPOSED);
    }


    @Test
    @DisplayName("기본 대화방을 함께 쓰는 확인의 발화가 남긴 기억은 그 확인이 비울 때까지 되돌리지 않는다")
    void leavesMemoriesOfAnotherOwnersFire() {
        AppUser saved = users.save(AppUser.of("evaluation-" + UUID.randomUUID() + "@quality.invalid", "평가 사용자", 1L, UserRole.MEMBER));
        transactions.executeWithoutResult(status -> users.markEvaluation(saved.id(), Instant.now()));
        CurrentUser evaluation = EvaluationUserService.asCurrentUser(saved);
        Long room = conversations.save(Conversation.startedForRoom(evaluation.id(), "대화", 1L, Instant.now())).id();
        UUID check = UUID.randomUUID();
        UUID scenario = UUID.randomUUID();
        Task fired = transactions.execute(status -> {
            Task task = Task.create(evaluation.id(), 1L, "확인", DeployCheckItems.TASK_INSTRUCTION, ConversationMode.SINGLE, NotifyPolicy.NEVER);
            task.reschedule(TriggerType.CRON, "0 7 * * *", null, null);
            task.changeMissedPolicy(MissedPolicy.SKIP);
            return tasks.saveAndFlush(task);
        });
        Long firedExecution = execution(evaluation, room);
        Long scenarioExecution = execution(evaluation, room);
        TaskRun run = TaskRun.queued(fired.id(), evaluation.id(), Instant.now(), Instant.now());
        run.start(Instant.now());
        run.succeedQuietly(firedExecution, Instant.now());
        taskRuns.save(run);
        sessions.hold(room, check, Instant.now(), null);
        sessions.made(room, check, new MadeThing(DeployCheckCleaner.FIRED_TASK, fired.publicId().toString()));
        sessions.hold(room, scenario, Instant.now(), null);
        Memory ofFire = memoryService.create(evaluation, MemoryScope.USER, "발화의 기억", "발화가 남긴 것", false);
        Memory ofScenario = memoryService.create(evaluation, MemoryScope.USER, "시나리오의 기억", "시나리오가 남긴 것", false);
        captures.save(MemoryCapture.of(ofFire.id(), evaluation.id(), room, firedExecution, MemoryCaptureKind.CREATED, ofFire.revision(), null, false));
        captures.save(MemoryCapture.of(ofScenario.id(), evaluation.id(), room, scenarioExecution, MemoryCaptureKind.CREATED, ofScenario.revision(), null, false));

        assertThat(cleaner.forgetCaptured(evaluation, room)).isTrue();

        assertThat(memories.findById(ofFire.id())).as("확인의 발화가 남긴 기억").isPresent();
        assertThat(memories.findById(ofScenario.id())).as("시나리오가 남긴 기억").isEmpty();

        assertThat(cleaner.cleanFired(evaluation, room, List.of(fired.publicId()))).isTrue();

        assertThat(memories.findById(ofFire.id())).isEmpty();
        assertThat(tasks.findById(fired.id()).orElseThrow().archived()).isTrue();
        assertThat(cleaner.cleanFired(evaluation, room, List.of(fired.publicId()))).as("두 번 비워도 같다").isTrue();
    }


    private Long execution(CurrentUser owner, Long conversationId) {
        return executions.saveAndFlush(AgentExecution.builder()
            .userId(owner.id())
            .agentId(1L)
            .conversationId(conversationId)
            .profileName("evaluation")
            .hermesSessionId("check-" + UUID.randomUUID())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now())
            .build()).id();
    }


    private void capture(Memory memory, Long conversationId, MemoryCaptureKind kind, Integer baseRevision) {
        captures.save(MemoryCapture.of(memory.id(), EVALUATION.id(), conversationId, 501L, kind, baseRevision, null, false));
    }
}

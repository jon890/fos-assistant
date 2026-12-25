package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.quality.infra.ScenarioBriefingNews;
import com.bifos.assistant.quality.application.EvalService;
import com.bifos.assistant.quality.application.dto.ScenarioRunView;
import com.bifos.assistant.quality.application.dto.StartedScenario;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.domain.AppUser;
import java.util.UUID;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.TaskFiring;
import com.bifos.assistant.task.application.dto.EvaluationBriefingRun;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 평가 전용 사용자의 아침 브리핑을 예정 시각을 기다리지 않고 한 번 발화하면, 가상 소식이 정해 둔 발화와 같은 시작과 회복을 거쳐 그 사용자의 기본 대화에 남는지 본다
 * (docs/features/admin/scenario-checks/design.md 의 PR3).
 *
 * <p>다른 사용자는 플러그인 연결과 예정 시각이 지난 브리핑을 가진 일반 사용자다. 평가 발화가 그 사용자의 발화, 대화, 알림을 바꾸지 않아야 한다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
class EvaluationBriefingTest extends EventWatchTestSupport {

    private static final String NEWS = "합성 소식: 오늘 오후 3시에 아파트 엘리베이터를 점검한다";
    private static final String ANSWER = "좋은 아침이에요. 오늘 오후 3시에 아파트 엘리베이터 점검이 있어요.";

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    TaskFiring firing;

    @Autowired
    TaskRepository tasks;

    @Autowired
    TaskRunRepository taskRuns;

    @Autowired
    ScenarioBriefingNews news;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    EvalService evals;

    private CurrentUser evaluation;
    private Agent evaluationPrimary;


    @BeforeEach
    void prepareUsers() {
        when(connector.readToolGuard(anyString())).thenReturn(true);
        primaries.make(user, agent);
        briefings.ensure(user.id()).orElseThrow();
        // 시나리오 시작은 그룹의 첫 평가 사용자를 고른다. 다른 테스트가 남긴 평가 사용자와 겹치지 않게 새 그룹에 둔다
        CurrentUser created = newUser();
        Long group = 1_000L + Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 1_000_000_000L);
        jdbc.update("UPDATE app_user SET group_id = ? WHERE id = ?", group, created.id());
        evaluation = new CurrentUser(created.id(), created.email(), created.displayName(), group, created.role());
        transactions.executeWithoutResult(status -> users.markEvaluation(evaluation.id(), clock.instant()));
        evaluationPrimary = primaries.make(evaluation, newAgent(evaluation));
    }


    @AfterEach
    void cleanRuns() {
        news.clear(evaluation.id());
        jdbc.update("DELETE FROM quality_run WHERE group_id = ?", evaluation.groupId());
        for (Long id : List.of(user.id(), evaluation.id())) {
            jdbc.update("DELETE FROM notification WHERE user_id = ?", id);
            jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", id);
        }
    }


    @Test
    @DisplayName("평가 사용자의 즉시 발화는 가상 소식을 브리핑 입력에 넣고, 사용자 메시지 없이 기본 대화에 답을 남기며 발화 줄을 성공으로 닫는다")
    void firesEvaluationBriefingIntoRoom() throws InterruptedException {
        news.prepare(evaluation.id(), List.of(NEWS));
        stub().willAnswer(command -> answer(ANSWER));

        EvaluationBriefingRun finished = fireAndSettle();

        assertThat(finished.status()).as("정해 둔 발화와 같은 시작과 회복으로 끝난다").isEqualTo(TaskRunStatus.SUCCEEDED);
        HermesRunCommand sent = stub().received().getLast();
        assertThat(sent.profileName()).as("평가 사용자의 기본 비서로 돈다").isEqualTo(evaluationPrimary.hermesProfile());
        assertThat(sent.input()).as("가상 소식이 브리핑 연결의 줄로 들어간다").contains(NEWS);
        Long room = rooms.find(evaluation.id()).orElseThrow().id();
        assertThat(finished.conversationId()).as("결과는 기본 대화에 남는다").isEqualTo(room);
        List<ChatMessage> roomMessages = messages.findByConversationIdOrderByIdAsc(room);
        assertThat(roomMessages).filteredOn(message -> message.role() == MessageRole.USER).as("사용자 메시지는 없다").isEmpty();
        assertThat(roomMessages).filteredOn(message -> message.role() == MessageRole.ASSISTANT).extracting(ChatMessage::content).containsExactly(ANSWER);
    }


    @Test
    @DisplayName("평가 발화는 다른 사용자의 발화 줄, 대화 메시지, 알림 수를 바꾸지 않고 가상 소식은 다른 사용자의 브리핑 입력에 들지 않는다")
    void leavesOtherUsersUntouched() throws InterruptedException {
        // 다른 사용자의 브리핑은 예정 시각이 지났지만 평가 발화는 정해 둔 발화를 부르지 않는다
        transactions.executeWithoutResult(status -> tasks.findFirstByOwnerUserIdAndKind(user.id(), TaskKind.BRIEFING).orElseThrow()
            .moveNext(clock.instant().minus(Duration.ofMinutes(1))));
        Map<String, Long> before = otherUserCounts();
        news.prepare(evaluation.id(), List.of(NEWS));
        stub().willAnswer(command -> answer(ANSWER));

        fireAndSettle();

        assertThat(otherUserCounts()).isEqualTo(before);
        assertThat(news.lines(user.id())).as("준비하지 않은 사용자의 가상 소식은 비어 있다").isEmpty();
        assertThat(stub().received()).extracting(HermesRunCommand::profileName).doesNotContain(agent.hermesProfile());
    }


    @Test
    @DisplayName("평가 사용자의 브리핑 줄은 예정 시각이 비어 정해 둔 발화가 고르지 않는다")
    void scheduledFiringSkipsEvaluationBriefing() throws InterruptedException {
        news.prepare(evaluation.id(), List.of(NEWS));
        stub().willAnswer(command -> answer(ANSWER));
        fireAndSettle();
        Task task = tasks.findFirstByOwnerUserIdAndKind(evaluation.id(), TaskKind.BRIEFING).orElseThrow();
        assertThat(task.nextFireAt()).isNull();
        long runs = runCount(evaluation.id());

        firing.fireDue(clock.instant().plus(Duration.ofDays(2)));

        assertThat(runCount(evaluation.id())).isEqualTo(runs);
        briefings.pauseEvaluation(evaluation.id());
        assertThat(tasks.findFirstByOwnerUserIdAndKind(evaluation.id(), TaskKind.BRIEFING).orElseThrow().state()).isEqualTo(TaskState.PAUSED);
    }


    @Test
    @DisplayName("앞 실행이 남긴 기다림 발화는 브리핑 줄을 끌 때와 다시 발화할 때 건너뜀으로 닫혀 새 가상 소식을 읽지 않고, 이미 시작된 줄은 덮어쓰지 않는다")
    void leftoverQueuedRunsAreClosed() throws InterruptedException {
        news.prepare(evaluation.id(), List.of(NEWS));
        stub().willAnswer(command -> answer(ANSWER));
        fireAndSettle();
        Task task = tasks.findFirstByOwnerUserIdAndKind(evaluation.id(), TaskKind.BRIEFING).orElseThrow();
        // 배포 중이라 열리지 못하고 남은 발화 줄이다
        TaskRun leftover = taskRuns.save(TaskRun.queued(task.id(), evaluation.id(), clock.instant().minusSeconds(30), clock.instant().minusSeconds(30)));
        // 시작 단계가 방금 연 줄이다. 끄기는 이 줄을 건너뜀으로 바꾸지 않아야 결과를 회복할 수 있다
        TaskRun opening = TaskRun.queued(task.id(), evaluation.id(), clock.instant().minusSeconds(20), clock.instant().minusSeconds(20));
        opening.useProactiveCheck(99L);
        opening.start(clock.instant().minusSeconds(20));
        TaskRun started = taskRuns.save(opening);

        briefings.pauseEvaluation(evaluation.id());

        assertThat(taskRuns.findById(leftover.id()).orElseThrow().status()).as("끌 때 닫는다").isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(taskRuns.findById(started.id()).orElseThrow())
            .as("그 사이 시작 단계가 연 줄은 덮어쓰지 않는다")
            .satisfies(run -> {
                assertThat(run.status()).isEqualTo(TaskRunStatus.RUNNING);
                assertThat(run.proactiveCheckId()).isEqualTo(99L);
            });
        jdbc.update("DELETE FROM task_run WHERE id = ?", started.id());
        TaskRun another = taskRuns.save(TaskRun.queued(task.id(), evaluation.id(), clock.instant().minusSeconds(10), clock.instant().minusSeconds(10)));
        int sent = stub().received().size();
        clock.set(clock.instant().plusSeconds(60));

        EvaluationBriefingRun next = fireAndSettle();

        assertThat(taskRuns.findById(another.id()).orElseThrow().status()).as("다시 발화하기 전에 닫는다").isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(next.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(stub().received()).as("새 발화 하나만 Hermes 를 부른다").hasSize(sent + 1);
    }


    @Test
    @DisplayName("평가 전용 사용자가 아니면 즉시 발화를 거절하고 발화 줄을 만들지 않으며, 끄기도 그 사용자의 브리핑을 건드리지 않는다")
    void rejectsOrdinaryUser() {
        long runs = runCount(user.id());

        assertThatThrownBy(() -> briefings.fireEvaluationNow(user.id())).isInstanceOf(IllegalArgumentException.class);
        briefings.pauseEvaluation(user.id());

        assertThat(runCount(user.id())).isEqualTo(runs);
        assertThat(tasks.findFirstByOwnerUserIdAndKind(user.id(), TaskKind.BRIEFING).orElseThrow().state()).isEqualTo(TaskState.ACTIVE);
    }


    @Test
    @DisplayName("관리자가 아침 브리핑 시나리오를 시작하면 사용자 메시지 없이 기본 대화에 가상 소식을 전한 답이 남아 통과하고, 평가 사용자의 브리핑 줄은 꺼진다")
    void morningBriefingScenarioPasses() throws InterruptedException {
        AppUser admin = users.save(AppUser.of("admin-" + UUID.randomUUID().toString().substring(0, 8) + "@example.com", "관리자", evaluation.groupId(),
            UserRole.ADMIN));
        CurrentUser adminUser = new CurrentUser(admin.id(), admin.email(), admin.displayName(), admin.groupId(), admin.role());
        // 브리핑에는 소식을 전하는 답을, 뜻 판정에는 일치를 답한다
        stub().willAnswer(command -> answer(command.input().startsWith("[시나리오 의미 판정]")
            ? "{\"conditions\": [{\"condition\": \"점검 소식\", \"reason\": \"점검 소식을 전한다\", \"met\": true}]}"
            : "좋은 아침이에요. 오늘 오후 3시부터 아파트 엘리베이터 점검이 있어요."));
        try {
            StartedScenario started = evals.startScenario(adminUser, "morning-briefing");
            awaitIdle();

            ScenarioRunView run = evals.scenarioRun(adminUser, started.run().publicId());
            assertThat(run.status()).isEqualTo("PASSED");
            assertThat(run.modelCallsComplete()).as("평가 session 밖에서 돈 브리핑 호출은 세지 못해 집계를 마쳤다고 하지 않는다").isNotEqualTo(Boolean.TRUE);
            assertThat(run.steps()).singleElement().satisfies(step -> {
                assertThat(step.action()).isEqualTo("brief");
                assertThat(step.observed()).containsExactly("run=SUCCEEDED", "userMessages=0", "meaning=일치", "meaningReason=점검 소식을 전한다");
            });
            assertThat(stub().received()).extracting(HermesRunCommand::input)
                .as("브리핑 입력에 정의의 가상 소식이 들어간다")
                .anyMatch(input -> input.contains("오늘 오후 3시부터 5시까지 아파트 엘리베이터를 점검한다"));
            assertThat(tasks.findFirstByOwnerUserIdAndKind(evaluation.id(), TaskKind.BRIEFING).orElseThrow().state()).isEqualTo(TaskState.PAUSED);
            assertThat(news.lines(evaluation.id())).isEmpty();
        } finally {
            jdbc.update("DELETE FROM app_user WHERE id = ?", admin.id());
        }
    }


    /** 즉시 발화하고, 백그라운드 실행이 끝난 뒤 회복까지 불러 끝난 상태를 돌려준다. */
    private EvaluationBriefingRun fireAndSettle() throws InterruptedException {
        Long runId = briefings.fireEvaluationNow(evaluation.id());
        awaitIdle();
        EvaluationBriefingRun polled = briefings.pollEvaluation(runId).orElseThrow();
        for (int attempt = 0; attempt < 5 && !polled.ended(); attempt++) {
            awaitIdle();
            polled = briefings.pollEvaluation(runId).orElseThrow();
        }
        return polled;
    }


    private Map<String, Long> otherUserCounts() {
        return Map.of(
            "task_run", runCount(user.id()),
            "chat_message", count("SELECT COUNT(*) FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE user_id = ?)"),
            "notification", count("SELECT COUNT(*) FROM notification WHERE user_id = ?"));
    }


    private long runCount(Long userId) {
        Long value = jdbc.queryForObject("SELECT COUNT(*) FROM task_run WHERE owner_user_id = ?", Long.class, userId);
        return value == null ? 0 : value;
    }
}

package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.TaskRunStarter;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.NotifyPolicy;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.TaskRepository;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.DelegationWakeEnabled;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.usage.execution.application.ExecutionDeliveryWriter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;

/**
 * 같은 날 아침 브리핑 뒤 기본 대화에서 도는 예약 작업이 브리핑 형식을 받지 않는지 본다(2026-12-06 운영 사례: 예약 작업의 답이 브리핑 카드를 다시 썼다).
 *
 * <p>예약 작업은 두 길로 돈다. 지시를 기본 비서의 대화 turn 으로 돌리는 길과, 「/에이전트 이름 · 스킬」 지시를 대화 turn 없이 그 에이전트에 맡기고 결과를
 * 기본 대화의 자동 turn 이 전하는 길이다. 둘 다 그 turn 의 지시와 입력에 브리핑 지시와 「앞 답을 다시 쓴다」 규칙이 없어야 한다. 위임 결과 깨우기를 켜고
 * 띄운다. 모든 데이터는 합성이다.
 */
@BackendIntegrationTest
@DelegationWakeEnabled
@LongProactiveCheckTimeouts
class BriefingThenScheduledTest extends EventWatchTestSupport {

    /** Asia/Seoul 2026-11-03 07:00 이다. */
    private static final Instant SEVEN = Instant.parse("2026-11-02T22:00:00Z");
    /** 같은 날 07:30 이다. */
    private static final Instant HALF_PAST = SEVEN.plusSeconds(1_800);
    private static final String BRIEFING = """
        좋은 아침이에요.
        <result title="12월 6일 아침 브리핑">
        <item emoji="📅" note="10시 회의 전에 자료를 봐야 해요">팀 회의</item>
        </result>""";
    /** 브리핑 실행의 지시에만 있어야 하는 글이다. */
    private static final String BRIEFING_RULE = "Control Plane 이 연 아침 브리핑이다";
    private static final String TASK_ANSWER = "이번 주 공고 셋을 골랐어요.";

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    TaskRunStarter starter;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    TaskRepository tasks;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    ExecutionDeliveryWriter executionMarks;

    @Autowired
    ApplicationEventPublisher publisher;

    private Agent primary;
    private Task briefing;


    @BeforeEach
    void prepareBriefing() {
        primary = primaries.make(user, newAgent(user));
        when(connector.readToolGuard(anyString())).thenReturn(true);
        briefing = briefings.ensure(user.id()).orElseThrow();
    }


    @AfterEach
    void cleanRuns() {
        jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", user.id());
        jdbc.update("DELETE FROM task WHERE owner_user_id = ?", user.id());
    }


    @Test
    @DisplayName("브리핑 뒤 기본 대화에서 도는 예약 turn 의 지시와 입력에는 브리핑 지시가 없고 그 작업의 결과만 쓰라는 지시가 있다")
    void scheduledTurnAfterBriefingGetsNoBriefingFormat() throws InterruptedException {
        stub().willAnswer(command -> answer(BRIEFING));
        fire(briefing, SEVEN);
        HermesRunCommand briefingRun = stub().received().getLast();
        assertThat(briefingRun.instructions()).as("브리핑 실행의 지시").contains(BRIEFING_RULE);

        Task task = scheduledTask("이번 주 채용 공고를 골라 줘");
        stub().willAnswer(command -> answer(TASK_ANSWER));
        TaskRun finished = fire(task, HALF_PAST);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        HermesRunCommand scheduled = stub().received().getLast();
        assertThat(scheduled.instructions())
            .as("예약 turn 의 지시")
            .contains(TurnIntent.SCHEDULED_INSTRUCTION)
            .doesNotContain(BRIEFING_RULE, "과 아침 브리핑은 결론 문장 뒤에", TurnIntent.FULL_ANSWER_RULE);
        assertThat(scheduled.input()).as("예약 turn 의 입력").contains("이번 주 채용 공고를 골라 줘").doesNotContain("아침 브리핑을 시작한다");
        assertThat(assistantAnswers()).containsExactly(BRIEFING, TASK_ANSWER);
    }


    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    @DisplayName("예약 작업이 맡긴 결과 보고는 브리핑을 되풀이하지 않고, 루트가 먼저 끝났어도 셸 횟수와 기록 링크를 보여 준다")
    void scheduledDelegationReportShowsShellUse(boolean skillTask) throws InterruptedException {
        stub().willAnswer(command -> answer(BRIEFING));
        fire(briefing, SEVEN);
        Conversation room = rooms.find(user.id()).orElseThrow();
        int before = stub().received().size();

        // 스킬 예약은 부모 없는 위임 실행이 결과를 낸다. 일반 예약은 대화 turn 이 먼저 끝난 뒤 자식 실행이 결과를 낸다.
        clock.set(HALF_PAST);
        AgentExecution delegated = executions.save(AgentExecution.builder()
            .userId(user.id())
            .conversationId(room.id())
            .agentId(agent.id())
            .delegationKey(skillTask ? UUID.randomUUID().toString() : null)
            .profileName(agent.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(HALF_PAST, HALF_PAST.plusSeconds(skillTask ? 60 : 5))
            .build());
        Task task = scheduledTask(skillTask ? "/커리어 · position-recommender 이번 주 공고" : "이번 주 공고를 맡겨 줘");
        TaskRun run = TaskRun.queued(task.id(), user.id(), HALF_PAST, HALF_PAST);
        run.useConversation(room.id());
        run.start(HALF_PAST);
        run.succeed(delegated.id(), delegated.finishedAt());
        runs.save(run);
        AgentExecution child = executions.save(AgentExecution.builder()
            .userId(user.id())
            .conversationId(room.id())
            .agentId(agent.id())
            .parentExecutionId(delegated.id())
            .rootExecutionId(delegated.id())
            .delegationKey(skillTask ? null : UUID.randomUUID().toString())
            .profileName(agent.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .timing(HALF_PAST, HALF_PAST.plusSeconds(30))
            .build());
        executionEvents.save(ExecutionEvent.builder()
            .executionId(child.id())
            .sequence(1)
            .eventType(ExecutionEventType.TOOL_STARTED)
            .toolName("terminal")
            .occurredAt(HALF_PAST.plusSeconds(15))
            .build());
        AgentExecution result = skillTask ? delegated : child;
        result.recordOutput("합성 공고 셋");
        executions.save(result);
        executionMarks.markUnattended(delegated.id());
        stub().willAnswer(command -> answer(TASK_ANSWER));

        publisher.publishEvent(new DelegationFinished(room.id(), result.id()));
        awaitIdle();

        List<HermesRunCommand> sent = stub().received();
        assertThat(sent).as("결과를 전한 자동 turn 하나").hasSize(before + 1);
        HermesRunCommand delivery = sent.getLast();
        assertThat(delivery.profileName()).as("기본 비서가 전한다").isEqualTo(primary.hermesProfile());
        assertThat(delivery.instructions())
            .as("결과를 전하는 자동 turn 의 지시")
            .contains(TurnIntent.UNATTENDED_RESULTS_INSTRUCTION)
            .doesNotContain(TurnIntent.FULL_ANSWER_RULE, BRIEFING_RULE, "과 아침 브리핑은 결론 문장 뒤에");
        assertThat(delivery.input()).contains("합성 공고 셋").doesNotContain("아침 브리핑을 시작한다");
        assertThat(assistantAnswers()).containsExactly(
            BRIEFING, TASK_ANSWER + "\n\n셸 명령 1개를 실행했어요 ([실행 기록](/executions/" + delegated.id() + "))");
    }


    private List<String> assistantAnswers() {
        return messages.findByConversationIdOrderByIdAsc(rooms.find(user.id()).orElseThrow().id()).stream()
            .filter(message -> message.role() == MessageRole.ASSISTANT)
            .map(ChatMessage::content)
            .toList();
    }


    /** 기본 비서가 기본 대화에서 도는 보통 예약 작업이다. */
    private Task scheduledTask(String instruction) {
        Task task = Task.create(user.id(), primary.id(), "커리어 공고 추천", instruction, ConversationMode.SINGLE, NotifyPolicy.NEVER);
        task.reschedule(TriggerType.CRON, "30 7 * * *", null, HALF_PAST);
        task.changeMissedPolicy(MissedPolicy.SKIP);
        return tasks.save(task);
    }


    /** 그 시각에 발화 줄 하나를 열고 끝난 결과를 발화 줄에 회복할 때까지 돌린다. */
    private TaskRun fire(Task task, Instant at) throws InterruptedException {
        clock.set(at);
        TaskRun run = runs.save(TaskRun.queued(task.id(), user.id(), at, at));
        starter.startQueued(at);
        awaitIdle();
        starter.startQueued(at.plusSeconds(1));
        return runs.findById(run.id()).orElseThrow();
    }
}

package com.bifos.assistant.task;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.task.domain.type.InstructionSource;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.crypto.application.DataKeyService;
import com.bifos.assistant.followup.application.FollowUpAgentRequests;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.FollowUpStarts;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.ScheduleInput;
import com.bifos.assistant.task.application.dto.TaskInput;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.PendingQueueFixtures;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 할 일 여럿의 시작 글이 대기 줄에서 한 메시지로 합쳐져도 실행 입력에서 할 일마다 자기 글을 구별하는지 본다(docs/features/proactive/attention/flow.md). 대기 줄과
 * turn 은 실제로 돌고 Hermes 만 대역이다.
 */
@BackendIntegrationTest
class MergedStartTextTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TurnCancellation turns;

    @Autowired
    PendingMessageService pending;

    @Autowired
    PendingMessageStore pendingRows;

    @Autowired
    FollowUpService followUps;

    @Autowired
    FollowUpAgentRequests agentRequests;

    @Autowired
    FollowUpStarts starts;

    @Autowired
    TaskService tasks;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    DataKeyService dataKeys;

    @Autowired
    TestClock clock;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;


    @BeforeEach
    void setUp() {
        clock.set(Instant.now());
        PendingQueueFixtures.clearAll(jdbc);
        stub().reset();
        stub().willReturn(HermesRunResult.of("run", "session", "completed", "답", "model", "provider", TokenUsage.empty()));
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = primaries.make(owner, fixture.agent(owner, "비서"));
        room = fixture.room(owner, agent, Instant.now().minus(Duration.ofDays(30)));
    }


    @AfterEach
    void tearDown() throws InterruptedException {
        awaitIdle();
        PendingQueueFixtures.clearAll(jdbc);
        jdbc.update("DELETE FROM decision_feedback_event WHERE user_id = ?", owner.id());
        jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE user_id = ?)", owner.id());
        jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", owner.id());
        jdbc.update("DELETE FROM task WHERE owner_user_id = ?", owner.id());
        jdbc.update("DELETE FROM agent_memory_collection WHERE agent_id IN (SELECT id FROM agent WHERE owner_user_id = ?)", owner.id());
        fixture.cleanup();
        dataKeys.forgetCachedKeys();
    }


    @Test
    @DisplayName("답을 기다리는 동안 시작한 할 일 둘과 직접 쓴 글이 한 메시지로 합쳐져도 입력에 할 일마다 key 와 자기 글이 짝지어 있다")
    void inputPairsEachFollowUpWithItsText() throws InterruptedException {
        UUID books = startable("책 반납", "도서관 책을 연장해 줘");
        UUID plants = startable("화분", "화분 물 주기를 정리해 줘");
        PendingQueueFixtures.queue(pendingRows, room.id(), "직접 쓴 글", true, Instant.now());
        assertThat(starts.start(owner, books, false).started()).isTrue();
        assertThat(starts.start(owner, plants, false).started()).isTrue();

        pending.release(owner, room.id());
        awaitUntil(() -> !stub().received().isEmpty());
        awaitIdle();

        List<ChatMessage> sent = messages.findByConversationIdOrderByIdAsc(room.id()).stream()
            .filter(message -> message.role() == MessageRole.USER).toList();
        assertThat(sent).singleElement().extracting(ChatMessage::content)
            .isEqualTo("직접 쓴 글\n\n도서관 책을 연장해 줘\n\n화분 물 주기를 정리해 줘");
        assertThat(stub().received().getFirst().input()).contains("[할 일에서 시작한 일]",
            "follow-up:" + books + " 보낸 글: \"도서관 책을 연장해 줘\"\n",
            "follow-up:" + plants + " 보낸 글: \"화분 물 주기를 정리해 줘\"\n");
    }


    /** 끝난 예약 발화가 남긴, 그 시작 글이 붙은 챙기는 할 일이다. */
    private UUID startable(String title, String startText) {
        Task task = tasks.createWithStartText(owner, new TaskInput(title + " 알림", "때가 되면 할 일을 남긴다",
            new ScheduleInput(TriggerType.CRON, "0 9 1 * *", null, null), null, null, null, null), startText, InstructionSource.ASSISTANT).task();
        AgentExecution run = fixture.root(owner, agent, room, Instant.now(), null, ExecutionStatus.RUNNING);
        fixture.unattended(run);
        TaskRun row = runs.save(TaskRun.queued(task.id(), owner.id(), Instant.now().minusSeconds(60), Instant.now()));
        jdbc.update("UPDATE task_run SET status = 'RUNNING', execution_id = ?, conversation_id = ? WHERE id = ?", run.id(), room.id(), row.id());
        agentRequests.openNow(owner, room.id(), run.id(), title, null, false);
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", run.id());
        jdbc.update("UPDATE task_run SET status = 'SUCCEEDED' WHERE execution_id = ?", run.id());
        return followUps.list(owner).stream().filter(found -> title.equals(found.title())).findFirst().orElseThrow().publicId();
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    private void awaitIdle() throws InterruptedException {
        awaitUntil(() -> !turns.markOf(room.id()).running());
        backgroundTasks.awaitIdle(WAIT_LIMIT);
    }


    private static void awaitUntil(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("기다리는 시간의 상한").isLessThan(deadline);
            Thread.sleep(10);
        }
    }
}

package com.bifos.assistant.connector.handoff;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.FinishedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.FinishedTaskCard;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 완료한 일이 읽는 카드(docs/features/chat/todo-screen/design.md 의 「줄이 되는 것과 되지 않는 것(PR1)」). 상태는 대화의 카드 응답과 같은 계산이다.
 */
@BackendIntegrationTest
class FinishedTaskCardsTest {
    private static final Instant NOW = Instant.parse("2026-12-04T03:00:00Z");
    private static final Instant FROM = Instant.parse("2026-11-27T15:00:00Z");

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
    DelegatedSubtaskRepository subtasks;

    @Autowired
    TestClock clock;

    @Autowired
    FinishedTaskCards finished;

    @Autowired
    DelegatedTaskCards cards;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = fixture.agent(owner, "쇼핑 도우미");
        room = fixture.room(owner, agent, FROM.minusSeconds(86400));
    }


    @AfterEach
    void tearDown() {
        fixture.cleanup();
    }


    @Test
    @DisplayName("끝난 맡긴 일 카드는 묶인 실행과 카드 안 승인을 갖고, 끝난 시각은 그 가운데 가장 늦은 승인 실행 시각이며 상태는 대화 카드와 같다")
    void finishedDelegationCard() {
        Instant start = FROM.plusSeconds(3600);
        AgentExecution answer = fixture.root(owner, agent, room, start, start.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        AgentExecution delegated = fixture.delegation(answer, agent, start.plusSeconds(1), start.plusSeconds(60), ExecutionStatus.SUCCEEDED);
        UUID approval = fixture.action(delegated, "gmail", "send_mail", "WRITE", "SUCCEEDED", start.plusSeconds(70), start.plusSeconds(90));

        FinishedTaskCard card = byKey().get("task:" + delegated.id());

        assertThat(card.state()).isEqualTo(TaskCardState.SUCCEEDED);
        assertThat(card.finishedAt()).isEqualTo(start.plusSeconds(90));
        assertThat(card.anchorExecutionId()).isEqualTo(delegated.id());
        assertThat(card.answerExecutionId()).isEqualTo(answer.id());
        assertThat(card.executionIds()).contains(delegated.id());
        assertThat(card.actionIds()).containsExactly(approval);
        assertThat(conversationCard(delegated.id()).state()).isEqualTo(card.state());
    }


    @Test
    @DisplayName("위임 없이 루트 turn 이 넘기기만 열었다가 다 했어요로 닫은 카드도 있고, 이어 간 turn 이 그 카드에 묶인다")
    void rootHandoffCardWithContinuation() {
        Instant start = FROM.plusSeconds(7200);
        AgentExecution turn = fixture.root(owner, agent, room, start, start.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        fixture.handoff(turn, start.plusSeconds(4), start.plusSeconds(100), "DONE");
        AgentExecution continued = fixture.root(owner, agent, room, start.plusSeconds(110), start.plusSeconds(130),
            ExecutionStatus.SUCCEEDED);

        FinishedTaskCard card = byKey().get("task:" + turn.id());

        assertThat(card).isNotNull();
        assertThat(card.anchorExecutionId()).isEqualTo(turn.id());
        assertThat(card.executionIds()).contains(turn.id(), continued.id());
        assertThat(card.finishedAt()).isEqualTo(start.plusSeconds(130));
    }


    @Test
    @DisplayName("실행 중인 카드는 끝난 시각 없이 목록에 있고, 실패 카드는 실행의 오류 코드를 갖는다")
    void runningAndFailedCards() {
        Instant start = FROM.plusSeconds(10_000);
        AgentExecution answer = fixture.root(owner, agent, room, start, start.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        AgentExecution running = fixture.delegation(answer, agent, start.plusSeconds(1), null, ExecutionStatus.RUNNING);
        AgentExecution failed = fixture.delegation(answer, agent, start.plusSeconds(2), start.plusSeconds(60), ExecutionStatus.SUCCEEDED);
        fixture.failWith(failed, "HERMES_TIMEOUT");

        Map<String, FinishedTaskCard> found = byKey();

        assertThat(found.get("task:" + running.id()).finishedAt()).isNull();
        assertThat(found.get("task:" + running.id()).state()).isEqualTo(TaskCardState.RUNNING);
        assertThat(found.get("task:" + failed.id()).state()).isEqualTo(TaskCardState.FAILED);
        assertThat(found.get("task:" + failed.id()).errorCode()).isEqualTo("HERMES_TIMEOUT");
    }


    @Test
    @DisplayName("그만둔 일 카드는 work 열쇠이고 일을 그만둔 시각에 끝났으며 하위 작업 실행이 묶인다")
    void stoppedWorkCard() {
        Instant start = FROM.plusSeconds(20_000);
        AgentExecution answer = fixture.root(owner, agent, room, start, start.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        DelegatedSubtask line = subtasks.save(DelegatedSubtask.waiting(null, 0, "finished-" + UUID.randomUUID(), owner.id(), room.id(),
            answer.id(), null, agent.id(), "검색", "검색해 줘", List.of(), "fos-" + UUID.randomUUID(), null, start));
        jdbc.update("UPDATE delegated_subtask SET work_id = id, status = 'STOPPED', work_stopped_at = ? WHERE id = ?",
            Timestamp.from(start.plusSeconds(200)), line.id());
        AgentExecution run = fixture.delegation(answer, agent, start.plusSeconds(10), start.plusSeconds(150), ExecutionStatus.CANCELLED);
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", line.id(), run.id());

        FinishedTaskCard card = byKey().get("work:" + line.id());

        assertThat(card.state()).isEqualTo(TaskCardState.STOPPED);
        assertThat(card.finishedAt()).isEqualTo(start.plusSeconds(200));
        assertThat(card.executionIds()).containsExactly(run.id());
        assertThat(card.anchorExecutionId()).isEqualTo(run.id());
    }


    @Test
    @DisplayName("실행이 끝난 뒤 승인만 기다리던 카드를 그만두면 그만두기가 거절한 시각에 끝난 것이다")
    void stoppedWhileWaitingApproval() {
        Instant start = FROM.plusSeconds(30_000);
        AgentExecution answer = fixture.root(owner, agent, room, start, start.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        AgentExecution delegated = fixture.delegation(answer, agent, start.plusSeconds(1), start.plusSeconds(60), ExecutionStatus.SUCCEEDED);
        UUID approval = fixture.action(delegated, "gmail", "send_mail", "WRITE", "REJECTED", start.plusSeconds(5000), null);
        jdbc.update("UPDATE connector_action SET error_code = 'task_stopped' WHERE public_id = ?", FinishedWorkFixture.bytes(approval));

        FinishedTaskCard card = byKey().get("task:" + delegated.id());

        assertThat(card.state()).isEqualTo(TaskCardState.STOPPED);
        assertThat(card.finishedAt()).isEqualTo(start.plusSeconds(5000));
    }


    @Test
    @DisplayName("하위 작업 실행 없이 실행 전에 그만둔 일은 일을 맡긴 실행으로 사람이 있는 일인지 본다")
    void workStoppedBeforeRunUsesOrigin() {
        Instant start = FROM.plusSeconds(40_000);
        AgentExecution answer = fixture.root(owner, agent, room, start, start.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        DelegatedSubtask line = subtasks.save(DelegatedSubtask.waiting(null, 0, "finished-" + UUID.randomUUID(), owner.id(), room.id(),
            answer.id(), null, agent.id(), "검색", "검색해 줘", List.of(), "fos-" + UUID.randomUUID(), null, start));
        jdbc.update("UPDATE delegated_subtask SET work_id = id, status = 'STOPPED', work_stopped_at = ? WHERE id = ?",
            Timestamp.from(start.plusSeconds(90)), line.id());

        FinishedTaskCard card = byKey().get("work:" + line.id());

        assertThat(card.executionIds()).isEmpty();
        assertThat(card.anchorExecutionId()).isEqualTo(answer.id());
        assertThat(card.finishedAt()).isEqualTo(start.plusSeconds(90));
    }


    @Test
    @DisplayName("점검 대화의 카드, 남의 카드, 후보 기간 앞에 시작한 일만 있는 대화의 카드는 없다")
    void skipsCheckForeignAndOld() {
        Conversation check = fixture.checkRun(owner, agent, FROM);
        AgentExecution checkAnswer = fixture.root(owner, agent, check, FROM.plusSeconds(10), FROM.plusSeconds(11), ExecutionStatus.SUCCEEDED);
        fixture.delegation(checkAnswer, agent, FROM.plusSeconds(12), FROM.plusSeconds(80), ExecutionStatus.SUCCEEDED);
        Conversation old = fixture.archive(owner, agent, FROM.minusSeconds(30L * 86400));
        Instant longAgo = FROM.minusSeconds(8L * 86400);
        AgentExecution oldAnswer = fixture.root(owner, agent, old, longAgo, longAgo.plusSeconds(1), ExecutionStatus.SUCCEEDED);
        fixture.delegation(oldAnswer, agent, longAgo.plusSeconds(2), longAgo.plusSeconds(80), ExecutionStatus.SUCCEEDED);
        CurrentUser stranger = fixture.user();
        Agent strangerAgent = fixture.agent(stranger, "남의 비서");
        Conversation foreign = fixture.room(stranger, strangerAgent, FROM);
        AgentExecution foreignAnswer = fixture.root(stranger, strangerAgent, foreign, FROM.plusSeconds(10), FROM.plusSeconds(11),
            ExecutionStatus.SUCCEEDED);
        fixture.delegation(foreignAnswer, strangerAgent, FROM.plusSeconds(12), FROM.plusSeconds(80), ExecutionStatus.SUCCEEDED);

        assertThat(finished.between(owner, FROM, NOW, List.of(foreign.id()))).isEmpty();
    }


    private Map<String, FinishedTaskCard> byKey() {
        return finished.between(owner, FROM, NOW, List.of()).stream().collect(Collectors.toMap(FinishedTaskCard::key, Function.identity()));
    }


    private TaskCardView conversationCard(Long taskId) {
        return cards.cards(owner, room.id()).cards().stream().filter(card -> taskId.equals(card.taskId())).findFirst().orElseThrow();
    }
}

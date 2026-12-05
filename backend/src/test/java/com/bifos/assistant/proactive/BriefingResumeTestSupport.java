package com.bifos.assistant.proactive;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.TaskRunStarter;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 아침 브리핑이 어제 멈춘 일을 짚는 검사의 틀이다(resume-yesterday 스펙). 기본 비서와 브리핑 줄을 두고, 멈춘 일을 각 경로가 남기는 모양으로 직접 넣는다.
 * 대역 Hermes 가 답한다.
 */
abstract class BriefingResumeTestSupport extends EventWatchTestSupport {

    /** Asia/Seoul 2026-11-03 07:00 이다. */
    static final Instant SEVEN = Instant.parse("2026-11-02T22:00:00Z");
    static final String STORE = "가게를 골라 주세요.\n<ask>\n<question header=\"가게\">어디서 살까요?</question>\n"
        + "<option>마트</option>\n<option>시장</option>\n</ask>";

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    TaskRunStarter starter;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agentRows;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    Agent primary;
    Task task;
    FinishedWorkFixture fixture;


    @BeforeEach
    void prepareBriefing() {
        primary = primaries.make(user, newAgent(user));
        when(connector.readToolGuard(anyString())).thenReturn(true);
        task = briefings.ensure(user.id()).orElseThrow();
        fixture = new FinishedWorkFixture(jdbc, users, agentRows, conversations, executions, messages);
    }


    @AfterEach
    void cleanStops() {
        jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", user.id());
        jdbc.update("DELETE FROM connector_action WHERE user_id = ?", user.id());
    }


    /** 그 시각에 지난 대화에서 로그인 넘기기로 멈춘 일이다. 이름 후보는 내 질문의 첫 줄이다. */
    UUID loginStop(String question, Instant at) {
        return fixture.handoff(turn(question, at), at, null, null);
    }


    /** 그 시각에 플러그인 판정 줄을 남기고 답하지 않은 선택 카드로 끝난 답이다. */
    ChatMessage askStop(String question, Instant at) {
        AgentExecution turn = turn(question, at);
        fixture.action(turn, "gmail", "search_mail", "READ", "SUCCEEDED", at.plusSeconds(1), null);
        return messages.save(ChatMessage.fromAssistant(turn.conversationId(), STORE, turn.id(), at.plusSeconds(4)));
    }


    /** 그 시각에 발화 줄 하나를 열고 끝난 결과를 발화 줄에 회복할 때까지 돌린다. */
    TaskRun fire(Instant at) throws InterruptedException {
        clock.set(at);
        TaskRun run = runs.save(TaskRun.queued(task.id(), user.id(), at, at));
        starter.startQueued(at);
        awaitIdle();
        starter.startQueued(at.plusSeconds(1));
        return runs.findById(run.id()).orElseThrow();
    }


    void answerWith(String output) {
        stub().willAnswer(command -> answer(output));
    }


    private AgentExecution turn(String question, Instant at) {
        Conversation archive = fixture.archive(user, primary, at.minusSeconds(60));
        AgentExecution run = fixture.root(user, primary, archive, at, at.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        ChatMessage message = messages.save(ChatMessage.fromUser(archive.id(), user.id(), question, at));
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", message.id(), run.id());
        return executions.findById(run.id()).orElseThrow();
    }
}

package com.bifos.assistant.worklog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.worklog.application.WorkLogReads;
import com.bifos.assistant.worklog.application.dto.SettledWorkLog;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 완료한 일이 읽는 결과가 찬 작업 기록(ADR-20261203 / work-log 의 보는 곳 개정). */
@BackendIntegrationTest
class WorkLogReadsTest {
    private static final Instant FROM = Instant.parse("2026-11-27T15:00:00Z");
    /** 범위 끝 순간이다. 이 순간에 결과가 찬 줄은 들지 않는다. */
    private static final Instant TO = FROM.plusSeconds(7 * 86400);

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
    TestClock clock;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;


    @BeforeEach
    void setUp() {
        clock.set(Instant.parse("2026-12-04T03:00:00Z"));
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = fixture.agent(owner, "비서");
        room = fixture.room(owner, agent, FROM.minusSeconds(86400));
    }


    @AfterEach
    void tearDown() {
        fixture.cleanup();
    }


    private AgentExecution run(Instant at) {
        return fixture.root(owner, agent, room, at, at.plusSeconds(10), ExecutionStatus.SUCCEEDED);
    }


    @Autowired
    WorkLogReads reads;


    @Test
    @DisplayName("결과가 범위 안에 찬 쓰기, 보내기, 화면 조작만 나오고 셸, 비밀값, 확인 중, 범위 앞, 범위 끝 순간, 남의 줄은 빠진다")
    void onlySettledWrites() {
        AgentExecution execution = run(FROM.plusSeconds(10));
        fixture.workLog(execution, room.publicId(), "WRITE", "w1", "Notion 에 쓰기를 했다", "DONE", FROM.plusSeconds(20));
        fixture.workLog(execution, room.publicId(), "SEND", "w2", "Gmail 에서 메일 보내기를 했다", "FAILED", FROM.plusSeconds(30));
        fixture.workLog(execution, room.publicId(), "BROWSER", "w3", "화면을 눌렀다", "UNKNOWN", FROM.plusSeconds(40));
        fixture.workLog(execution, room.publicId(), "SHELL", "w4", "셸", "DONE", FROM.plusSeconds(50));
        fixture.workLog(execution, room.publicId(), "SECRET", "w5", "비밀값", "DONE", FROM.plusSeconds(60));
        fixture.workLog(execution, room.publicId(), "WRITE", "w6", "확인 중", null, null);
        fixture.workLog(execution, room.publicId(), "WRITE", "w7", "범위 앞", "DONE", FROM.minusMillis(1));
        CurrentUser stranger = fixture.user();
        Agent strangerAgent = fixture.agent(stranger, "남의 비서");
        AgentExecution foreign = fixture.root(stranger, strangerAgent, fixture.room(stranger, strangerAgent, FROM), FROM.plusSeconds(5),
            FROM.plusSeconds(6), ExecutionStatus.SUCCEEDED);
        fixture.workLog(foreign, null, "WRITE", "w8", "남의 쓰기", "DONE", FROM.plusSeconds(20));
        fixture.workLog(execution, room.publicId(), "WRITE", "w9", "범위 끝에 찬 쓰기", "DONE", TO);

        assertThat(reads.settledWrites(owner.id(), FROM, TO))
            .extracting(SettledWorkLog::summary, SettledWorkLog::kind, SettledWorkLog::result, SettledWorkLog::executionId,
                SettledWorkLog::conversationPublicId)
            .containsExactly(
                tuple("Notion 에 쓰기를 했다", WorkLogKind.WRITE, WorkLogResult.DONE, execution.id(), room.publicId()),
                tuple("Gmail 에서 메일 보내기를 했다", WorkLogKind.SEND, WorkLogResult.FAILED, execution.id(), room.publicId()),
                tuple("화면을 눌렀다", WorkLogKind.BROWSER, WorkLogResult.UNKNOWN, execution.id(), room.publicId()));
    }


    @Test
    @DisplayName("실행 번호로 세는 쓰기는 그 실행들의 쓰기, 보내기, 화면 조작 줄을 결과와 상관없이 세고 셸, 비밀값, 다른 실행의 줄은 빼고 센다")
    void countsWritesOfExecutions() {
        AgentExecution first = run(FROM.plusSeconds(10));
        AgentExecution second = run(FROM.plusSeconds(20));
        AgentExecution other = run(FROM.plusSeconds(30));
        fixture.workLog(first, room.publicId(), "WRITE", "c1", "쓰기", "DONE", FROM.plusSeconds(11));
        fixture.workLog(first, room.publicId(), "SHELL", "c2", "셸", "DONE", FROM.plusSeconds(12));
        fixture.workLog(first, room.publicId(), "SECRET", "c3", "비밀값", "DONE", FROM.plusSeconds(13));
        fixture.workLog(second, room.publicId(), "SEND", "c4", "확인 중인 보내기", null, null);
        fixture.workLog(other, room.publicId(), "BROWSER", "c5", "다른 실행의 화면 조작", "DONE", FROM.plusSeconds(31));

        assertThat(reads.writesOf(List.of(first.id(), second.id()))).isEqualTo(2L);
        assertThat(reads.writesOf(List.of())).isZero();
    }
}

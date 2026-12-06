package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.conversation.application.AnswerTexts;
import com.bifos.assistant.chat.conversation.application.ConversationFacts;
import com.bifos.assistant.chat.conversation.application.dto.ConversationFact;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.List;
import java.util.Map;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 완료한 일이 줄의 갈 곳을 정하려고 읽는 대화 사실과 답 본문. */
@BackendIntegrationTest
class ConversationFactsTest {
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
    ConversationFacts facts;

    @Autowired
    AnswerTexts answers;


    @Test
    @DisplayName("자기 대화는 지운 것도 종류와 함께 나오고 남의 대화는 빠진다")
    void factsOfOwnConversations() {
        Conversation archived = fixture.archive(owner, agent, FROM);
        fixture.delete(archived, FROM.plusSeconds(10));
        Conversation check = fixture.checkRun(owner, agent, FROM);
        CurrentUser stranger = fixture.user();
        Conversation foreign = fixture.room(stranger, fixture.agent(stranger, "남의 비서"), FROM);

        Map<Long, ConversationFact> found = facts.of(owner.id(), List.of(room.id(), archived.id(), check.id(), foreign.id()));

        assertThat(found).containsOnlyKeys(room.id(), archived.id(), check.id());
        assertThat(found.get(room.id()).liveRoom()).isTrue();
        assertThat(found.get(archived.id()).deleted()).isTrue();
        assertThat(found.get(archived.id()).liveRoom()).isFalse();
        assertThat(found.get(check.id()).check()).isTrue();
        assertThat(facts.byPublicIds(owner.id(), List.of(room.publicId(), foreign.publicId()))).containsOnlyKeys(room.publicId());
    }


    @Test
    @DisplayName("실행마다 그 실행의 가장 늦은 답 본문을 준다")
    void latestAnswerOfExecution() {
        AgentExecution execution = run(FROM.plusSeconds(10));
        fixture.answer(room, execution, "먼저 쓴 답", FROM.plusSeconds(11));
        fixture.answer(room, execution, "나중 답이다. 둘째 문장", FROM.plusSeconds(12));

        assertThat(answers.ofExecutions(room.id(), List.of(execution.id(), -1L))).containsExactly(
            Map.entry(execution.id(), "나중 답이다. 둘째 문장"));
    }
}

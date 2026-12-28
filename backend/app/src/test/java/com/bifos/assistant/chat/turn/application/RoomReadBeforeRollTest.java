package com.bifos.assistant.chat.turn.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.nextturn.application.RoomSummaryAhead;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.dto.Routed;
import com.bifos.assistant.chat.turn.application.dto.SkillScope;
import com.bifos.assistant.chat.turn.application.dto.TurnIntent;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 보내기가 대화를 읽은 뒤 잠금을 잡기 전에 예약 작업이 날을 넘긴 경우를 본다(docs/features/chat/single-chat-ui/design.md 의 「어제 요약 미리 만들기」).
 * 읽기와 실행을 나눠 불러 그 순간을 기다림 없이 만든다.
 */
@BackendIntegrationTest
class RoomReadBeforeRollTest {

    private static final String SUMMARY_MARK = "[대화 요약 요청]";

    /** 2026-11-11 10:00 Asia/Seoul. */
    private static final Instant DAY_ONE = Instant.parse("2026-11-11T01:00:00Z");

    /** 다음 날 00:30 Asia/Seoul. */
    private static final Instant DAY_TWO = Instant.parse("2026-11-11T15:30:00Z");

    @Autowired
    ChatTurnRouting routing;

    @Autowired
    ChatTurnRunner runner;

    @Autowired
    ChatService chat;

    @Autowired
    RoomSummaryAhead ahead;

    @Autowired
    RoomConversations rooms;

    @Autowired
    AppUserRepository users;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TestClock clock;

    private final AtomicInteger answers = new AtomicInteger();
    private AllowedPerson person;
    private CurrentUser dad;


    @BeforeEach
    void setUp() {
        stub().reset();
        stub().willAnswer(command -> HermesRunResult.of(
            "run-" + answers.incrementAndGet(), command.sessionId(), "completed",
            command.input().startsWith(SUMMARY_MARK) ? "등산 준비를 이야기했다" : "답", "model", "provider", TokenUsage.empty()));
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        conversations.deleteAll();
        agents.deleteAll();
        users.deleteAll();
        clock.set(DAY_ONE);
        String profile = "read-before-roll-" + UUID.randomUUID();
        person = people.save(AllowedPerson.of(profile + "@example.com", "dad", profile));
        AppUser user = users.save(AppUser.of(profile + "@example.com", "dad", 1L, UserRole.MEMBER));
        agents.save(Agent.of(
            profile, "비서", profile, "http://agent-runtime.test/p/" + profile, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, user.id()));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    @AfterEach
    void tearDown() {
        people.delete(person);
    }


    @Test
    @DisplayName("보내기가 대화를 읽은 뒤 예약 작업이 날을 넘겨도 옛 session 으로 답하거나 다시 요약하지 않는다")
    void turnFollowsSessionRolledAfterRead() {
        Long roomId = rooms.findOrCreate(dad).id();
        chat.send(dad, roomId, "다음 주에 등산 가", null);
        String oldSession = conversations.findById(roomId).orElseThrow().hermesSessionId();
        clock.set(DAY_TWO);
        String text = "그중 제일 싼 걸로";
        Routed routed = routing.routeSend(dad, roomId, text, null, List.of(), null, null, SkillScope.typed(text));

        ahead.runOnce();
        runner.runTurn(dad, routed, text, new TurnIntent.Fresh(), event -> {
        }, false, null);

        String session = conversations.findById(roomId).orElseThrow().hermesSessionId();
        HermesRunCommand turn = stub().received().getLast();
        assertThat(session).isNotEqualTo(oldSession);
        assertThat(turn.sessionId()).isEqualTo(session);
        assertThat(turn.input()).contains("[어제까지의 대화 요약]").endsWith(text);
        assertThat(stub().received()).filteredOn(command -> command.input().startsWith(SUMMARY_MARK)).hasSize(1);
        assertThat(messages.findByConversationIdOrderByIdAsc(roomId))
            .filteredOn(message -> message.role() == MessageRole.SYSTEM)
            .hasSize(1);
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}

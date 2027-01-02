package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.HermesInterimWire;
import com.bifos.assistant.testsupport.PendingQueueFixtures;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.usage.responsetime.application.ExecutionResponseTimes;
import com.bifos.assistant.usage.responsetime.application.ResponseTimeBundles;
import com.bifos.assistant.usage.responsetime.application.dto.ResponseTimeMetric;
import com.bifos.assistant.usage.responsetime.domain.SentInstructions;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 실제 Hermes 사건 모양의 스트림으로 대화 turn 의 응답 시간 칸을 본다(응답 시간 추이 스펙 REQ1, REQ3, REQ8, 설계 「PR1에서 대화 실행을 기록한다」).
 *
 * <p>스트림 사건마다 시계를 1초씩 옮겨 첫 표시와 첫 글자가 어느 사건의 시각인지 가린다.
 */
@BackendIntegrationTest
class ChatResponseTimeTest {

    private static final Instant T0 = Instant.parse("2026-12-08T03:00:00Z");

    @Autowired
    TestPrimaryAgents primaries;
    @Autowired
    ChatService chat;
    @Autowired
    ConversationAccess access;
    @Autowired
    AppUserRepository users;
    @Autowired
    AgentRepository agents;
    @Autowired
    HermesRunsClient hermes;
    @Autowired
    HermesRunEventStream eventStream;
    @Autowired
    TestClock clock;
    @Autowired
    TurnCancellation turns;
    @Autowired
    PendingMessageStore pendingRows;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    ChatMessageRepository messages;
    @Autowired
    ExecutionResponseTimes responseTimes;
    @Autowired
    ResponseTimeBundles responseTimeBundles;

    private CurrentUser user;
    private String agentCode;


    @BeforeEach
    void setUp() {
        ((StubHermesRunsClient)hermes).reset();
        agentCode = "rt-" + UUID.randomUUID().toString().substring(0, 8);
        var saved = users.save(AppUser.of(agentCode + "@example.com", "응답 시간", 1L, UserRole.ADMIN));
        user = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
        primaries.make(saved, agents.save(Agent.of(agentCode, agentCode, agentCode, "http://agent-runtime.test",
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, user.id())));
        clock.set(T0);
    }


    @Test
    @DisplayName("도구를 먼저 부른 turn 은 첫 표시, 첫 글자, 답 저장 시각을 서로 다르게 기록하고 묶음에도 각각 돌려준다")
    void toolFirstShowsBeforeFirstAnswer() {
        ChatEvent done = streamLast("""
                data: {"event":"tool.started","tool":"web_search","preview":"찾기"}

                data: {"event":"tool.completed","tool":"web_search","duration":0.1,"error":false,"preview":""}

                data: {"event":"message.delta","delta":"찾은 답"}

                data: {"event":"message.delta","delta":"이에요."}

                """, "completed", "찾은 답이에요.");

        Long id = done.executionId();
        assertThat(text(id, "response_scope")).isEqualTo("CHAT");
        assertThat(instant(id, "response_started_at")).isEqualTo(T0);
        assertThat(instant(id, "response_first_display_at")).isEqualTo(T0.plusSeconds(1));
        assertThat(instant(id, "response_first_answer_at")).isEqualTo(T0.plusSeconds(3));
        assertThat(instant(id, "response_answered_at")).isEqualTo(T0.plusSeconds(4));

        // DB 에서 읽어 만드는 실제 묶음도 첫 표시, 첫 글자, 답 저장을 같은 완료 시각으로 덮지 않는다.
        assertThat(responseTimeBundles.view(user.id(), null, "TOOL", null)).singleElement().satisfies(kind ->
            assertThat(kind.bundles()).singleElement().satisfies(bundle -> {
                assertThat(kind.kind()).isEqualTo("TOOL");
                assertThat(bundle.count()).isEqualTo(1);
                assertThat(bundle.firstDisplay()).isEqualTo(new ResponseTimeMetric(1000L, 1000L, 1));
                assertThat(bundle.firstAnswer()).isEqualTo(new ResponseTimeMetric(3000L, 3000L, 1));
                assertThat(bundle.completed()).isEqualTo(new ResponseTimeMetric(4000L, 4000L, 1));
            }));
    }


    @Test
    @DisplayName("답 조각이 안내로 옮겨지면 첫 표시는 그 조각 시각으로 남고 첫 글자는 다음 답 조각에서 다시 잡는다")
    void interimMovesFirstAnswerToNextDelta() {
        ChatEvent done = streamLast("""
                data: {"event":"message.delta","delta":"확인 중"}

                data: {"event":"message.interim","text":"확인 중","already_streamed":true}

                data: {"event":"message.delta","delta":"최종 답"}

                """, "completed", "최종 답");

        Long id = done.executionId();
        assertThat(instant(id, "response_first_display_at")).isEqualTo(T0.plusSeconds(1));
        assertThat(instant(id, "response_first_answer_at")).isEqualTo(T0.plusSeconds(3));
    }


    @Test
    @DisplayName("답 글부터 흐른 turn 은 첫 표시와 첫 글자가 같고, 대기 없이 보낸 글은 앞 turn 대기가 0 이다")
    void deltaFirstSharesBothTimes() {
        ChatEvent done = streamLast("""
                data: {"event":"message.delta","delta":"바로 답"}

                """, "completed", "바로 답");

        Long id = done.executionId();
        assertThat(instant(id, "response_first_display_at")).isEqualTo(T0.plusSeconds(1));
        assertThat(instant(id, "response_first_answer_at")).isEqualTo(T0.plusSeconds(1));
        assertThat(text(id, "response_prep_json")).startsWith("{\"wait\":0,");
    }


    @Test
    @DisplayName("실패한 turn 은 측정이 열려 첫 표시는 남고 답 저장 시각은 없으며, 그 질문의 다시 시도는 다시 시도를 누른 때부터 잰다")
    void failedTurnAndRetry() {
        assertThatThrownBy(() -> stream("""
                data: {"event":"tool.started","tool":"web_search","preview":"찾기"}

                """, "failed", "")).isInstanceOf(ApiException.class);
        Long failed = lastExecution();
        assertThat(text(failed, "response_scope")).isEqualTo("CHAT");
        assertThat(instant(failed, "response_first_display_at")).isEqualTo(T0.plusSeconds(1));
        assertThat(text(failed, "response_answered_at")).isNull();

        Instant retryAt = T0.plusSeconds(60);
        clock.set(retryAt);
        wire("""
                data: {"event":"message.delta","delta":"다시 한 답"}

                """, "completed", "다시 한 답");
        Long conversationId = jdbc.queryForObject("SELECT conversation_id FROM agent_execution WHERE id = ?", Long.class, failed);
        chat.retryQuestion(user, conversationId, event -> {
        });

        Long retry = lastExecution();
        assertThat(retry).isNotEqualTo(failed);
        assertThat(instant(retry, "response_started_at")).isEqualTo(retryAt);
        assertThat(instant(retry, "response_answered_at")).isEqualTo(retryAt.plusSeconds(1));
    }


    @Test
    @DisplayName("합친 대기 글은 가장 먼저 보낸 글의 시각부터 재고, 자리를 잡기까지가 앞 turn 대기이며 준비 칸 합이 제출까지와 같다")
    void pendingMessagesStartAtEarliestSent() {
        Long conversationId = access.requireOwnId(user, streamLast("""
                data: {"event":"message.delta","delta":"첫 답"}

                """, "completed", "첫 답").conversationId());
        clock.set(T0.plusSeconds(100));
        PendingQueueFixtures.queue(pendingRows, conversationId, "나중에 줄에 든 글", false, T0.plusSeconds(70));
        PendingQueueFixtures.queue(pendingRows, conversationId, "먼저 보낸 글", false, T0.plusSeconds(60));
        wire("""
                data: {"event":"message.delta","delta":"합친 답"}

                """, "completed", "합친 답");
        TurnHandle handle = turns.open(user.id(), conversationId);
        handle.markOpenedAt(T0.plusSeconds(90));
        try {
            chat.runPendingMessages(user, conversationId, handle, event -> {
            });
        } finally {
            turns.close(handle);
        }

        Long id = lastExecution();
        assertThat(instant(id, "response_started_at")).isEqualTo(T0.plusSeconds(60));
        assertThat(text(id, "response_prep_json")).startsWith("{\"wait\":30000,").endsWith("\"total\":40000}");
    }


    @Test
    @DisplayName("판단이 늦어 대기 줄로 돌아온 글은 대기 줄에 다시 매긴 시각이 아니라 처음 보낸 메시지의 시각부터 잰다")
    void carriedMessageKeepsOriginalTime() {
        Long conversationId = access.requireOwnId(user, streamLast("""
                data: {"event":"message.delta","delta":"첫 답"}

                """, "completed", "첫 답").conversationId());
        Long carried = messages.save(ChatMessage.fromUser(conversationId, user.id(), "돌아온 글", T0.plusSeconds(50))).id();
        jdbc.update("UPDATE chat_message SET created_at = ? WHERE id = ?", Timestamp.from(T0.plusSeconds(50)), carried);
        clock.set(T0.plusSeconds(100));
        PendingQueueFixtures.queue(pendingRows, conversationId, "줄에 든 글", false, T0.plusSeconds(70));
        pendingRows.change(conversationId,
            queue -> queue.prependCarried(List.of(new PendingMessages.Carried(carried, "돌아온 글", false)), T0.plusSeconds(95)));
        wire("""
                data: {"event":"message.delta","delta":"합친 답"}

                """, "completed", "합친 답");
        TurnHandle handle = turns.open(user.id(), conversationId);
        handle.markOpenedAt(T0.plusSeconds(99));
        try {
            chat.runPendingMessages(user, conversationId, handle, event -> {
            });
        } finally {
            turns.close(handle);
        }

        assertThat(instant(lastExecution(), "response_started_at")).isEqualTo(T0.plusSeconds(50));
    }


    @Test
    @DisplayName("평가 전용 사용자의 예약 문항은 평가 범위로 재고, 예약 turn 의 시작 알림 줄은 첫 표시가 아니다")
    void evaluationScheduledTurnIsMeasured() {
        Long conversationId = access.requireOwnId(user, streamLast("""
                data: {"event":"message.delta","delta":"첫 답"}

                """, "completed", "첫 답").conversationId());
        jdbc.update("UPDATE app_user SET evaluation = true WHERE id = ?", user.id());
        clock.set(T0.plusSeconds(200));
        wire("""
                data: {"event":"tool.started","tool":"web_search","preview":"찾기"}

                data: {"event":"message.delta","delta":"예약 답"}

                """, "completed", "예약 답");
        TurnHandle handle = turns.open(user.id(), conversationId);
        try {
            chat.runScheduledTurn(user, conversationId, handle, "예약 작업을 시작했어요", "할 일을 해 줘", null, event -> {
            });
        } finally {
            turns.close(handle);
        }

        Long id = lastExecution();
        assertThat(text(id, "response_scope")).isEqualTo("EVAL");
        assertThat(instant(id, "response_started_at")).isEqualTo(T0.plusSeconds(200));
        assertThat(instant(id, "response_first_display_at")).isEqualTo(T0.plusSeconds(201));
        assertThat(text(id, "response_seq_all")).isNull();
    }


    @Test
    @DisplayName("사람의 예약 turn 은 재지 않는다")
    void scheduledTurnIsNotMeasured() {
        Long conversationId = access.requireOwnId(user, streamLast("""
                data: {"event":"message.delta","delta":"첫 답"}

                """, "completed", "첫 답").conversationId());
        wire("""
                data: {"event":"message.delta","delta":"예약 답"}

                """, "completed", "예약 답");
        TurnHandle handle = turns.open(user.id(), conversationId);
        try {
            chat.runScheduledTurn(user, conversationId, handle, "예약 작업을 시작했어요", "할 일을 해 줘", null, event -> {
            });
        } finally {
            turns.close(handle);
        }

        assertThat(text(lastExecution(), "response_scope")).isNull();
    }


    @Test
    @DisplayName("대화 실행은 런타임에 보낸 지침의 지문과 절별 글자 수를 남기고 지침 본문은 남기지 않는다")
    void recordsSentInstructionSizes() {
        streamLast("""
                data: {"event":"message.delta","delta":"답"}

                """, "completed", "답");

        String sent = ((StubHermesRunsClient)hermes).received().getLast().instructions();
        SentInstructions recorded = responseTimes.of(user.id(), lastExecution()).instructions();
        assertThat(recorded.hash()).isEqualTo(Sha256.hex16(sent));
        assertThat(recorded.chars()).isEqualTo(sent.length());
        assertThat(recorded.sections()).extracting(SentInstructions.Section::key)
            .contains("ANSWER_FORMAT", "ASK_FORMAT", "TASK_STEPS", "OPEN_WORK")
            .doesNotContain("OTHER");
        assertThat(recorded.sections().stream().mapToLong(SentInstructions.Section::chars).sum()).isEqualTo(recorded.chars());
    }


    private ChatEvent streamLast(String wire, String status, String output) {
        return stream(wire, status, output).getLast();
    }


    private List<ChatEvent> stream(String wire, String status, String output) {
        wire(wire, status, output);
        List<ChatEvent> events = new ArrayList<>();
        chat.stream(user, null, "응답 시간을 재 주세요", agentCode, events::add);
        return events;
    }


    /** 사건마다 시계를 1초 옮겨 흘리는 가짜 Hermes 다. */
    private void wire(String wire, String status, String output) {
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> consumer = invocation.getArgument(3);
            HermesInterimWire.read(wire, invocation.getArgument(5), event -> {
                clock.advance(Duration.ofSeconds(1));
                consumer.accept(event);
            });
            return null;
        }).when(eventStream).open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));
        ((StubHermesRunsClient)hermes).willReturn(HermesRunResult.of(
            "fixture-run", "fixture-session", status, output, "model", "provider", TokenUsage.empty()));
    }


    private Long lastExecution() {
        return jdbc.queryForObject("SELECT MAX(id) FROM agent_execution WHERE user_id = ?", Long.class, user.id());
    }


    private String text(Long id, String column) {
        return jdbc.queryForObject("SELECT " + column + " FROM agent_execution WHERE id = ?", String.class, id);
    }


    private Instant instant(Long id, String column) {
        Timestamp value = jdbc.queryForObject("SELECT " + column + " FROM agent_execution WHERE id = ?", Timestamp.class, id);
        return value == null ? null : value.toInstant();
    }
}

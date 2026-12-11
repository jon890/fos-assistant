package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.type.SteerState;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 성공으로 끝났는데 답 글이 빈 turn 을 한 번 다시 묻는지 본다(docs/features/chat/answer-quality/spec.md 의 REQ21).
 */
@BackendIntegrationTest
class EmptyAnswerRetryTest {

    private static final String ASK_AGAIN = "방금 한 일을 사용자에게 답해 줘.";

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    TurnCancellation turns;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    private CurrentUser user;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        stub().reset();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        users.deleteAll();
        AppUser saved = users.save(AppUser.of("empty-answer@example.com", "empty-answer@example.com", 1L, UserRole.MEMBER));
        primaries.make(saved, agents.save(Agent.of("empty-answer", "empty-answer", "empty-answer",
            "http://agent-runtime.test/p/empty-answer", CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE, saved.id())));
        user = new CurrentUser(saved.id(), saved.email(), saved.displayName(), saved.groupId(), saved.role());
    }


    @Test
    @DisplayName("답이 공백뿐인 turn 은 같은 세션에 한 번 다시 묻고, 다시 물은 답을 대화에 남기며 다시 묻는 글은 메시지로 남기지 않는다")
    void asksOnceMoreAndKeepsThatAnswer() {
        answerInOrder(" \n ", "검색이 막혀 확인하지 못했어요. 다시 물어봐 주세요.");

        ChatTurn turn = chat.send(user, null, "오늘 환율 알려 줘", "empty-answer");

        List<HermesRunCommand> received = stub().received();
        assertThat(received).hasSize(2);
        assertThat(received.get(1).input()).startsWith(ASK_AGAIN);
        assertThat(received.get(1).sessionId()).isEqualTo(received.get(0).sessionId());
        assertThat(received.get(1).instructions()).isEqualTo(received.get(0).instructions());
        assertThat(turn.assistantText()).isEqualTo("검색이 막혀 확인하지 못했어요. 다시 물어봐 주세요.");
        List<ChatMessage> saved = messages.findByConversationIdOrderByIdAsc(turn.conversationId());
        assertThat(saved).extracting(ChatMessage::role).containsExactly(MessageRole.USER, MessageRole.ASSISTANT);
        assertThat(saved).extracting(ChatMessage::content).noneMatch(content -> content.startsWith(ASK_AGAIN));
        AgentExecution execution = executions.findById(turn.executionId()).orElseThrow();
        assertThat(execution.status()).isEqualTo(ExecutionStatus.SUCCEEDED);
        // 두 run 의 사용량을 더해 남긴다
        assertThat(execution.inputTokens()).isEqualTo(20L);
        assertThat(execution.outputTokens()).isEqualTo(10L);
        // 다시 물은 turn 은 같은 실행 줄의 두 번째 시작 사건으로 센다
        assertThat(executionEvents.findAll()).filteredOn(event -> event.executionId().equals(turn.executionId()))
            .filteredOn(event -> event.eventType() == ExecutionEventType.RUN_STARTED)
            .extracting(ExecutionEvent::detail).containsExactly(null, "EMPTY_ANSWER_RETRY");
    }


    @Test
    @DisplayName("다시 묻는 run 을 제출하지 못하면 실행을 그 오류 코드의 실패로 닫고 첫 run 의 사용량과 실패 사건을 남긴다")
    void failedResubmitClosesExecution() {
        AtomicInteger next = new AtomicInteger();
        stub().willAnswer(command -> {
            if (next.getAndIncrement() > 0) {
                throw new ApiException(ErrorCode.HERMES_BUSY, "busy");
            }
            return HermesRunResult.of("run-0", command.sessionId(), "completed", "", "model", "provider", new TokenUsage(10L, null, 5L, 15L));
        });

        assertThatThrownBy(() -> chat.send(user, null, "다시 묻기 제출 실패", "empty-answer"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_BUSY));

        assertFailedWithFirstUsage("HERMES_BUSY");
    }


    @Test
    @DisplayName("첫 run 에 끼운 글이 전달된 뒤 다시 묻기 제출이 실패해도 그 글은 전달됨으로 남고 확인 못 함으로 바뀌지 않는다")
    void failedResubmitKeepsFirstSteerDelivered() {
        AtomicInteger next = new AtomicInteger();
        stub().willAnswer(command -> {
            if (next.getAndIncrement() > 0) {
                throw new ApiException(ErrorCode.HERMES_BUSY, "busy");
            }
            return HermesRunResult.of("run-0", command.sessionId(), "completed", "", "model", "provider", new TokenUsage(10L, null, 5L, 15L));
        });
        AtomicReference<Long> steered = new AtomicReference<>();
        stub().beforeAwait(() -> {
            if (steered.get() == null) {
                AgentExecution running = executions.findAll().getFirst();
                steered.set(messages.save(ChatMessage.fromSteer(running.conversationId(), user.id(), "이것도 봐 줘", running.id(),
                    SteerState.DELIVERED, null, Instant.now())).id());
            }
        });

        assertThatThrownBy(() -> chat.send(user, null, "끼운 글 뒤 다시 묻기 제출 실패", "empty-answer"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_BUSY));

        assertThat(messages.findById(steered.get()).orElseThrow().steerState()).isEqualTo(SteerState.DELIVERED);
    }


    @Test
    @DisplayName("다시 묻는 중에 사용자가 멈춰도 첫 run 에 끼워 전달된 글은 전달됨으로 남고 확인 못 함으로 바뀌지 않는다")
    void stopDuringRetryKeepsFirstSteerDelivered() {
        AtomicInteger next = new AtomicInteger();
        stub().willAnswer(command -> next.getAndIncrement() == 0
            ? HermesRunResult.of("run-0", command.sessionId(), "completed", "", "model", "provider", new TokenUsage(10L, null, 5L, 15L))
            : HermesRunResult.of("run-1", command.sessionId(), "cancelled", "", "model", "provider", TokenUsage.empty()));
        AtomicReference<Long> steered = new AtomicReference<>();
        stub().beforeAwait(() -> {
            AgentExecution running = executions.findAll().getFirst();
            if (steered.get() == null) {
                steered.set(messages.save(ChatMessage.fromSteer(running.conversationId(), user.id(), "이것도 봐 줘", running.id(),
                    SteerState.DELIVERED, null, Instant.now())).id());
            } else {
                chat.stop(user, running.id());
            }
        });

        try {
            chat.send(user, null, "다시 묻는 중에 멈추기", "empty-answer");
        } catch (ApiException ignored) {
            // 중지로 끝나는 방식은 이 테스트가 보지 않는다
        }

        assertThat(stub().received()).hasSize(2);
        assertThat(messages.findById(steered.get()).orElseThrow().steerState()).isEqualTo(SteerState.DELIVERED);
    }


    @Test
    @DisplayName("다시 묻는 run 이 도는 동안에는 글을 끼우지 않는다. 그 사이 온 글은 다음 차례로 간다")
    void retryRunTakesNoSteer() {
        answerInOrder("", "다시 물은 답");
        AtomicReference<Boolean> settledDuringRetry = new AtomicReference<>();
        stub().beforeAwait(() -> {
            if (stub().received().size() == 2) {
                AgentExecution running = executions.findAll().getFirst();
                settledDuringRetry.set(turns.find(running.id()).map(TurnHandle::steerSettled).orElse(null));
            }
        });

        chat.send(user, null, "다시 묻는 동안 끼우기", "empty-answer");

        assertThat(settledDuringRetry.get()).isTrue();
    }


    @Test
    @DisplayName("다시 묻는 run 이 시간 초과로 끝나도 실행 줄에 첫 run 의 사용량을 남긴다")
    void timedOutRetryKeepsFirstUsage() {
        answerInOrder("", "늦은 답");
        stub().beforeAwait(() -> {
            if (stub().received().size() == 2) {
                throw new ApiException(ErrorCode.HERMES_RUN_TIMEOUT, "timeout");
            }
        });

        assertThatThrownBy(() -> chat.send(user, null, "다시 묻기 시간 초과", "empty-answer"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.HERMES_RUN_TIMEOUT));

        assertFailedWithFirstUsage("HERMES_RUN_TIMEOUT");
        // 실행 줄의 run 번호는 잃었을 수 있는 다시 묻는 run 이다
        assertThat(executions.findAll().getFirst().hermesRunId()).isEqualTo("run-1");
    }


    private void assertFailedWithFirstUsage(String code) {
        AgentExecution execution = executions.findAll().getFirst();
        assertThat(execution.status()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(execution.errorCode()).isEqualTo(code);
        assertThat(execution.inputTokens()).isEqualTo(10L);
        assertThat(executionEvents.findAll()).extracting(ExecutionEvent::eventType).contains(ExecutionEventType.RUN_FAILED);
        assertThat(messages.findAll()).extracting(ChatMessage::role).containsExactly(MessageRole.USER);
    }


    @Test
    @DisplayName("다시 물어도 답이 비면 실행을 EMPTY_ANSWER 실패로 남기고 답 메시지를 만들지 않는다")
    void failsWhenAskedAgainAndStillEmpty() {
        answerInOrder("", "   ");

        assertThatThrownBy(() -> chat.send(user, null, "카드 번호 저장해 줘", "empty-answer"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.EMPTY_ANSWER));

        assertThat(stub().received()).hasSize(2);
        AgentExecution execution = executions.findAll().getFirst();
        assertThat(execution.status()).isEqualTo(ExecutionStatus.FAILED);
        assertThat(execution.errorCode()).isEqualTo("EMPTY_ANSWER");
        assertThat(messages.findAll()).extracting(ChatMessage::role).containsExactly(MessageRole.USER);
    }


    @Test
    @DisplayName("끼워 넣지 못한 글이 돌아온 turn 은 답이 비어도 다시 묻지 않고 실패로 남기지 않는다. 돌아온 글이 다음 차례를 열어 답을 받는다")
    void returnedSteerSkipsAskingAgain() {
        stub().willAnswer(command -> new HermesRunResult("run-0", command.sessionId(), "completed", "", "model", "provider", null,
            new TokenUsage(10L, null, 5L, 15L), null, "이것도 같이 봐 줘"));

        ChatTurn turn = chat.send(user, null, "끼운 글이 돌아오는 빈 답", "empty-answer");

        assertThat(stub().received()).extracting(HermesRunCommand::input).noneMatch(input -> input.startsWith(ASK_AGAIN));
        assertThat(executions.findById(turn.executionId()).orElseThrow().status()).isEqualTo(ExecutionStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("다시 묻기는 한 번만 한다. 세 번째 run 을 보내지 않는다")
    void asksAgainOnlyOnce() {
        answerInOrder("", "", "세 번째 답");

        assertThatThrownBy(() -> chat.send(user, null, "한 번만 다시 묻기", "empty-answer"))
            .isInstanceOf(ApiException.class);

        assertThat(stub().received()).hasSize(2);
    }


    @Test
    @DisplayName("예약 작업처럼 사람이 없는 turn 은 답이 비어도 다시 묻지 않고 지금처럼 성공으로 끝난다")
    void unattendedTurnKeepsCurrentPath() {
        answerInOrder("첫 답", "");
        Long conversationId = chat.send(user, null, "안녕", "empty-answer").conversationId();

        TurnHandle handle = turns.open(user.id(), conversationId);
        try {
            chat.runScheduledTurn(user, conversationId, handle, "예약 작업을 시작했어요", "할 일을 해 줘", null, event -> {
            });
        } finally {
            turns.close(handle);
        }

        assertThat(stub().received()).hasSize(2);
        assertThat(stub().received()).extracting(HermesRunCommand::input).noneMatch(input -> input.startsWith(ASK_AGAIN));
        assertThat(executions.findAll()).extracting(AgentExecution::status)
            .containsOnly(ExecutionStatus.SUCCEEDED);
    }


    /** run 마다 차례로 답한다. 세션은 받은 것을 그대로 돌려주고 사용량은 run 마다 입력 10, 출력 5 다. */
    private void answerInOrder(String... outputs) {
        AtomicInteger next = new AtomicInteger();
        stub().willAnswer(command -> {
            int index = next.getAndIncrement();
            return HermesRunResult.of("run-" + index, command.sessionId(), "completed", outputs[Math.min(index, outputs.length - 1)],
                "model", "provider", new TokenUsage(10L, null, 5L, 15L));
        });
    }
}

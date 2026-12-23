package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.infra.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.chat.nextturn.application.dto.DelegationFinished;
import com.bifos.assistant.chat.delivery.domain.type.DeliveryStatus;
import com.bifos.assistant.chat.delivery.infra.ResultDeliveryRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.OwnConversations;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.DeliveryView;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.MessageView;
import com.bifos.assistant.chat.turn.presentation.MessageHistoryViews;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.DeliveryRef;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.DelegationWakeEnabled;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.application.ExecutionDeliveryWriter;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.PageRequest;

/**
 * 위임 결과를 전하는 자동 turn 이 "결과가 도착했어요" 알림 줄 없이 결과 답 하나로 오고, 다시 전달 단추의 자리가 결과 답 아래나 대화 끝으로
 * 옮겨 가는지 본다(multi-task-card 스펙 DECISION24, 설계 DECISION16).
 *
 * <p>Hermes 내장 위임 결과의 알림 줄이 그대로인 것은 {@link NativeDelegationDeliveryTest}, 일 묶음이 세 자리에서 빠지는 것은
 * {@code WorkResultAnswerTest} 가 본다.
 */
@BackendIntegrationTest
@DelegationWakeEnabled
class DelegationResultNoticeTest {

    private static final Duration WAIT_LIMIT = Duration.ofSeconds(10);
    private static final String RETRY_NOTICE = "맡긴 일의 결과를 다시 전해요";

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    MessageHistoryViews views;

    @Autowired
    DelegatedTaskCards cards;

    @Autowired
    OwnConversations ownConversations;

    @Autowired
    TurnCancellation turns;

    @Autowired
    ApplicationEventPublisher publisher;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ChatAttachmentRepository attachmentRows;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    ResultDeliveryRepository deliveries;

    @Autowired
    ExecutionDeliveryWriter executionMarks;

    @Autowired
    HermesRunsClient hermes;

    private CurrentUser dad;
    private Agent worker;
    private Conversation conversation;
    private AgentExecution root;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void setUp() {
        conversations.findAll().forEach(it -> awaitIdle(it.id()));
        stub().reset();
        deliveries.deleteAll();
        executionEvents.deleteAll();
        executions.deleteAll();
        attachmentRows.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        users.deleteAll();

        AppUser user = users.save(AppUser.of("dad@example.com", "dad", 1L, UserRole.MEMBER));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        Agent chief = primaries.make(user, agents.save(agent("dad", "비서", user.id())));
        worker = agents.save(agent("worker", "조사원", user.id()));
        conversation = conversations.save(Conversation.startedForRoom(dad.id(), "대화", chief.id(), Instant.now()));
        root = executions.save(AgentExecution.builder()
            .userId(dad.id())
            .conversationId(conversation.id())
            .agentId(chief.id())
            .profileName("dad")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now().minusSeconds(60))
            .build());
    }


    @AfterEach
    void tearDown() {
        stub().beforeAwait(() -> {
        });
        awaitIdle(conversation.id());
    }


    @Test
    @DisplayName("사람 turn 이 맡긴 위임의 결과는 알림 줄 없이 맡긴 답 뒤 결과 답으로 오고, 이력의 결과 답에 묶음 상태가 붙으며 다시 생성은 막힌다")
    void humanTurnDelegationResultArrivesAsAnswer() {
        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "조사해 줘", Instant.now().minusSeconds(50)));
        messages.save(ChatMessage.fromAssistant(conversation.id(), "조사원에게 맡겼어요", root.id(), Instant.now().minusSeconds(40)));
        stub().willReturn(result("auto", "completed", "정리한 답"));

        finished(delegated());
        awaitIdle(conversation.id());

        assertThat(history()).extracting(ChatMessage::role)
            .as("알림 줄이 없다")
            .containsExactly(MessageRole.USER, MessageRole.ASSISTANT, MessageRole.ASSISTANT);
        ResultDelivery delivery = onlyDelivery();
        assertThat(delivery.status()).isEqualTo(DeliveryStatus.DELIVERED);
        assertThat(delivery.lastAttemptNoticeMessageId()).isNull();
        assertThat(delivery.delegationNoticeMessageId()).isNull();
        List<MessageView> views = historyViews();
        assertThat(views.getLast().delivery()).as("결과 답의 묶음").isEqualTo(new DeliveryView(delivery.id(), "DELIVERED"));
        assertThat(views.get(1).delivery()).as("맡긴 답에는 붙지 않는다").isNull();
        assertThat(cards.cards(dad, conversation.id()).cards())
            .as("끝난 맡긴 일 카드의 결과 보기는 결과 답으로 간다")
            .singleElement()
            .satisfies(card -> {
                assertThat(card.resultMessageId()).isNull();
                assertThat(card.resultExecutionId()).isEqualTo(delivery.lastAttemptExecutionId());
            });

        assertThatThrownBy(() -> chat.retryQuestion(dad, conversation.id(), event -> {
        }))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MESSAGE_NOT_LATEST));
        assertThat(stub().received()).as("다시 생성으로 Hermes 에 보낸 것이 없다").hasSize(1);
    }


    @Test
    @DisplayName("다음 질문의 turn 이 답 없이 실패한 뒤 온 결과 답은 바로 앞이 사용자 글이어도 다시 생성하지 않는다")
    void resultAnswerAfterFailedQuestionIsNotRegenerated() {
        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "조사해 줘", Instant.now().minusSeconds(50)));
        messages.save(ChatMessage.fromAssistant(conversation.id(), "조사원에게 맡겼어요", root.id(), Instant.now().minusSeconds(40)));
        // 위임이 도는 동안 보낸 다음 질문의 turn 이 답을 남기지 못하고 실패했다.
        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "오늘 날씨는?", Instant.now().minusSeconds(30)));
        stub().willReturn(result("auto", "completed", "정리한 답"));

        finished(delegated());
        awaitIdle(conversation.id());

        assertThat(history()).extracting(ChatMessage::role)
            .containsExactly(MessageRole.USER, MessageRole.ASSISTANT, MessageRole.USER, MessageRole.ASSISTANT);
        assertThatThrownBy(() -> chat.retryQuestion(dad, conversation.id(), event -> {
        }))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.MESSAGE_NOT_LATEST));
        assertThat(stub().received()).as("다시 생성으로 Hermes 에 보낸 것이 없다").hasSize(1);
    }


    @Test
    @DisplayName("예약 작업 turn 이 맡긴 위임의 결과도 알림 줄 없이 결과 답으로 오고 그 답에 묶음 상태가 붙는다")
    void unattendedDelegationResultArrivesAsAnswer() {
        executionMarks.markUnattended(root.id());
        stub().willReturn(result("auto", "completed", "예약 작업 결과 정리"));

        finished(delegated());
        awaitIdle(conversation.id());

        assertThat(history()).extracting(ChatMessage::role).containsExactly(MessageRole.ASSISTANT);
        ResultDelivery delivery = onlyDelivery();
        assertThat(delivery.lastAttemptNoticeMessageId()).isNull();
        assertThat(historyViews().getLast().delivery()).isEqualTo(new DeliveryView(delivery.id(), "DELIVERED"));
    }


    @Test
    @DisplayName("결과 답 turn 이 실패하면 답이 없어 카드 응답의 대화 끝 묶음에 들고, 다시 전달하면 다시 전달 알림 줄로 옮겨 대화 끝에서 빠진다")
    void failedResultAnswerGoesToConversationEndUntilRetried() {
        stub().willReturn(result("auto", "failed", null));
        finished(delegated());
        awaitIdle(conversation.id());

        assertThat(history()).as("알림 줄도 답도 없다").isEmpty();
        ResultDelivery delivery = onlyDelivery();
        assertThat(delivery.status()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(cards.cards(dad, conversation.id()).failedDeliveries())
            .as("실패 전 메시지가 없으면 자리를 비워 대화 끝에 둔다")
            .containsExactly(new DeliveryRef(delivery.id(), "FAILED", null));
        AgentExecution failedTurn = executions.findById(delivery.lastAttemptExecutionId()).orElseThrow();
        assertThat(ownConversations.startedByUser(conversation.id(), failedTurn.id(), failedTurn.startedAt()))
            .as("결과 답 turn 의 실패는 사람이 보낸 turn 의 실패로 세지 않는다")
            .isFalse();

        stub().willReturn(result("retry", "completed", "다시 정리한 답"));
        chat.retryDelivery(dad, conversation.id(), delivery.id(), event -> {
        });

        assertThat(history()).extracting(ChatMessage::role, ChatMessage::content)
            .containsExactly(
                tuple(MessageRole.SYSTEM, RETRY_NOTICE),
                tuple(MessageRole.ASSISTANT, "다시 정리한 답"));
        List<MessageView> views = historyViews();
        assertThat(views.getFirst().delivery()).as("다시 전달 알림 줄의 묶음").isEqualTo(new DeliveryView(delivery.id(), "DELIVERED"));
        assertThat(views.getLast().delivery()).as("한 묶음은 한 자리에만 붙는다").isNull();
        assertThat(cards.cards(dad, conversation.id()).failedDeliveries()).isEmpty();
    }


    @Test
    @DisplayName("결과 답 turn 이 실패한 자리는 그때의 마지막 메시지라서, 대화가 이어져도 그 메시지 아래에 남고 다시 전달이 또 실패하면 새 알림 줄로 옮긴다")
    void failedResultAnswerStaysWhereItFailed() {
        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "조사해 줘", Instant.now().minusSeconds(50)));
        ChatMessage delegatedAnswer = messages.save(
            ChatMessage.fromAssistant(conversation.id(), "조사원에게 맡겼어요", root.id(), Instant.now().minusSeconds(40)));
        stub().willReturn(result("auto", "failed", null));
        finished(delegated());
        awaitIdle(conversation.id());
        ResultDelivery delivery = onlyDelivery();

        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "오늘 날씨는?", Instant.now().plusSeconds(10)));

        assertThat(cards.cards(dad, conversation.id()).failedDeliveries())
            .containsExactly(new DeliveryRef(delivery.id(), "FAILED", delegatedAnswer.id()));

        stub().willReturn(result("retry", "failed", null));
        try {
            chat.retryDelivery(dad, conversation.id(), delivery.id(), event -> {
            });
        } catch (ApiException ex) {
            // 다시 전달 turn 의 실패는 그 turn 의 예외로 올라온다.
        }

        assertThat(cards.cards(dad, conversation.id()).failedDeliveries()).isEmpty();
        assertThat(historyViews().getLast().delivery()).isEqualTo(new DeliveryView(delivery.id(), "FAILED"));
    }


    @Test
    @DisplayName("결과 답 turn 이 실패하고 다시 전달도 실패해 첫 시도가 마지막 시도가 아니게 돼도 그 첫 turn 은 사람이 보낸 turn 의 실패로 세지 않는다")
    void retriedFailedResultAnswerIsNotUserTurnFailure() {
        messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "조사해 줘", Instant.now().minusSeconds(50)));
        messages.save(ChatMessage.fromAssistant(conversation.id(), "조사원에게 맡겼어요", root.id(), Instant.now().minusSeconds(40)));
        stub().willReturn(result("auto", "failed", null));
        finished(delegated());
        awaitIdle(conversation.id());
        ResultDelivery delivery = onlyDelivery();
        AgentExecution first = executions.findById(delivery.lastAttemptExecutionId()).orElseThrow();

        try {
            chat.retryDelivery(dad, conversation.id(), delivery.id(), event -> {
            });
        } catch (ApiException ex) {
            // 다시 전달 turn 도 실패한다. 실패는 그 turn 의 예외로 올라온다.
        }

        ResultDelivery after = deliveries.findById(delivery.id()).orElseThrow();
        assertThat(after.status()).isEqualTo(DeliveryStatus.FAILED);
        assertThat(after.lastAttemptExecutionId()).as("다시 전달이 마지막 시도를 덮었다").isNotEqualTo(first.id());
        assertThat(ownConversations.startedByUser(conversation.id(), first.id(), first.startedAt()))
            .as("첫 결과 답 turn")
            .isFalse();
        AgentExecution retried = executions.findById(after.lastAttemptExecutionId()).orElseThrow();
        assertThat(ownConversations.startedByUser(conversation.id(), retried.id(), retried.startedAt()))
            .as("다시 전달 turn")
            .isFalse();
    }


    @Test
    @DisplayName("결과 답 turn 을 중지해 글이 남으면 그 답에 STOPPED 상태가 붙고 대화 끝에는 두지 않는다")
    void stoppedResultAnswerCarriesStoppedState() {
        stub().willReturn(result("auto", "completed", "정리하던 답"));
        stub().beforeAwait(() -> chat.stop(dad, latestExecution().id()));

        finished(delegated());
        awaitIdle(conversation.id());

        ResultDelivery delivery = onlyDelivery();
        assertThat(delivery.status()).isEqualTo(DeliveryStatus.STOPPED);
        assertThat(history()).extracting(ChatMessage::role).containsExactly(MessageRole.ASSISTANT);
        assertThat(historyViews().getLast().delivery()).isEqualTo(new DeliveryView(delivery.id(), "STOPPED"));
        assertThat(cards.cards(dad, conversation.id()).failedDeliveries()).isEmpty();
    }


    private AgentExecution delegated() {
        AgentExecution execution = AgentExecution.builder()
            .userId(dad.id())
            .conversationId(conversation.id())
            .agentId(worker.id())
            .parentExecutionId(root.id())
            .rootExecutionId(root.treeRootId())
            .delegationKey(UUID.randomUUID().toString())
            .profileName("worker")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now().minusSeconds(45))
            .build();
        execution.recordOutput("조사 결과");
        return executions.save(execution);
    }


    private void finished(AgentExecution execution) {
        publisher.publishEvent(new DelegationFinished(conversation.id(), execution.id()));
    }


    private ResultDelivery onlyDelivery() {
        List<ResultDelivery> rows = deliveries.findAll();
        assertThat(rows).as("전달 묶음").hasSize(1);
        return rows.getFirst();
    }


    private List<ChatMessage> history() {
        return messages.findByConversationIdOrderByIdAsc(conversation.id());
    }


    private List<MessageView> historyViews() {
        return views.of(dad, conversation.id(), history());
    }


    private AgentExecution latestExecution() {
        return executions.findByUserIdOrderByIdDesc(dad.id(), PageRequest.of(0, 1)).getFirst();
    }


    private static Agent agent(String code, String name, Long ownerId) {
        return Agent.of(code, name, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE, ownerId);
    }


    private static HermesRunResult result(String runId, String status, String output) {
        return HermesRunResult.of(runId, "session", status, output, "model", "provider", TokenUsage.empty());
    }


    private void awaitIdle(Long conversationId) {
        long deadline = System.nanoTime() + WAIT_LIMIT.toNanos();
        while (turns.markOf(conversationId).running()) {
            if (System.nanoTime() > deadline) {
                fail("대화 %d 의 turn 이 %s 안에 끝나지 않았다", conversationId, WAIT_LIMIT);
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                fail("기다리는 중에 끊겼다");
            }
        }
    }
}

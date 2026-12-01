package com.bifos.assistant.chat;

import com.bifos.assistant.testsupport.TestPrimaryAgents;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 사진을 먼저 올리거나 모델을 먼저 고르려고 메시지 없이 만드는 대화와, 그 대화의 제목을 첫 메시지가 정하는 것을 확인한다. */
@BackendIntegrationTest
class EmptyConversationTest {

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    AppUserRepository users;

    @Autowired
    TransactionTemplate transactions;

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


    @BeforeEach
    void setUp() {
        ((StubHermesRunsClient)hermes).reset();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        users.deleteAll();
    }


    @Test
    @DisplayName("쓸 수 있는 에이전트로 제목이 빈 대화를 만든다")
    void createsEmptyTitleConversationWithUsableAgent() {
        CurrentUser dad = member("dad@example.com");
        agentOf(dad, "dad");

        Conversation created = chat.startEmpty(dad, "dad");

        Conversation stored = conversations.findById(created.id()).orElseThrow();
        assertThat(stored.userId()).isEqualTo(dad.id());
        assertThat(stored.title()).isEmpty();
        assertThat(messages.findByConversationIdOrderByIdAsc(created.id())).isEmpty();
    }


    @Test
    @DisplayName("첫 메시지가 제목을 정하고 둘째 메시지는 바꾸지 않는다")
    void firstMessageSetsTitleAndSecondDoesNotChangeIt() {
        CurrentUser dad = member("dad@example.com");
        agentOf(dad, "dad");
        ((StubHermesRunsClient)hermes)
            .willReturn(HermesRunResult.of("run-1", "sess-1", "completed", "네", "m", "p", TokenUsage.empty()));
        // 빈 대화는 평가가 쓰는 길이고, 보통 대화에 보낼 수 있는 사람은 평가 전용 사용자뿐이다.
        transactions.executeWithoutResult(status -> users.markEvaluation(dad.id(), Instant.now()));
        Long conversationId = chat.startEmpty(dad, "dad").id();

        chat.send(dad, conversationId, "  이 사진   정리해 줘 ", null);
        assertThat(conversations.findById(conversationId).orElseThrow().title()).isEqualTo("이 사진 정리해 줘");

        chat.send(dad, conversationId, "다른 이야기", null);
        assertThat(conversations.findById(conversationId).orElseThrow().title()).isEqualTo("이 사진 정리해 줘");
    }


    @Test
    @DisplayName("다른 에이전트를 고르면 거절하고, 기본 비서가 꺼졌으면 기본 대화로 보낼 때와 같은 오류다")
    void otherAgentOrDisabledPrimaryGivesSameErrorAsCreatingNewConversation() {
        CurrentUser dad = member("dad@example.com");
        CurrentUser kid = member("kid@example.com");
        agentOf(kid, "kid");
        // dad 의 첫 에이전트라 기본 비서다
        Agent off = agentOf(dad, "off");
        off.changeAccess(false, AgentVisibility.PRIVATE, dad.id());
        agents.save(off);

        assertThatThrownBy(() -> chat.startEmpty(dad, "kid"))
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertSameCode(
            () -> chat.startEmpty(dad, null), () -> chat.send(dad, null, "안녕", null), ErrorCode.AGENT_DISABLED);
        assertThat(chat.conversationsOf(dad, null, 100).items()).isEmpty();
    }


    private CurrentUser member(String email) {
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private Agent agentOf(CurrentUser owner, String code) {
        Agent saved = primaries.make(owner, agents.save(Agent.of(
            code,
            code,
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            owner.id())));
        return saved;
    }


    private static void assertSameCode(Runnable empty, Runnable firstMessage, ErrorCode expected) {
        assertThatThrownBy(empty::run)
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(expected));
        assertThatThrownBy(firstMessage::run)
            .isInstanceOfSatisfying(
                ApiException.class, ex -> assertThat(ex.code()).isEqualTo(expected));
    }
}

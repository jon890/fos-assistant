package com.bifos.assistant.chat;

import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.dto.ChatTurn;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@BackendIntegrationTest
class ConversationManageTest {

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    PrimaryAgents primaryAgents;

    @Autowired
    ChatService chat;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    AgentRepository agents;

    @Autowired
    MemoryRepository memories;

    @Autowired
    AppUserRepository users;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    HermesRunsClient hermes;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void reset() {
        stub().reset();
        executionEvents.deleteAll();
        executions.deleteAll();
        messages.deleteAll();
        conversations.deleteAll();
        agents.deleteAll();
        memories.deleteAll();
        users.deleteAll();
    }


    private CurrentUser member(String name) {
        AppUser user = users.save(AppUser.of(name + "@example.com", name, 1L, UserRole.MEMBER));
        primaries.make(user, agents.save(Agent.of(
            name,
            name,
            name,
            "http://agent-runtime.test/p/" + name,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id())));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    /** 보통 대화를 이어 쓸 수 있는 평가 전용 사용자다. 지우기처럼 보관함 대화에 기대는 흐름을 볼 때 쓴다. */
    private CurrentUser evaluationMember(String name) {
        CurrentUser user = member(name);
        transactions.executeWithoutResult(status -> users.markEvaluation(user.id(), Instant.now()));
        return user;
    }


    /** 보관함에 남은 지난 대화 하나를 둔다. 사람이 보낸 글로는 이제 기본 대화만 생긴다. */
    private Long archived(CurrentUser user, String title) {
        Long primaryId = primaryAgents.of(user).orElseThrow().id();
        return conversations.save(Conversation.startedBy(user.id(), title, primaryId, Instant.now())).id();
    }


    private void successfulAnswer() {
        stub().willReturn(HermesRunResult.of(
            "run-one", "session-one", "completed", "답", "example-model-large", "anthropic", TokenUsage.empty()));
    }


    private static void notFound(Runnable action) {
        assertThatThrownBy(action::run)
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND);
    }


    @Test
    @DisplayName("이름 바꾸기는 지난 대화에서도 거절하고 제목을 바꾸지 않는다")
    void renameIsRefusedForEveryConversation() {
        CurrentUser dad = member("manage-dad");
        Long id = archived(dad, "첫 질문");

        assertThatThrownBy(() -> chat.rename(dad, id))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(conversations.findById(id).orElseThrow().title()).isEqualTo("첫 질문");
    }


    @Test
    @DisplayName("지운 대화는 읽거나 이어 보낼 수 없지만 실행은 남는다")
    void deletedConversationCannotBeReadOrContinuedButRunsRemain() {
        CurrentUser dad = evaluationMember("manage-dad");
        successfulAnswer();
        ChatTurn turn = chat.send(dad, chat.startEmpty(dad, null).id(), "첫 질문", "manage-dad");
        chat.delete(dad, turn.conversationId());

        assertThat(chat.conversationsOf(dad, null, 100).items()).isEmpty();
        notFound(() -> chat.history(dad, turn.conversationId(), MessageCursor.ALL).messages());
        notFound(() -> chat.send(dad, turn.conversationId(), "이어 보내기", "manage-dad"));
        assertThat(executions.findById(turn.executionId())).isPresent();
    }


    @Test
    @DisplayName("남의 대화는 이름을 바꾸거나 지울 수 없다")
    void othersConversationCannotBeRenamedOrDeleted() {
        CurrentUser dad = member("manage-dad");
        CurrentUser kid = member("manage-kid");
        Long id = archived(dad, "첫 질문");

        notFound(() -> chat.rename(kid, id));
        notFound(() -> chat.delete(kid, id));
        assertThat(chat.conversationsOf(dad, null, 100).items()).singleElement();
    }


    @Test
    @DisplayName("스트림은 실행을 만들자마자 번호를 보낸다")
    void streamSendsRunIdAsSoonAsRunIsCreated() {
        CurrentUser dad = member("manage-dad");
        successfulAnswer();
        List<ChatEvent> events = new ArrayList<>();
        chat.stream(dad, null, "첫 질문", "manage-dad", events::add);

        assertThat(events.getFirst().type()).isEqualTo("started");
        ChatEvent started = events.getFirst();
        ChatEvent done = events.getLast();
        assertThat(started.conversationId()).isEqualTo(done.conversationId());
        assertThat(started.executionId()).isEqualTo(done.executionId());
    }


    @Test
    @DisplayName("provider가 막혀 실패해도 실패한 실행의 번호를 보낸다")
    void sendsFailedRunIdEvenWhenProviderBlockedFailure() {
        CurrentUser dad = member("manage-dad");
        stub().willReturn(new HermesRunResult(
            "run-blocked",
            null,
            "failed",
            null,
            "example-model-large",
            "anthropic",
            HermesRunResult.PROVIDER_AUTH_FAILED_PREFIX + " no account",
            TokenUsage.empty()));
        List<ChatEvent> events = new ArrayList<>();

        assertThatThrownBy(() -> chat.stream(dad, null, "첫 질문", "manage-dad", events::add))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.PROVIDER_BLOCKED);
        assertThat(events).singleElement().satisfies(started -> {
            assertThat(started.type()).isEqualTo("started");
            assertThat(executions.findById(started.executionId()).orElseThrow().status())
                .isEqualTo(ExecutionStatus.FAILED);
        });
    }


    @Test
    @DisplayName("실행 도중 지워도 끝난 뒤에 남는다")
    void deleteDuringRunSurvivesAfterRunEnds() {
        CurrentUser dad = evaluationMember("manage-dad");
        successfulAnswer();
        Long deletedId = chat.send(dad, chat.startEmpty(dad, null).id(), "첫 질문", "manage-dad").conversationId();
        stub().willReturn(HermesRunResult.of(
            "run-two", "session-two", "completed", "둘째 답", "example-model-large", "anthropic", TokenUsage.empty()));
        stub().beforeAwait(() -> chat.delete(dad, deletedId));
        chat.send(dad, deletedId, "이어 보내기", "manage-dad");
        assertThat(conversations.findById(deletedId).orElseThrow().deletedAt()).isNotNull();
        assertThat(conversations.findById(deletedId).orElseThrow().hermesSessionId())
            .isEqualTo("session-two");
    }
}

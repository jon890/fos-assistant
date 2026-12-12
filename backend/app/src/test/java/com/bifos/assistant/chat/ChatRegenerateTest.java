package com.bifos.assistant.chat;

import org.springframework.jdbc.core.JdbcTemplate;
import com.bifos.assistant.chat.conversation.application.dto.MessageCursor;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.MessageView;
import com.bifos.assistant.chat.turn.presentation.MessageHistoryViews;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.artifact.application.ArtifactService;
import com.bifos.assistant.chat.artifact.application.WorkFolderNotice;
import com.bifos.assistant.chat.turn.application.dto.AskFormat;
import com.bifos.assistant.chat.turn.application.dto.TaskStepsGuide;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.turn.application.dto.ChatEvent;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.attachment.infra.AttachmentStore;
import com.bifos.assistant.chat.attachment.infra.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.user.infra.GroupSettingRepository;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesModelCatalog;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.infra.HermesModelClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConversationTierChoice;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.worktree.application.WorkTreeSection;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

@BackendIntegrationTest
class ChatRegenerateTest {

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;
    /** 결과물 폴더 단락의 문구는 {@code ArtifactTest} 가 글자 그대로 견준다. 여기서는 그 단락을 받아 쓴다. */
    @Autowired
    ArtifactService artifactService;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ChatAttachmentRepository attachmentRows;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AttachmentService attachments;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository executionEvents;

    @Autowired
    MemoryRepository memories;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    AttachmentStore store;

    @Autowired
    ModelSettingStore settings;

    @Autowired
    GroupSettingRepository groupSettings;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    HermesModelClient modelClient;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    MessageHistoryViews historyViews;


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }


    @BeforeEach
    void reset() {
        stub().reset();
        executionEvents.deleteAll();
        executions.deleteAll();
        attachmentRows.deleteAll();
        messages.deleteAll();
        agents.deleteAll();
        memories.deleteAll();
        users.deleteAll();
    }


    @AfterEach
    void clearModelSetting() {
        // 칸 정의는 그룹 설정 줄이라 같은 그룹을 쓰는 다른 검사에 남는다.
        ConversationTierChoice.clear(groupSettings, transactions, 1L);
    }


    @Test
    @DisplayName("마지막 답을 다시 만들면 이전 답을 가리키고 질문은 늘지 않는다")
    void regeneratingLastReplyPointsToPreviousReplyAndAddsNoQuestion() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturnInOrder(result("first", "첫 답"), result("second", "새 답"));

        Long conversationId = chat.send(dad, null, "원래 질문", "dad").conversationId();
        List<ChatEvent> events = new ArrayList<>();
        chat.regenerate(dad, conversationId, events::add);

        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversationId);
        assertThat(history)
            .extracting(ChatMessage::role)
            .containsExactly(MessageRole.USER, MessageRole.ASSISTANT, MessageRole.ASSISTANT);
        assertThat(history.getLast().replacesMessageId())
            .isEqualTo(history.get(1).id());
        // 다시 생성도 같은 결과물 폴더 단락을 붙인 같은 질문을 보낸다.
        String expected = artifactService.agentPreamble(
            conversations.findById(conversationId).orElseThrow(), false) + WorkFolderNotice.UNREADABLE + "원래 질문";
        assertThat(stub().received()).extracting(HermesRunCommand::input).containsExactly(expected, expected);
        assertThat(stub().received().getLast().instructions())
            .contains("사용자가 바로 앞 질문에 대한 답을 다시 받기를 원한다. 앞의 답을 되풀이하지 말고 새로 답한다.\n\n" + TaskStepsGuide.GUIDE
                + "\n\n" + WorkTreeSection.TITLE);
        assertThat(events.getLast().type()).isEqualTo("done");
    }


    @Test
    @DisplayName("대기 글 둘로 만든 질문의 답을 다시 만들면 같은 합친 글이 가고 질문의 경계는 그대로 이력에 남는다")
    void regeneratingAnswerOfSplitQuestionResendsMergedTextAndKeepsParts() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturnInOrder(result("first", "첫 답"), result("second", "새 답"));
        Long conversationId = chat.send(dad, null, "창가로\n\n2명", "dad").conversationId();
        Long questionId = messages.findByConversationIdOrderByIdAsc(conversationId).getFirst().id();
        SentParts parts = new SentParts(List.of(
            new SentParts.Part(1L, 3, Instant.parse("2026-12-03T01:00:00Z")),
            new SentParts.Part(2L, 2, Instant.parse("2026-12-03T01:00:05Z"))));
        // 대기 줄로 연 turn 이 적는 칸을 그대로 적는다. 엔티티는 저장한 뒤 이 칸을 고치지 않는다.
        jdbc.update("update chat_message set sent_parts = ? where id = ?", parts.encode(), questionId);

        chat.regenerate(dad, conversationId, event -> {
        });

        String expected = artifactService.agentPreamble(
            conversations.findById(conversationId).orElseThrow(), false) + WorkFolderNotice.UNREADABLE + "창가로\n\n2명";
        assertThat(stub().received()).extracting(HermesRunCommand::input).containsExactly(expected, expected);
        List<MessageView> views = historyViews.of(
            dad, conversationId, chat.history(dad, conversationId, MessageCursor.ALL).messages());
        assertThat(views).extracting(MessageView::role).containsExactly("USER", "ASSISTANT", "ASSISTANT");
        assertThat(views.getFirst().parts()).as("질문 행의 경계").isEqualTo(parts.parts());
        assertThat(views.get(1).parts()).isNull();
    }


    @Test
    @DisplayName("다시 생성이 실패하면 이전 답 뒤에 새 메시지를 남기지 않는다")
    void leavesNoNewMessageAfterPreviousReplyWhenRegenerationFails() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(result("first", "첫 답"));
        Long conversationId = chat.send(dad, null, "질문", "dad").conversationId();
        stub().willReturn(new HermesRunResult(
            "failed", "session", "failed", "", null, null, "failed", TokenUsage.empty()));

        assertThatThrownBy(() -> chat.regenerate(dad, conversationId, event -> {
        }))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.HERMES_RUN_FAILED);

        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId)).hasSize(2);
    }


    @Test
    @DisplayName("답 없는 질문을 다시 시도하면 답은 새로 생기고 판을 가리키지 않는다")
    void retryingUnansweredQuestionCreatesReplyWithoutPointingToVersion() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturn(new HermesRunResult(
            "failed", "session", "failed", "", null, null, "failed", TokenUsage.empty()));
        Long conversationId;
        try {
            conversationId = chat.send(dad, null, "질문", "dad").conversationId();
        } catch (ApiException ex) {
            conversationId = messages.findAll().getFirst().conversationId();
        }
        stub().willReturn(result("retry", "새 답"));

        chat.regenerate(dad, conversationId, event -> {
        });

        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(conversationId);
        assertThat(history).hasSize(2);
        assertThat(history.getLast().replacesMessageId()).isNull();
        assertThat(stub().received().getLast().instructions())
            .contains("GFM", "| --- | --- |")
            .contains(AskFormat.GUIDE + "\n\n" + TaskStepsGuide.GUIDE + "\n\n" + WorkTreeSection.TITLE)
            .contains(WorkTreeSection.EMPTY + "\n\n오늘은 ");
    }


    @Test
    @DisplayName("빈 대화는 다시 만들 답이 없다")
    void emptyConversationHasNoReplyToRegenerate() {
        CurrentUser dad = member("dad@example.com", "dad");
        Agent agent = agents.findByCode("dad").orElseThrow();
        Conversation conversation = conversations.save(Conversation.startedBy(dad.id(), "", agent.id(), Instant.now()));

        assertThatThrownBy(() -> chat.regenerate(dad, conversation.id(), event -> {
        }))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.MESSAGE_NOT_LATEST);
    }


    @Test
    @DisplayName("다른 사용자의 대화는 없는 대화처럼 거절한다")
    void rejectsOtherUsersConversationAsMissing() {
        CurrentUser dad = member("dad@example.com", "dad");
        CurrentUser mom = member("mom@example.com", "mom");
        stub().willReturn(result("first", "첫 답"));
        Long conversationId = chat.send(dad, null, "질문", "dad").conversationId();

        assertThatThrownBy(() -> chat.regenerate(mom, conversationId, event -> {
        }))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND);
    }


    @Test
    @DisplayName("다시 생성은 대화가 기억한 Hermes session을 이어서 쓴다")
    void regenerationContinuesHermesSessionRememberedByConversation() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturnInOrder(
            HermesRunResult.of(
                "first", "shared-session", "completed", "첫 답", "model", "provider", TokenUsage.empty()),
            HermesRunResult.of(
                "second",
                "shared-session",
                "completed",
                "새 답",
                "model",
                "provider",
                TokenUsage.empty()));
        Long conversationId = chat.send(dad, null, "질문", "dad").conversationId();

        chat.regenerate(dad, conversationId, event -> {
        });

        assertThat(stub().received().getLast().sessionId()).isEqualTo("shared-session");
    }


    @Test
    @DisplayName("칸을 고른 대화에서 다시 생성하면 요청에 그 칸의 선택이 실린다")
    void regeneratingInConversationWithChosenTierCarriesChoiceInRequest() {
        CurrentUser dad = member("dad@example.com", "dad");
        HermesModelCatalog catalog = new HermesModelCatalog(
            "nvidia",
            "example-model-small",
            List.of(new HermesModelCatalog.Provider("nvidia", "nvidia", List.of("example-model-small"), Map.of())));
        when(modelClient.readCatalog(anyString(), anyString())).thenReturn(catalog);
        when(modelClient.readCatalog(anyString(), anyString(), anyBoolean())).thenReturn(catalog);
        stub().willReturnInOrder(result("first", "첫 답"), result("second", "새 답"));
        Long conversationId = chat.send(dad, null, "질문", "dad").conversationId();
        ConversationTierChoice.defineAndChoose(
            settings, conversations, transactions, dad.groupId(), dad.id(), conversationId,
            ModelTier.HIGH, new ModelChoice("nvidia", "example-model-small", "high"));

        chat.regenerate(dad, conversationId, event -> {
        });

        assertThat(stub().received()).hasSize(2);
        assertThat(stub().received().getFirst().model()).as("고르기 전 보내기의 모델").isNull();
        assertThat(stub().received().getLast()).satisfies(command -> {
            assertThat(command.provider()).isEqualTo("nvidia");
            assertThat(command.model()).isEqualTo("example-model-small");
            assertThat(command.reasoningEffort()).isEqualTo("high");
        });
    }


    @Test
    @DisplayName("지운 대화에서는 다시 생성을 거절한다")
    void rejectsRegenerationInDeletedConversation() {
        CurrentUser dad = member("dad@example.com", "dad");
        // 지울 수 있고 보낼 수도 있는 대화는 평가 전용 사용자의 보통 대화뿐이다.
        transactions.executeWithoutResult(status -> users.markEvaluation(dad.id(), Instant.now()));
        stub().willReturn(result("first", "첫 답"));
        Long conversationId = chat.send(dad, chat.startEmpty(dad, null).id(), "질문", "dad").conversationId();
        chat.delete(dad, conversationId);

        assertThatThrownBy(() -> chat.regenerate(dad, conversationId, event -> {
        }))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND);
    }


    @Test
    @DisplayName("도는 재생성 중에는 둘째 재생성을 거절한다")
    void rejectsSecondRegenerationWhileOneIsRunning() throws Exception {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturnInOrder(result("first", "첫 답"), result("regenerated", "새 답"));
        Long conversationId = chat.send(dad, null, "질문", "dad").conversationId();
        CountDownLatch awaiting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        stub().beforeAwait(() -> {
            awaiting.countDown();
            try {
                assertThat(release.await(1, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
        });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> first = executor.submit(() -> chat.regenerate(dad, conversationId, event -> {
            }));
            assertThat(awaiting.await(1, TimeUnit.SECONDS)).isTrue();

            assertThatThrownBy(() -> chat.regenerate(dad, conversationId, event -> {
            }))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.CONVERSATION_BUSY);

            release.countDown();
            first.get(1, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
        assertThat(messages.findByConversationIdOrderByIdAsc(conversationId))
            .filteredOn(message -> message.role() == MessageRole.ASSISTANT)
            .hasSize(2);
    }


    @Test
    @DisplayName("도는 turn이 있는 대화는 재생성을 거절하고 새 실행을 만들지 않는다")
    void rejectsRegenerationWhileTurnRunsAndCreatesNoNewRun() throws Exception {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturnInOrder(result("first", "첫 답"), result("running", "새 답"));
        Long conversationId = chat.send(dad, null, "질문", "dad").conversationId();
        CountDownLatch awaiting = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        stub().beforeAwait(() -> {
            awaiting.countDown();
            try {
                assertThat(release.await(1, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AssertionError(ex);
            }
        });
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> running = executor.submit(() -> chat.send(dad, conversationId, "다음 질문", null));
            assertThat(awaiting.await(1, TimeUnit.SECONDS)).isTrue();
            long executionCount = executions.count();

            assertThatThrownBy(() -> chat.regenerate(dad, conversationId, event -> {
            }))
                .isInstanceOf(ApiException.class)
                .extracting(ex -> ((ApiException)ex).code())
                .isEqualTo(ErrorCode.CONVERSATION_BUSY);
            assertThat(executions.count()).isEqualTo(executionCount);

            release.countDown();
            running.get(1, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }


    @Test
    @DisplayName("다시 생성을 거듭하면 새 답이 직전 답을 가리킨다")
    void repeatedRegenerationPointsNewReplyToPreviousOne() {
        CurrentUser dad = member("dad@example.com", "dad");
        stub().willReturnInOrder(result("first", "첫 답"), result("second", "둘째 답"), result("third", "셋째 답"));
        Long conversationId = chat.send(dad, null, "질문", "dad").conversationId();
        chat.regenerate(dad, conversationId, event -> {
        });
        chat.regenerate(dad, conversationId, event -> {
        });

        List<ChatMessage> answers = messages.findByConversationIdOrderByIdAsc(conversationId).stream()
            .filter(message -> message.role() == MessageRole.ASSISTANT)
            .toList();
        assertThat(answers).hasSize(3);
        assertThat(answers.get(2).replacesMessageId()).isEqualTo(answers.get(1).id());
    }


    private static byte[] png() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(8, 6, BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }


    private CurrentUser member(String email, String profileName) {
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        primaries.make(user, agents.save(Agent.of(
            profileName,
            profileName,
            profileName,
            "http://agent-runtime.test/p/" + profileName,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            user.id())));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private static HermesRunResult result(String runId, String output) {
        return HermesRunResult.of(runId, "session", "completed", output, "model", "provider", TokenUsage.empty());
    }
}

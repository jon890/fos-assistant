package com.bifos.assistant.chat;

import com.bifos.assistant.chat.conversation.application.MessagePages;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.turn.presentation.MessageHistoryViews;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.chat.artifact.application.ArtifactPutFiles;
import com.bifos.assistant.chat.artifact.application.GeneratedImageService;
import com.bifos.assistant.chat.delivery.application.AutoTurnNoticeStatuses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.dto.ConversationPage;
import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.conversation.application.SourceReadSummaries;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.presentation.ChatController;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.ConversationPageView;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.ConversationView;
import com.bifos.assistant.chat.turn.presentation.ChatEventStreams;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.application.UserDisplayNameService;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 대화 목록을 cursor 로 쪽마다 읽는 동작을 본다. */
@BackendIntegrationTest
class ConversationPagingTest {

    @Autowired
    ResultDeliveryRecorder resultDeliveries;

    @Autowired
    MessagePages messagePages;

    private static final Instant BASE = Instant.parse("2026-01-01T00:00:00Z");

    @Autowired
    ConversationEntry conversationEntry;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatService chat;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ConversationWriter conversationWriter;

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
    AgentService agentService;

    @Autowired
    ConversationAccess access;


    @BeforeEach
    void reset() {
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


    /** 대화를 만들고 바뀐 시각을 정한다. 같은 시각을 주면 id 가 순서를 정한다. */
    private Conversation started(CurrentUser user, long secondsAfterBase) {
        Conversation made = chat.startEmpty(user, user.displayName());
        conversationWriter.touchSession(made.id(), null, BASE.plusSeconds(secondsAfterBase));
        return conversations.findById(made.id()).orElseThrow();
    }


    private static List<Long> ids(ConversationPage page) {
        return page.items().stream().map(Conversation::id).toList();
    }


    @Test
    @DisplayName("쪽을 이어 읽으면 겹치거나 빠지는 줄 없이 최근 것부터 모두 나온다")
    void walksEveryConversationOnceInRecencyOrder() {
        CurrentUser dad = member("paging-dad");
        List<Long> expected = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            expected.addFirst(started(dad, i).id());
        }

        List<Long> seen = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            ConversationPage page = chat.conversationsOf(dad, cursor, 3);
            seen.addAll(ids(page));
            cursor = page.nextCursor();
            pages++;
        } while (cursor != null);

        assertThat(seen).containsExactlyElementsOf(expected);
        assertThat(pages).isEqualTo(3);
    }


    @Test
    @DisplayName("바뀐 시각이 같으면 id 가 큰 줄이 앞에 오고 쪽 경계에서도 빠지지 않는다")
    void sameUpdatedAtIsOrderedByIdAcrossPageBoundary() {
        CurrentUser dad = member("paging-dad");
        Long first = started(dad, 10).id();
        Long second = started(dad, 10).id();
        Long third = started(dad, 10).id();

        ConversationPage head = chat.conversationsOf(dad, null, 2);
        ConversationPage tail = chat.conversationsOf(dad, head.nextCursor(), 2);

        assertThat(ids(head)).containsExactly(third, second);
        assertThat(ids(tail)).containsExactly(first);
        assertThat(tail.nextCursor()).isNull();
    }


    @Test
    @DisplayName("딱 한 쪽만큼이면 다음 쪽이 없다고 알린다")
    void exactlyOnePageHasNoNextCursor() {
        CurrentUser dad = member("paging-dad");
        started(dad, 1);
        started(dad, 2);

        assertThat(chat.conversationsOf(dad, null, 2).nextCursor()).isNull();
    }


    @Test
    @DisplayName("지운 대화와 남의 대화는 쪽에 나오지 않는다")
    void excludesDeletedAndOthersConversations() {
        CurrentUser dad = member("paging-dad");
        CurrentUser kid = member("paging-kid");
        Long kept = started(dad, 1).id();
        Long deleted = started(dad, 2).id();
        started(kid, 3);
        chat.delete(dad, deleted);

        assertThat(ids(chat.conversationsOf(dad, null, 10))).containsExactly(kept);
    }


    @Test
    @DisplayName("목록에서 숨긴 대화는 첫 쪽과 다음 쪽 어디에도 나오지 않고 숨김을 풀면 다시 나온다")
    void excludesHiddenConversationFromEveryPageUntilShown() {
        CurrentUser dad = member("paging-dad");
        Long oldest = started(dad, 1).id();
        Long hidden = started(dad, 2).id();
        Long newest = started(dad, 3).id();
        assertThat(conversationWriter.hideFromList(hidden, BASE.plusSeconds(10)))
            .as("숨긴 대화 수")
            .isEqualTo(1);

        ConversationPage all = chat.conversationsOf(dad, null, 10);
        ConversationPage head = chat.conversationsOf(dad, null, 1);
        ConversationPage tail = chat.conversationsOf(dad, head.nextCursor(), 1);

        assertThat(ids(all)).as("숨긴 뒤 첫 쪽").containsExactly(newest, oldest);
        assertThat(ids(head)).as("한 줄씩 읽은 첫 쪽").containsExactly(newest);
        assertThat(ids(tail)).as("한 줄씩 읽은 다음 쪽").containsExactly(oldest);
        assertThat(tail.nextCursor()).as("다음 쪽 뒤의 cursor").isNull();

        assertThat(conversationWriter.showInList(hidden)).as("숨김을 푼 대화 수").isEqualTo(1);

        assertThat(ids(chat.conversationsOf(dad, null, 10))).as("숨김을 푼 뒤 첫 쪽").containsExactly(newest, hidden, oldest);
    }


    @Test
    @DisplayName("한 쪽의 크기는 상한을 넘지 않고 1 보다 작아지지 않는다")
    void limitIsClamped() {
        CurrentUser dad = member("paging-dad");
        for (int i = 0; i < ChatService.MAX_CONVERSATION_PAGE + 2; i++) {
            started(dad, i);
        }

        assertThat(chat.conversationsOf(dad, null, 100_000).items()).hasSize(ChatService.MAX_CONVERSATION_PAGE);
        assertThat(chat.conversationsOf(dad, null, 0).items()).hasSize(1);
    }


    @Test
    @DisplayName("목록 응답의 한 줄은 보통 대화이면 purpose 가 CHAT 이다")
    void listResponseCarriesChatPurpose() {
        CurrentUser dad = member("paging-dad");
        Long started = started(dad, 1).id();
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenReturn(dad);
        ChatController controller = new ChatController(
            chat, currentUser, agentService, access, new ChatEventStreams(Duration.ofSeconds(20)), mock(ModelTierService.class), List.of(), conversationEntry, new MessageHistoryViews(chat, new UserDisplayNameService(users), mock(SourceReadSummaries.class), new AutoTurnNoticeStatuses(List.of()), mock(GeneratedImageService.class), mock(ArtifactPutFiles.class), mock(NotificationService.class), resultDeliveries, messagePages));

        ConversationPageView page = controller.conversations(null, 10);

        assertThat(page.items()).extracting(ConversationView::purpose).containsExactly(ConversationPurpose.CHAT);
        assertThat(conversations.findById(started).orElseThrow().publicId())
            .isEqualTo(page.items().getFirst().id());
    }


    @Test
    @DisplayName("읽을 수 없는 cursor 는 VALIDATION_FAILED 다")
    void rejectsMalformedCursor() {
        CurrentUser dad = member("paging-dad");

        assertThatThrownBy(() -> chat.conversationsOf(dad, "not-a-cursor", 10))
            .isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }
}

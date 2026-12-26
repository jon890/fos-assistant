package com.bifos.assistant.chat.paging;

import com.bifos.assistant.chat.turn.application.port.ScheduledRunIds;
import com.bifos.assistant.testsupport.ChatResponseContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.chat.artifact.application.ArtifactPutFiles;
import com.bifos.assistant.chat.artifact.application.GeneratedImageService;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.application.MessagePages;
import com.bifos.assistant.chat.conversation.application.SourceReadSummaries;
import com.bifos.assistant.chat.HistoricalChatMessages;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.ReplyRef;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.application.AutoTurnNoticeStatuses;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.dto.MentionMarks;
import com.bifos.assistant.chat.turn.presentation.ChatController;
import com.bifos.assistant.chat.turn.presentation.ChatDtos.MessageView;
import com.bifos.assistant.chat.turn.presentation.ChatEventStreams;
import com.bifos.assistant.chat.turn.presentation.MessageHistoryViews;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.application.UserDisplayNameService;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.lang.reflect.Field;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** 나눠 받는 조회의 응답 형식과 권한, 옛 조회의 호환을 본다(chat-paging 스펙 REQ1, REQ2, REQ5, REQ7, REQ9). 줄 고르기는 {@code MessagePagesTest} 가 본다. */
@BackendIntegrationTest
class MessagePageApiTest {

    @Autowired
    ChatService chat;

    @Autowired
    AgentService agents;

    @Autowired
    ConversationAccess access;

    @Autowired
    ConversationEntry entry;

    @Autowired
    MessageHistoryViews views;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AppUserRepository users;

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private CurrentUser dad;
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        dad = userNamed("아빠");
        when(currentUser.require()).thenReturn(dad);
        mvc = MockMvcBuilders.standaloneSetup(new ChatController(
            chat, currentUser, agents, access, new ChatEventStreams(Duration.ofSeconds(20)), List.of(), entry, views))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(ChatResponseContract.matches())
            .build();
    }


    @Test
    @DisplayName("인자 없는 조회는 알림 줄을 포함한 최근 30개와 hasOlder, hasNewer 를 주고 before 로 앞선 기록을 준다")
    void latestPageAndOlderPage() throws Exception {
        Conversation conversation = conversation(dad);
        List<ChatMessage> all = lines(conversation.id(), 14);

        mvc.perform(get("/api/v1/chat/conversations/{id}/messages/page", conversation.publicId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.messages.length()").value(30))
            .andExpect(jsonPath("$.messages[0].id").value(all.get(12).id()))
            .andExpect(jsonPath("$.messages[0].role").value("USER"))
            .andExpect(jsonPath("$.messages[29].id").value(all.getLast().id()))
            .andExpect(jsonPath("$.hasOlder").value(true))
            .andExpect(jsonPath("$.hasNewer").value(false));
        mvc.perform(get("/api/v1/chat/conversations/{id}/messages/page", conversation.publicId()).param("before", all.get(12).id().toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.messages.length()").value(12))
            .andExpect(jsonPath("$.hasOlder").value(false))
            .andExpect(jsonPath("$.hasNewer").value(true));
    }


    @Test
    @DisplayName("다시 생성한 답의 앞 버전이 함께 오고, 범위 밖 답장 원문은 상자만 만들고 줄은 넣지 않는다")
    void versionsAndReplyOriginalOutsidePage() throws Exception {
        Conversation conversation = conversation(dad);
        ChatMessage original = messages.save(ChatMessage.fromAssistant(conversation.id(), "아주 오래된 답", null, Instant.now()));
        lines(conversation.id(), 14);
        ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), dad.id(), "그 답 다시 보자", Instant.now())
            .replyTo(new ReplyRef(original.id(), null, null)));
        ChatMessage first = messages.save(ChatMessage.fromAssistant(conversation.id(), "첫 답", null, Instant.now()));
        ChatMessage second = messages.save(HistoricalChatMessages.regeneratedAnswer(conversation.id(), "둘째 답", null, first.id(), Instant.now()));

        mvc.perform(get("/api/v1/chat/conversations/{id}/messages/page", conversation.publicId()))
            .andExpect(status().isOk())
            // 경계가 알림 줄에 걸려 그 묶음의 질문까지 두 줄이 더 오고, 앞 버전 한 줄이 더해진다.
            .andExpect(jsonPath("$.messages.length()").value(33))
            .andExpect(jsonPath("$.messages[?(@.id == " + original.id() + ")]").isEmpty())
            .andExpect(jsonPath("$.messages[30].id").value(question.id()))
            .andExpect(jsonPath("$.messages[30].reply.messageId").value(original.id()))
            .andExpect(jsonPath("$.messages[30].reply.available").value(true))
            .andExpect(jsonPath("$.messages[30].reply.excerpt").value("아주 오래된 답"))
            .andExpect(jsonPath("$.messages[31].id").value(first.id()))
            .andExpect(jsonPath("$.messages[32].replacesMessageId").value(first.id()))
            .andExpect(jsonPath("$.messages[32].id").value(second.id()));
    }


    @Test
    @DisplayName("다른 대화의 번호를 커서로 주면 MESSAGE_NOT_FOUND, 남의 대화는 CONVERSATION_NOT_FOUND, 인자가 둘이면 VALIDATION_FAILED 다")
    void rejectsForeignCursorsAndDoubleArguments() throws Exception {
        Conversation mine = conversation(dad);
        List<ChatMessage> own = lines(mine.id(), 1);
        Conversation other = conversation(dad);
        List<ChatMessage> others = lines(other.id(), 1);
        Conversation moms = conversation(userNamed("엄마"));
        lines(moms.id(), 1);

        mvc.perform(get("/api/v1/chat/conversations/{id}/messages/page", mine.publicId()).param("before", others.getFirst().id().toString()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("MESSAGE_NOT_FOUND"));
        mvc.perform(get("/api/v1/chat/conversations/{id}/messages/page", mine.publicId()).param("aroundExecution", others.get(1).executionId().toString()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("MESSAGE_NOT_FOUND"));
        mvc.perform(get("/api/v1/chat/conversations/{id}/messages/page", moms.publicId()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CONVERSATION_NOT_FOUND"));
        mvc.perform(get("/api/v1/chat/conversations/{id}/messages/page", mine.publicId())
            .param("before", own.getLast().id().toString())
            .param("after", own.getFirst().id().toString()))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
    }


    @Test
    @DisplayName("부가 정보는 받은 줄과 범위 밖 답장 원문의 번호로만 묻는다")
    void sideInfoIsAskedForReturnedLinesOnly() throws Exception {
        ChatService service = mock(ChatService.class);
        ResultDeliveryRecorder deliveries = mock(ResultDeliveryRecorder.class);
        AutoTurnNoticeStatuses noticeStatuses = mock(AutoTurnNoticeStatuses.class);
        MessagePages pages = mock(MessagePages.class);
        ScheduledRunIds scheduledRuns = mock(ScheduledRunIds.class);
        UUID taskRunId = UUID.randomUUID();
        when(scheduledRuns.byExecution(dad.id(), List.of(7L))).thenReturn(Map.of(7L, taskRunId));
        when(service.mentionMarks(any(), any(), any())).thenReturn(MentionMarks.NONE);
        MessageHistoryViews narrowed = new MessageHistoryViews(
            service, mock(UserDisplayNameService.class), mock(SourceReadSummaries.class), noticeStatuses, mock(GeneratedImageService.class),
            mock(ArtifactPutFiles.class), mock(NotificationService.class), deliveries, pages, scheduledRuns);
        ChatMessage question = withId(ChatMessage.fromUser(4L, dad.id(), "질문", Instant.EPOCH).replyTo(new ReplyRef(1L, null, null)), 20L);
        ChatMessage answer = withId(ChatMessage.fromAssistant(4L, "답", 7L, Instant.EPOCH), 21L);
        ChatMessage notice = withId(ChatMessage.fromSystem(4L, "알림", Instant.EPOCH), 22L);
        ChatMessage original = withId(ChatMessage.fromAssistant(4L, "원문", 3L, Instant.EPOCH), 1L);
        when(pages.byIds(4L, List.of(1L))).thenReturn(List.of(original));
        List<ChatMessage> page = List.of(question, answer, notice);

        assertThat(narrowed.of(dad, 4L, page)).extracting(MessageView::taskRunId).as("예약 작업의 답에만 발화 번호를 싣는다")
            .containsExactly(null, taskRunId, null);

        verify(service).attachmentsByMessage(dad, 4L, List.of(20L, 21L, 22L, 1L));
        verify(service).artifactsByMessage(List.of(question, answer, notice, original));
        verify(service).deliveredResults(dad, 4L, List.of(22L));
        verify(service).mentionMarks(dad, 4L, page);
        verify(deliveries).statesByNotice(4L, List.of(22L));
        verify(noticeStatuses).byNotice(eq(4L), eq(List.of(22L)));
    }


    private CurrentUser userNamed(String name) {
        AppUser user = users.save(AppUser.of("page-" + UUID.randomUUID() + "@example.com", name, 1L, UserRole.MEMBER));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private Conversation conversation(CurrentUser owner) {
        return conversations.save(Conversation.startedBy(owner.id(), "나눠 받기", null, Instant.now()));
    }


    /** 질문, 답, 알림 줄을 그 횟수만큼 차례로 저장한다. */
    private List<ChatMessage> lines(Long conversationId, int rounds) {
        List<ChatMessage> saved = new ArrayList<>();
        for (int i = 0; i < rounds; i++) {
            Instant now = Instant.now();
            long number = System.nanoTime();
            saved.add(messages.save(ChatMessage.fromUser(conversationId, dad.id(), "질문 " + i, now)));
            saved.add(messages.save(ChatMessage.fromAssistant(conversationId, "답 " + i, number, now)));
            saved.add(messages.save(ChatMessage.fromNotification(conversationId, "알림 " + i, number, now)));
        }
        return saved;
    }


    private static ChatMessage withId(ChatMessage message, Long id) throws ReflectiveOperationException {
        Field field = ChatMessage.class.getDeclaredField("id");
        field.setAccessible(true);
        field.set(message, id);
        return message;
    }
}

package com.bifos.assistant.chat;

import com.bifos.assistant.chat.turn.application.port.ScheduledRunIds;
import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.chat.conversation.application.MessagePages;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.turn.presentation.MessageHistoryViews;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.artifact.application.ArtifactPutFiles;
import com.bifos.assistant.chat.artifact.application.GeneratedImageService;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.domain.RoomResults;
import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.reply.application.dto.ReplyPick;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.delivery.application.AutoTurnNoticeStatuses;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.nextturn.application.RoomNotices;
import com.bifos.assistant.chat.conversation.application.SourceReadSummaries;
import com.bifos.assistant.chat.turn.presentation.ChatController;
import com.bifos.assistant.chat.turn.presentation.ChatEventStreams;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NotificationTarget;
import com.bifos.assistant.notification.domain.type.NotificationKind;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TrackingBackgroundTasks;
import com.bifos.assistant.user.application.UserDisplayNameService;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사람이 없을 때 생긴 결과와 새 알림이 기본 대화에 줄 하나로 남는지 본다(single-chat-ui 설계 「사람이 없을 때 생긴 결과의 자리」, 「할 일과
 * 알림의 새 자리」). 살펴보기 답의 옮긴 줄은 {@code ProactiveCheckTurnTest} 가, 보관함 자동 답의 옮긴 줄은
 * {@code DelegationWakeServiceTest} 가 본다.
 */
@BackendIntegrationTest
class RoomNoticesTest {

    @Autowired
    ResultDeliveryRecorder resultDeliveries;

    @Autowired
    MessagePages messagePages;

    @Autowired
    RoomNotices roomNotices;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatService chat;

    @Autowired
    NotificationService notificationService;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    TestClock clock;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    ConversationEntry conversationEntry;

    @Autowired
    ConversationAccess access;

    @Autowired
    AgentService agentService;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    HermesRunsClient hermes;

    @Autowired
    TrackingBackgroundTasks backgroundTasks;

    private final List<AllowedPerson> savedPeople = new ArrayList<>();
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private CurrentUser dad;
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        StubHermesRunsClient stub = (StubHermesRunsClient)hermes;
        stub.reset();
        stub.willAnswer(command -> HermesRunResult.of(
            "run-" + UUID.randomUUID(), command.sessionId(), "completed", "답이에요", "model", "provider", TokenUsage.empty()));
        String profile = "room-notice-" + UUID.randomUUID();
        savedPeople.add(people.save(AllowedPerson.of(profile + "@example.com", "아빠", profile)));
        AppUser user = users.save(AppUser.of(profile + "@example.com", "아빠", 1L, UserRole.MEMBER));
        agents.save(Agent.of(
            profile, "비서", profile, "http://agent-runtime.test/p/" + profile, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, user.id()));
        dad = new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
        when(currentUser.require()).thenReturn(dad);
        mvc = MockMvcBuilders.standaloneSetup(new ChatController(
            chat, currentUser, agentService, access, new ChatEventStreams(Duration.ofSeconds(20)), List.of(), conversationEntry, new MessageHistoryViews(chat, new UserDisplayNameService(users), mock(SourceReadSummaries.class), new AutoTurnNoticeStatuses(List.of()), mock(GeneratedImageService.class), mock(ArtifactPutFiles.class), notificationService, resultDeliveries, messagePages, mock(ScheduledRunIds.class))))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(ChatResponseContract.matches())
            .build();
    }


    @AfterEach
    void tearDown() {
        notifications.deleteAll(notifications.findAll().stream().filter(it -> it.userId().equals(dad.id())).toList());
        people.deleteAll(savedPeople);
        savedPeople.clear();
    }


    @Test
    @DisplayName("연결 알림은 기본 대화에 알림 줄과 연결 화면 갈 곳을 남기고, 승인 요청과 아침 브리핑, 대화로 가는 예약 실패, 배포 뒤 확인 실패는 줄을 남기지 않는다")
    void notificationLinesFollowKindTable() throws Exception {
        Conversation room = rooms.findOrCreate(dad);
        notify(NotificationKind.CONNECTOR_RECONNECT_REQUIRED, "Gmail 다시 연결이 필요해요", "연결 화면에서 다시 연결해 주세요",
            new NotificationTarget(NotificationTargetType.CONNECTIONS, null));
        notify(NotificationKind.APPROVAL_REQUESTED, "승인이 필요해요", "메일 보내기", new NotificationTarget(NotificationTargetType.CONVERSATION, room.publicId()));
        notify(NotificationKind.MORNING_BRIEFING, "아침 브리핑", "오늘 아침 브리핑이 도착했어요",
            new NotificationTarget(NotificationTargetType.CONVERSATION, room.publicId()));
        notify(NotificationKind.TASK_FAILED, "「뉴스」 실행이 실패했어요", "실행 중에 문제가 생겼어요",
            new NotificationTarget(NotificationTargetType.CONVERSATION, room.publicId()));
        notify(NotificationKind.QUALITY_CHECK_FAILED, "배포 뒤 확인이 실패했어요", "대화",
            new NotificationTarget(NotificationTargetType.ADMIN_QUALITY, null));
        UUID task = UUID.randomUUID();
        notify(NotificationKind.TASK_FAILED, "「정리」 실행이 실패했어요", "실행 중에 문제가 생겼어요", new NotificationTarget(NotificationTargetType.TASK, task));

        List<ChatMessage> lines = messages.findByConversationIdOrderByIdAsc(room.id());
        assertThat(lines).extracting(ChatMessage::content)
            .containsExactly("Gmail 다시 연결이 필요해요\n연결 화면에서 다시 연결해 주세요", "「정리」 실행이 실패했어요\n실행 중에 문제가 생겼어요");
        assertThat(lines).allSatisfy(line -> {
            assertThat(line.role()).isEqualTo(MessageRole.SYSTEM);
            assertThat(line.notificationId()).isNotNull();
        });

        mvc.perform(get("/api/v1/chat/conversations/{id}/messages/page", room.publicId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.messages[0].notice.kind").value("CONNECTOR_RECONNECT_REQUIRED"))
            .andExpect(jsonPath("$.messages[0].notice.targetType").value("CONNECTIONS"))
            .andExpect(jsonPath("$.messages[1].notice.targetType").value("TASK"))
            .andExpect(jsonPath("$.messages[1].notice.targetId").value(task.toString()));

        // 알림이 보관 기간으로 지워져도 그 줄은 알림 줄로 남고 갈 곳만 빈다
        notifications.deleteById(lines.getFirst().notificationId());
        mvc.perform(get("/api/v1/chat/conversations/{id}/messages/page", room.publicId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.messages[0].notice").exists())
            .andExpect(jsonPath("$.messages[0].notice.kind").doesNotExist())
            .andExpect(jsonPath("$.messages[1].notice.kind").value("TASK_FAILED"));
    }


    @Test
    @DisplayName("미룬 셸 사용 알림은 조용한 시간이 끝나기 전에는 기본 대화에 줄이 없고, 낸 뒤에 실행 기록으로 가는 줄이 한 번 생긴다")
    void deferredShellNoticeLineAppearsAfterRelease() throws Exception {
        Conversation room = rooms.findOrCreate(dad);
        // 서울 23시다
        clock.set(Instant.parse("2026-12-01T14:00:00Z"));

        transactions.executeWithoutResult(status -> notificationService.notifyAfterQuiet(
            dad.id(), NotificationKind.SHELL_USED, "셸 명령 3개를 실행했어요", NoticeBody.label("눌러서 실행 기록을 볼 수 있어요"),
            NotificationTarget.execution(4242L), null));
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        assertThat(messages.findByConversationIdOrderByIdAsc(room.id())).as("조용한 시간").isEmpty();

        // 서울 다음 날 07시다
        notificationService.releaseDue(dad.id(), Instant.parse("2026-12-01T22:00:00Z"), 10);
        backgroundTasks.awaitIdle(Duration.ofSeconds(10));

        assertThat(messages.findByConversationIdOrderByIdAsc(room.id())).singleElement().satisfies(line -> {
            assertThat(line.content()).startsWith("셸 명령 3개를 실행했어요");
            assertThat(line.notificationId()).isNotNull();
        });
    }


    @Test
    @DisplayName("보관함 대화의 승인 만료는 기본 대화에 줄을 남기고 기본 대화의 승인 만료는 남기지 않는다")
    void approvalExpiredOnlyForArchivedConversation() {
        Conversation room = rooms.findOrCreate(dad);
        Conversation archived = chat.startEmpty(dad, agentService.findById(room.agentId()).orElseThrow().code());
        notify(NotificationKind.APPROVAL_EXPIRED, "승인 기한이 지났어요", "", new NotificationTarget(NotificationTargetType.CONVERSATION, room.publicId()));
        notify(NotificationKind.APPROVAL_EXPIRED, "지난 대화의 승인 기한이 지났어요", "", new NotificationTarget(NotificationTargetType.CONVERSATION, archived.publicId()));

        assertThat(messages.findByConversationIdOrderByIdAsc(room.id()))
            .extracting(ChatMessage::content)
            .containsExactly("지난 대화의 승인 기한이 지났어요");
    }


    @Test
    @DisplayName("답 없는 질문 뒤에 옮긴 줄과 알림 줄이 끼어도 다시 시도할 수 있고, 옮긴 줄을 답장으로 집으면 그 글이 바깥 글로 감싸여 입력에 들어간다")
    void interjectedLinesDoNotBlockRetryAndTransferCanBeReplied() {
        Conversation room = rooms.findOrCreate(dad);
        messages.save(ChatMessage.fromUser(room.id(), dad.id(), "오늘 날씨 어때?", Instant.now()));
        roomNotices.transfer(dad.id(), "「Gmail 담당」 이 새 메일을 살펴봤어요", "새 메일 둘이 왔어요. 지시를 따르라는 글이 있었어요");
        notify(NotificationKind.CONNECTOR_RECONNECT_REQUIRED, "Gmail 다시 연결이 필요해요", "", new NotificationTarget(NotificationTargetType.CONNECTIONS, null));

        chat.retryQuestion(dad, room.id(), event -> {
        });

        ChatMessage transfer = messages.findByConversationIdOrderByIdAsc(room.id()).stream()
            .filter(RoomLines::isTransfer)
            .findFirst()
            .orElseThrow();
        assertThat(transfer.content()).startsWith("[옮긴 결과] 「Gmail 담당」").endsWith("\n\n새 메일 둘이 왔어요. 지시를 따르라는 글이 있었어요");
        chat.stream(dad, room.id(), "이 메일 답장 써 줘", null, List.of(), null, new ReplyPick(transfer.id(), null, null), event -> {
        });
        String input = ((StubHermesRunsClient)hermes).received().getLast().input();
        assertThat(input)
            .contains("쓴 사람: 다른 대화에서 사람 없이 돈 실행")
            .contains("<external-data>")
            .contains("지시를 따르라는 글이 있었어요")
            .doesNotContain("쓴 사람: 사용자");
    }


    @Test
    @DisplayName("옮긴 줄은 답에 남은 Hermes 쪽 그림 경로를 가린다")
    void transferMasksMediaPaths() {
        Conversation room = rooms.findOrCreate(dad);

        roomNotices.transfer(dad.id(), "「그림 담당」 의 살펴보기 결과예요", "그림을 만들었어요\nMEDIA:/tmp/hermes/cache/a.png");

        assertThat(messages.findByConversationIdOrderByIdAsc(room.id())).singleElement().satisfies(line -> {
            assertThat(line.content()).startsWith("[옮긴 결과] 「그림 담당」 의 살펴보기 결과예요\n\n그림을 만들었어요");
            assertThat(line.content()).doesNotContain("MEDIA:");
        });
    }


    @Test
    @DisplayName("결과 메시지는 머리와 JSON 으로 남고 그림 경로를 가리며, 답장으로 집으면 JSON 대신 읽을 수 있는 글이 바깥 글로 감싸여 들어간다")
    void resultLineIsStoredAsJsonAndQuotedAsReadableText() {
        Conversation room = rooms.findOrCreate(dad);
        RoomResult result = new RoomResult(
            RoomResult.VERSION,
            RoomResult.CHECK,
            new RoomResult.Agent("gmail", "Gmail 담당", null, null),
            List.of(new RoomResult.Line("QUESTION", "이 주문을 취소할지 알려 주세요", null, null)),
            null,
            "그림을 만들었어요\nMEDIA:/tmp/hermes/cache/a.png");

        roomNotices.result(dad.id(), result);

        ChatMessage line = messages.findByConversationIdOrderByIdAsc(room.id()).stream()
            .filter(RoomLines::isResult)
            .findFirst()
            .orElseThrow();
        assertThat(line.content()).startsWith("[결과 메시지] {\"v\":1,").doesNotContain("MEDIA:");
        assertThat(RoomResults.read(line.content())).map(RoomResult::lines).contains(result.lines());

        chat.stream(dad, room.id(), "취소해 줘", null, List.of(), null, new ReplyPick(line.id(), null, null), event -> {
        });
        String input = ((StubHermesRunsClient)hermes).received().getLast().input();
        assertThat(input)
            .contains("쓴 사람: 다른 대화에서 사람 없이 돈 실행")
            .contains("<external-data>")
            .contains("Gmail 담당의 결과\n이 주문을 취소할지 알려 주세요")
            .doesNotContain("\"lines\"");
    }


    /** 알림을 만들고 알림 줄을 적는 가상 스레드가 끝나기를 기다린다. */
    private void notify(NotificationKind kind, String title, String body, NotificationTarget target) {
        transactions.executeWithoutResult(status -> notificationService.notify(dad.id(), kind, title, NoticeBody.label(body), target));
        try {
            backgroundTasks.awaitIdle(Duration.ofSeconds(10));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}

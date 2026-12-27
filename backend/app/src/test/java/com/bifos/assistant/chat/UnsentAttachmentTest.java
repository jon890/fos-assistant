package com.bifos.assistant.chat;

import com.bifos.assistant.chat.turn.application.port.ScheduledRunIds;
import com.bifos.assistant.testsupport.ChatResponseContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.artifact.application.ArtifactPutFiles;
import com.bifos.assistant.chat.artifact.application.GeneratedImageService;
import com.bifos.assistant.chat.attachment.application.AttachmentCleaner;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.attachment.config.AttachmentProperties;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.attachment.domain.UnsentAttachmentsGoneException;
import com.bifos.assistant.chat.attachment.infra.AttachmentStore;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.application.MessagePages;
import com.bifos.assistant.chat.conversation.application.SourceReadSummaries;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.delivery.application.AutoTurnNoticeStatuses;
import com.bifos.assistant.chat.delivery.application.ResultDeliveryRecorder;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.presentation.ChatController;
import com.bifos.assistant.chat.turn.presentation.ChatEventStreams;
import com.bifos.assistant.chat.turn.presentation.MessageHistoryViews;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.user.application.UserDisplayNameService;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 사용자가 올렸지만 보내지 않은 첨부를 하루 뒤 지우고, 그 첨부를 보내면 요청자에게만 어느 첨부인지 알리는지 본다(첨부 스펙 REQ6, REQ7).
 */
@BackendIntegrationTest
class UnsentAttachmentTest {

    private static final Instant UPLOADED = Instant.parse("2026-03-01T03:00:00Z");
    /** 올린 다음 날 04시 정리. 올린 지 하루가 넘었다. */
    private static final Instant NEXT_CLEANUP = Instant.parse("2026-03-02T04:00:00Z");
    private static final byte[] IMAGE = "not really a png".getBytes(StandardCharsets.UTF_8);

    @Autowired
    AttachmentCleaner cleaner;
    @Autowired
    AttachmentService attachments;
    @Autowired
    ChatAttachmentRepository attachmentRows;
    @Autowired
    AttachmentProperties properties;
    @Autowired
    ChatService chat;
    @Autowired
    ConversationRepository conversations;
    @Autowired
    ChatMessageRepository messages;
    @Autowired
    AgentRepository agents;
    @Autowired
    AppUserRepository users;
    @Autowired
    TestPrimaryAgents primaries;
    @Autowired
    TestClock clock;
    @Autowired
    AgentService agentService;
    @Autowired
    ConversationAccess access;
    @Autowired
    ConversationEntry conversationEntry;
    @Autowired
    ResultDeliveryRecorder resultDeliveries;
    @Autowired
    MessagePages messagePages;
    @Autowired
    HermesRunsClient hermes;
    @Autowired
    HermesToolsetClient attachmentTools;

    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private MockMvc mvc;
    private CurrentUser dad;


    @BeforeEach
    void setUp() throws IOException {
        clock.set(UPLOADED);
        ((StubHermesRunsClient)hermes).reset();
        ((StubHermesRunsClient)hermes).willReturn(
            HermesRunResult.of("run-1", "sess-1", "completed", "봤어요", "m", "p", TokenUsage.empty()));
        Mockito.when(attachmentTools.readEnabled(ArgumentMatchers.any(), ArgumentMatchers.any()))
            .thenReturn(List.of("fos-assistant", "fos-attachments"));
        attachmentRows.deleteAll();
        messages.deleteAll();
        conversations.deleteAll();
        agents.deleteAll();
        users.deleteAll();
        deleteTree(Path.of(properties.root()).toAbsolutePath());
        dad = member("dad@example.com");
        primaries.make(dad, agents.save(Agent.of("dad", "dad", "dad", "http://agent-runtime.test/p/dad",
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id())));
        when(currentUser.require()).thenReturn(dad);
        mvc = MockMvcBuilders.standaloneSetup(new ChatController(
            chat, currentUser, agentService, access, new ChatEventStreams(Duration.ofSeconds(20)), List.of(), conversationEntry, new MessageHistoryViews(chat, new UserDisplayNameService(users), mock(SourceReadSummaries.class), new AutoTurnNoticeStatuses(List.of()), mock(GeneratedImageService.class), mock(ArtifactPutFiles.class), mock(NotificationService.class), resultDeliveries, messagePages, mock(ScheduledRunIds.class))))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(ChatResponseContract.matches())
            .build();
    }


    @AfterEach
    void resetClock() {
        clock.reset();
    }


    @Test
    @DisplayName("하루 지나도록 보내지 않은 첨부만 지우고, 하루 안의 것과 보낸 것과 원고용 사본은 남긴다")
    void cleansOnlyUnsentUploadsOlderThanADay() {
        Long room = freshRoom(dad).id();
        ChatAttachment unsentOld = upload(room, "old.png");
        ChatAttachment sentOld = upload(room, "sent.png");
        attachments.attach(901L, room, List.of(sentOld.id()));
        ChatAttachment copyOld = draftCopy(room);
        clock.set(NEXT_CLEANUP.minus(Duration.ofHours(2)));
        ChatAttachment unsentRecent = upload(room, "recent.png");
        clock.set(NEXT_CLEANUP);

        int deleted = cleaner.cleanExpired(NEXT_CLEANUP);

        assertThat(deleted).isEqualTo(1);
        assertThat(reload(unsentOld).deletedAt()).isEqualTo(NEXT_CLEANUP);
        assertThat(fileOf(unsentOld)).doesNotExist();
        assertThat(reload(sentOld).isVisible()).isTrue();
        assertThat(fileOf(sentOld)).exists();
        assertThat(reload(copyOld).isVisible()).isTrue();
        assertThat(reload(unsentRecent).isVisible()).isTrue();
        assertThat(fileOf(unsentRecent)).exists();
    }


    @Test
    @DisplayName("올린 지 꼭 하루인 보내지 않은 첨부는 지우고 1초 모자란 것은 남긴다")
    void cleansAtExactlyOneDay() {
        Long room = freshRoom(dad).id();
        ChatAttachment exact = upload(room, "exact.png");
        clock.set(UPLOADED.plusSeconds(1));
        ChatAttachment young = upload(room, "young.png");
        Instant cleanup = UPLOADED.plus(ChatAttachment.UNSENT_RETENTION);
        clock.set(cleanup);

        cleaner.cleanExpired(cleanup);

        assertThat(reload(exact).isVisible()).isFalse();
        assertThat(reload(young).isVisible()).isTrue();
    }


    @Test
    @DisplayName("정리 목록을 고른 뒤 그 첨부가 메시지에 묶였으면 잠근 뒤 다시 읽어 지우지 않는다")
    void skipsUploadBoundAfterSelection() {
        Long room = freshRoom(dad).id();
        ChatAttachment selected = upload(room, "late.png");
        clock.set(NEXT_CLEANUP);
        attachments.attach(902L, room, List.of(selected.id()));

        boolean deleted = cleaner.deleteIfStillDue(selected, NEXT_CLEANUP);

        assertThat(deleted).isFalse();
        assertThat(reload(selected).messageId()).isEqualTo(902L);
        assertThat(reload(selected).isVisible()).isTrue();
        assertThat(fileOf(selected)).exists();
    }


    @Test
    @DisplayName("하루 정리로 지운 내 첨부를 보내면 410 ATTACHMENT_GONE 과 그 번호만 알리고 메시지를 남기지 않는다")
    void sendingCleanedUploadIsGoneWithItsId() throws Exception {
        Long room = freshRoom(dad).id();
        ChatAttachment old = upload(room, "old.png");
        clock.set(NEXT_CLEANUP);
        cleaner.cleanExpired(NEXT_CLEANUP);
        ChatAttachment live = upload(room, "live.png");

        assertThatThrownBy(() -> chat.send(dad, room, "사진 봐 줘", null, List.of(live.id(), old.id())))
            .isInstanceOfSatisfying(UnsentAttachmentsGoneException.class, ex -> {
                assertThat(ex.code()).isEqualTo(ErrorCode.ATTACHMENT_GONE);
                assertThat(ex.goneAttachmentIds()).containsExactly(old.id());
            });
        assertThat(messages.findByConversationIdOrderByIdAsc(room)).isEmpty();
        assertThat(reload(live).messageId()).isNull();

        mvc.perform(post("/api/v1/chat/messages").contentType(MediaType.APPLICATION_JSON)
            .content(sendBody(room, live.id(), old.id())))
            .andExpect(status().isGone())
            .andExpect(jsonPath("$.code").value("ATTACHMENT_GONE"))
            .andExpect(jsonPath("$.goneAttachmentIds.length()").value(1))
            .andExpect(jsonPath("$.goneAttachmentIds[0]").value(old.id()));

        chat.send(dad, room, "사진 봐 줘", null, List.of(live.id()));
        assertThat(reload(live).messageId()).as("빠진 번호 없이 다시 보내면 남은 첨부가 메시지에 묶인다").isNotNull();
    }


    @Test
    @DisplayName("첨부만 보낼 때 기본 질문을 저장하고 첨부를 묶는다")
    void sendsAttachmentWithoutText() throws Exception {
        Long room = freshRoom(dad).id();
        ChatAttachment photo = upload(room, "photo.png");

        mvc.perform(post("/api/v1/chat/messages").contentType(MediaType.APPLICATION_JSON)
            .content(sendBody(room, photo.id()).replace("사진 봐 줘", " ")))
            .andExpect(status().isOk());

        assertThat(messages.findByConversationIdOrderByIdAsc(room).getFirst().content())
            .isEqualTo("첨부한 파일을 봐 주세요.");
        assertThat(reload(photo).messageId()).isNotNull();
    }


    @Test
    @DisplayName("첨부 없이 빈 메시지는 거절하고 8,000자를 넘는 메시지는 한국어로 안내한다")
    void rejectsEmptyAndOversizedMessages() throws Exception {
        Long room = freshRoom(dad).id();
        mvc.perform(post("/api/v1/chat/messages").contentType(MediaType.APPLICATION_JSON)
            .content(sendBody(room).replace("사진 봐 줘", " ")))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));

        mvc.perform(post("/api/v1/chat/messages/stream").contentType(MediaType.APPLICATION_JSON)
            .content(sendBody(room).replace("사진 봐 줘", "가".repeat(8_001))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andExpect(jsonPath("$.message").value("메시지는 8,000자까지 보낼 수 있어요."));
    }


    @Test
    @DisplayName("스트림으로 보내도 error 사건에 ATTACHMENT_GONE 과 지운 첨부 번호가 담긴다")
    void streamErrorCarriesGoneIds() throws Exception {
        Long room = freshRoom(dad).id();
        ChatAttachment old = upload(room, "old.png");
        clock.set(NEXT_CLEANUP);
        cleaner.cleanExpired(NEXT_CLEANUP);

        MvcResult result = mvc.perform(post("/api/v1/chat/messages/stream").contentType(MediaType.APPLICATION_JSON)
            .content(sendBody(room, old.id())))
            .andExpect(request().asyncStarted())
            .andReturn();
        result.getAsyncResult(10_000);
        String body = mvc.perform(asyncDispatch(result)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);

        assertThat(body).contains("\"type\":\"error\"", "\"code\":\"ATTACHMENT_GONE\"",
            "\"goneAttachmentIds\":[" + old.id() + "]");
    }


    @Test
    @DisplayName("지운 내 첨부에 없는 번호가 섞이면 지금처럼 400 이고 지운 번호를 알리지 않는다")
    void mixedWithMissingIdStaysValidationFailed() throws Exception {
        Long room = freshRoom(dad).id();
        ChatAttachment old = upload(room, "old.png");
        clock.set(NEXT_CLEANUP);
        cleaner.cleanExpired(NEXT_CLEANUP);

        assertValidationFailed(() -> chat.send(dad, room, "섞인 것", null, List.of(old.id(), old.id() + 10_000)));
        mvc.perform(post("/api/v1/chat/messages").contentType(MediaType.APPLICATION_JSON)
            .content(sendBody(room, old.id(), old.id() + 10_000)))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.goneAttachmentIds").doesNotExist());
    }


    @Test
    @DisplayName("남이 올린 첨부가 하루 정리로 지워졌으면 내 대화에 붙여도 지금처럼 400 이다")
    void othersCleanedUploadStaysValidationFailed() {
        CurrentUser kid = member("kid@example.com");
        primaries.make(kid, agents.save(Agent.of("kid", "kid", "kid", "http://agent-runtime.test/p/kid",
            CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, kid.id())));
        Long theirs = freshRoom(kid).id();
        ChatAttachment their = attachments.upload(kid, theirs, "their.png", "image/png", IMAGE.length, new ByteArrayResource(IMAGE));
        Long mine = freshRoom(dad).id();
        clock.set(NEXT_CLEANUP);
        cleaner.cleanExpired(NEXT_CLEANUP);

        assertValidationFailed(() -> chat.send(dad, mine, "남의 것", null, List.of(their.id())));
        assertValidationFailed(() -> attachments.requireAttachable(kid.id(), mine, List.of(their.id())));
    }


    @Test
    @DisplayName("내 대화에 남이 올린 첨부는 하루가 지난 뒤 그 번호만 보내도 없는 번호와 같은 400 이다")
    void otherUploaderInMyRoomStaysValidationFailed() throws Exception {
        CurrentUser kid = member("kid@example.com");
        Long room = freshRoom(dad).id();
        ChatAttachment foreign = attachmentRows.save(ChatAttachment.of(
            room, kid.id(), "foreign.png", "image/png", IMAGE.length, UPLOADED.plus(Duration.ofDays(30))));
        foreign.nameStoredFile(AttachmentStore.storedName(foreign.id(), "png"));
        attachmentRows.save(foreign);
        clock.set(NEXT_CLEANUP);
        cleaner.cleanExpired(NEXT_CLEANUP);

        assertValidationFailed(() -> chat.send(dad, room, "남이 올린 것", null, List.of(foreign.id())));
        String foreignBody = mvc.perform(post("/api/v1/chat/messages").contentType(MediaType.APPLICATION_JSON)
            .content(sendBody(room, foreign.id())))
            .andExpect(status().isBadRequest())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String missingBody = mvc.perform(post("/api/v1/chat/messages").contentType(MediaType.APPLICATION_JSON)
            .content(sendBody(room, foreign.id() + 10_000)))
            .andExpect(status().isBadRequest())
            .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(foreignBody).isEqualTo(missingBody);
    }


    @Test
    @DisplayName("입력창에서 바로 뺀 첨부를 보내면 하루 정리가 아니라서 지금처럼 400 이다")
    void removedInComposerStaysValidationFailed() {
        Long room = freshRoom(dad).id();
        ChatAttachment removed = upload(room, "removed.png");
        attachments.deleteByUser(dad, room, removed.id());

        assertValidationFailed(() -> chat.send(dad, room, "뺀 것", null, List.of(removed.id())));
    }


    private ChatAttachment upload(Long room, String name) {
        return attachments.upload(dad, room, name, "image/png", IMAGE.length, new ByteArrayResource(IMAGE));
    }


    /** 원고에 넣으려고 만든 그림 사본 행. 파일은 보지 않으므로 만들지 않는다. */
    private ChatAttachment draftCopy(Long room) {
        ChatAttachment copy = attachmentRows.save(ChatAttachment.draftImageCopy(
            room, dad.id(), 77L, "그림.png", "image/png", IMAGE.length, UPLOADED.plus(Duration.ofDays(30))));
        copy.nameStoredFile(AttachmentStore.storedName(copy.id(), "png"));
        return attachmentRows.save(copy);
    }


    private Path fileOf(ChatAttachment attachment) {
        return Path.of(properties.root()).toAbsolutePath().resolve("users")
            .resolve(AttachmentStore.userDirectoryKey(attachment.uploadedByUserId()))
            .resolve(String.valueOf(attachment.conversationId()))
            .resolve(attachment.storedName());
    }


    private ChatAttachment reload(ChatAttachment attachment) {
        return attachmentRows.findById(attachment.id()).orElseThrow();
    }


    private String sendBody(Long room, Long... ids) {
        String publicId = conversations.findById(room).orElseThrow().publicId().toString();
        return "{\"conversationId\":\"" + publicId + "\",\"text\":\"사진 봐 줘\",\"attachmentIds\":"
            + List.of(ids) + "}";
    }


    private static void assertValidationFailed(Runnable action) {
        assertThatThrownBy(action::run)
            .isInstanceOfSatisfying(ApiException.class, ex -> {
                assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                assertThat(ex.goneAttachmentIds()).isNull();
            });
    }


    private CurrentUser member(String email) {
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    /** 사람이 보낼 수 있는 기본 대화를 새로 하나 둔다. */
    private Conversation freshRoom(CurrentUser user) {
        Conversation room = chat.openRoom(user);
        return conversations.save(Conversation.startedForRoom(user.id(), "", room.agentId(), clock.instant()));
    }


    private static void deleteTree(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(path)) {
            for (Path each : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(each);
            }
        }
    }
}

package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.attachment.application.AttachmentCleaner;
import com.bifos.assistant.chat.attachment.application.AttachmentService;
import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.attachment.config.AttachmentProperties;
import com.bifos.assistant.chat.attachment.infra.AttachmentStore;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 보관 기간이 지난 첨부의 파일만 지우고 행은 남기는지 확인한다. 일정을 기다리지 않고 직접 부른다. */
@BackendIntegrationTest
class AttachmentCleanerTest {

    private static final Instant NOW = Instant.parse("2026-03-01T04:00:00Z");
    private static final Instant EXPIRED = NOW.minus(Duration.ofDays(1));
    private static final Instant LIVE = NOW.plus(Duration.ofDays(1));

    @Autowired
    AttachmentCleaner cleaner;

    @Autowired
    AttachmentService service;

    @Autowired
    AttachmentStore store;

    @Autowired
    AttachmentProperties properties;

    @Autowired
    ChatAttachmentRepository attachments;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ConversationWriter conversationWriter;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;

    private Path root;
    private Long conversationId;


    @BeforeEach
    void setUp() throws IOException {
        clock.set(NOW);
        if (jdbc.queryForObject("select count(*) from app_user where id=9201", Long.class) == 0) {
            jdbc.update("insert into app_user(id,email,display_name,group_id,role,created_at)"
                + " values (9201,'cleaner@example.test','주인',1,'MEMBER',CURRENT_TIMESTAMP)");
        }
        attachments.deleteAll();
        root = Path.of(properties.root()).toAbsolutePath();
        deleteTree(root);
        conversationId = conversations
            .save(Conversation.startedBy(9201L, "정리 대화", null, Instant.now()))
            .id();
    }


    @Test
    @DisplayName("기간이 지난 것만 파일을 지우고 행에 지운 시각을 적는다")
    void deletesFilesAndRecordsDeletionTimeOnlyForExpired() {
        ChatAttachment expired = stored(EXPIRED);
        ChatAttachment live = stored(LIVE);

        int deleted = cleaner.cleanExpired(NOW);

        assertThat(deleted).isEqualTo(1);
        assertThat(fileOf(expired)).doesNotExist();
        assertThat(reload(expired).deletedAt()).isEqualTo(NOW);
        assertThat(fileOf(live)).exists();
        assertThat(reload(live).deletedAt()).isNull();
    }


    @Test
    @DisplayName("이미 지운 것은 다시 지우지 않는다")
    void doesNotDeleteAlreadyDeletedAgain() {
        ChatAttachment gone = stored(EXPIRED);
        Instant firstDeletion = NOW.minus(Duration.ofHours(3));
        store.delete(gone);
        gone.markDeleted(firstDeletion);
        attachments.save(gone);

        int deleted = cleaner.cleanExpired(NOW);

        assertThat(deleted).isZero();
        assertThat(reload(gone).deletedAt()).isEqualTo(firstDeletion);
    }


    @Test
    @DisplayName("메시지에 묶였든 아니든 기간이 지났으면 함께 지운다")
    void deletesExpiredWhetherBoundToMessageOrNot() {
        ChatAttachment bound = stored(EXPIRED);
        ChatAttachment unbound = stored(EXPIRED);
        service.attach(801L, conversationId, List.of(bound.id()));

        int deleted = cleaner.cleanExpired(NOW);

        assertThat(deleted).isEqualTo(2);
        assertThat(reload(bound).messageId()).isEqualTo(801L);
        assertThat(reload(bound).isVisible()).isFalse();
        assertThat(reload(unbound).messageId()).isNull();
        assertThat(reload(unbound).isVisible()).isFalse();
    }


    @Test
    @DisplayName("지운 대화의 보내지 않은 첨부도 기간이 지나면 지운다")
    void deletesExpiredUnsentAttachmentsOfDeletedConversation() {
        ChatAttachment unbound = stored(EXPIRED);
        conversationWriter.deleteIfActive(conversationId, 9201L, NOW.minus(Duration.ofHours(2)));

        int deleted = cleaner.cleanExpired(NOW);

        assertThat(deleted).isEqualTo(1);
        assertThat(fileOf(unbound)).doesNotExist();
        assertThat(reload(unbound).deletedAt()).isEqualTo(NOW);
    }


    @Test
    @DisplayName("한 건이 실패해도 나머지를 지운다")
    void deletesRestEvenIfOneFails() throws IOException {
        ChatAttachment broken = stored(EXPIRED);
        ChatAttachment fine = stored(EXPIRED);
        // 파일 자리를 비어 있지 않은 디렉터리로 바꿔 지우기가 실패하게 한다.
        Files.delete(fileOf(broken));
        Files.createDirectories(fileOf(broken));
        Files.write(fileOf(broken).resolve("inside"), new byte[] {1});

        int deleted = cleaner.cleanExpired(NOW);

        assertThat(deleted).isEqualTo(1);
        assertThat(reload(broken).isVisible()).isFalse();
        assertThat(reload(broken).deletionRequestedAt()).isEqualTo(NOW);
        assertThat(reload(broken).deletedAt()).isNull();
        assertThat(fileOf(fine)).doesNotExist();
        assertThat(reload(fine).deletedAt()).isEqualTo(NOW);
    }


    private ChatAttachment stored(Instant expiresAt) {
        ChatAttachment attachment = attachments.save(
            ChatAttachment.of(conversationId, 9201L, "photo.png", "image/png", 3, expiresAt));
        attachment.nameStoredFile(AttachmentStore.storedName(attachment.id(), "png"));
        attachments.save(attachment);
        store.save(attachment, new ByteArrayInputStream(new byte[] {1, 2, 3}));
        return attachment;
    }


    private ChatAttachment reload(ChatAttachment attachment) {
        return attachments.findById(attachment.id()).orElseThrow();
    }


    private Path fileOf(ChatAttachment attachment) {
        return root.resolve("users")
            .resolve(AttachmentStore.userDirectoryKey(attachment.uploadedByUserId()))
            .resolve(String.valueOf(conversationId))
            .resolve(attachment.id() + ".png");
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

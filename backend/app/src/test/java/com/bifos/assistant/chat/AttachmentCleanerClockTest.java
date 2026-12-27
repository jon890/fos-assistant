package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.attachment.application.AttachmentCleaner;
import com.bifos.assistant.chat.contentdraft.application.service.ContentDraftCleaner;
import com.bifos.assistant.chat.attachment.application.ChatContentMutationCoordinator;
import com.bifos.assistant.chat.attachment.application.MediaObservationCleaner;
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
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 일정이 부르는 {@code runScheduled} 가 주입받은 시계의 시각을 기준으로 첨부를 지우는지 확인한다. */
@BackendIntegrationTest
class AttachmentCleanerClockTest {
    @Autowired
    ContentDraftCleaner drafts;

    private static final Instant NOW = Instant.parse("2026-03-01T04:00:00Z");

    @Autowired
    AttachmentStore store;

    @Autowired
    AttachmentProperties properties;

    @Autowired
    ChatAttachmentRepository attachments;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatContentMutationCoordinator mutations;

    @Autowired
    MediaObservationCleaner observations;

    @Autowired
    JdbcTemplate jdbc;

    private Long conversationId;


    @BeforeEach
    void setUp() throws IOException {
        if (jdbc.queryForObject("select count(*) from app_user where id=9202", Long.class) == 0) {
            jdbc.update("insert into app_user(id,email,display_name,group_id,role,created_at)"
                + " values (9202,'clock@example.test','주인',1,'MEMBER',CURRENT_TIMESTAMP)");
        }
        attachments.deleteAll();
        deleteTree(Path.of(properties.root()).toAbsolutePath());
        conversationId = conversations
            .save(Conversation.startedBy(9202L, "시계 대화", null, Instant.now()))
            .id();
    }


    @Test
    @DisplayName("고정한 시각보다 앞서 만료된 첨부만 지우고 그 뒤에 만료되는 첨부는 남긴다")
    void runScheduledDeletesOnlyAttachmentsExpiredBeforeClockInstant() {
        ChatAttachment expired = stored(NOW.minus(Duration.ofDays(1)));
        ChatAttachment live = stored(NOW.plus(Duration.ofDays(1)));
        AttachmentCleaner cleaner = new AttachmentCleaner(attachments, store, Clock.fixed(NOW, ZoneOffset.UTC), mutations, observations, drafts);

        cleaner.runScheduled();

        assertThat(attachments.findById(expired.id()).orElseThrow().deletedAt()).isEqualTo(NOW);
        assertThat(attachments.findById(live.id()).orElseThrow().deletedAt()).isNull();
    }


    @Test
    @DisplayName("파일 작업 중 진행한 시각을 완료 트랜잭션에 기록하고 반복 삭제에도 최초 시각을 유지한다")
    void recordsCompletionAfterFileDeletionAndPreservesFirstTimestamps() {
        ChatAttachment attachment = stored(NOW.plus(Duration.ofDays(1)));
        var progressingClock = new TestClock();
        progressingClock.set(NOW);
        AttachmentStore progressingStore = new AttachmentStore(properties) {
            @Override
            public synchronized void delete(ChatAttachment row) {
                super.delete(row);
                progressingClock.advance(Duration.ofSeconds(60));
            }
        };
        var cleaner = new AttachmentCleaner(attachments, progressingStore, progressingClock, mutations, observations, drafts);

        assertThat(cleaner.delete(attachment, progressingClock.instant())).isTrue();
        var completed = attachments.findById(attachment.id()).orElseThrow();
        assertThat(completed.deletionRequestedAt()).isEqualTo(NOW);
        assertThat(completed.deletedAt()).isEqualTo(NOW.plusSeconds(60));
        progressingClock.advance(Duration.ofSeconds(60));
        assertThat(cleaner.delete(attachment, progressingClock.instant())).isFalse();
        var repeated = attachments.findById(attachment.id()).orElseThrow();
        assertThat(repeated.deletionRequestedAt()).isEqualTo(NOW);
        assertThat(repeated.deletedAt()).isEqualTo(NOW.plusSeconds(60));
    }


    private ChatAttachment stored(Instant expiresAt) {
        ChatAttachment attachment = attachments.save(
            ChatAttachment.of(conversationId, 9202L, "photo.png", "image/png", 3, expiresAt));
        attachment.nameStoredFile(AttachmentStore.storedName(attachment.id(), "png"));
        attachments.save(attachment);
        store.save(attachment, new ByteArrayInputStream(new byte[] {1, 2, 3}));
        return attachment;
    }


    private static void deleteTree(Path root) throws IOException {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path each : walk.sorted(Comparator.reverseOrder()).toList()) {
                Files.delete(each);
            }
        }
    }
}

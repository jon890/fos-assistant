package com.bifos.assistant.chat.attachment.application;

import com.bifos.assistant.chat.attachment.application.dto.ChatContentMutationTarget;
import com.bifos.assistant.chat.attachment.application.port.AttachmentDraftInvalidation;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.attachment.infra.AttachmentStore;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 보관 기간이 지난 첨부의 파일을 지운다.
 *
 * <p>파일 작업 전에 요청 시각을 커밋하고 완료 뒤 {@code deleted_at}을 적는다. 행은 남기며 실패한 요청도 재시도한다.
 * 사용자가 올렸지만 보내지 않은 첨부는 올린 지 {@link ChatAttachment#UNSENT_RETENTION} 이 지나면 같은 정리 때 지운다.
 * 보내지 않은 원고용 그림 사본은 보관 기간만 따른다.
 * 한 건이 실패해도 나머지를 계속한다. 하나 때문에 그날 치가 통째로 멈추면 디스크가 계속 찬다.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class AttachmentCleaner {

    private final ChatAttachmentRepository attachments;
    private final AttachmentStore store;
    private final Clock clock;
    private final ChatContentMutationCoordinator mutations;
    private final MediaObservationCleaner observations;
    private final AttachmentDraftInvalidation drafts;


    /** 하루에 한 번 돈다. 시각은 Control Plane 의 시간대를 따르고, 검사에서는 {@code -} 로 끈다. */
    @Scheduled(cron = "${assistant.attachment.cleanup-cron}")
    @EventListener(ApplicationReadyEvent.class)
    public void runScheduled() {
        cleanExpired(clock.instant());
    }


    /**
     * {@code now} 에 기간이 지났거나 보내지 않은 채 하루가 지났고 아직 지우지 않은 첨부를 지운다.
     *
     * @return 지운 건수
     */
    public int cleanExpired(Instant now) {
        Instant unsentBefore = now.minus(ChatAttachment.UNSENT_RETENTION);
        List<ChatAttachment> expired = attachments.findCleanable(now, unsentBefore);
        int deleted = 0;
        int failed = 0;
        for (ChatAttachment attachment : expired) {
            try {
                if (deleteIfStillDue(attachment, now)) {
                    deleted++;
                }
            } catch (RuntimeException ex) {
                failed++;
                log.warn(
                    "첨부 정리 실패 attachmentId={} error={}",
                    attachment.id(),
                    ex.getClass().getSimpleName());
            }
        }
        log.info("expired attachments cleaned deleted={} failed={}", deleted, failed);
        return deleted;
    }


    /**
     * 목록을 고른 뒤 잠근 행을 다시 읽어 아직 지울 대상일 때만 지운다. 그새 메시지에 묶인 보내지 않은 첨부는 남긴다.
     *
     * @return 지웠으면 true
     */
    public boolean deleteIfStillDue(ChatAttachment candidate, Instant now) {
        Instant unsentBefore = now.minus(ChatAttachment.UNSENT_RETENTION);
        return delete(candidate, now, () -> attachments
            .findById(candidate.id())
            .filter(it -> it.deletionRequestedAt() != null
                || !it.expiresAt().isAfter(now)
                || unsentPast(it, unsentBefore))
            .orElse(null));
    }


    /** 잠근 뒤 다시 읽은 행이 아직 보내지 않은 사용자의 첨부이고 하루가 지났는가. 그새 메시지에 묶였으면 지우지 않는다. */
    private static boolean unsentPast(ChatAttachment row, Instant unsentBefore) {
        return row.messageId() == null && !row.isDraftImageCopy() && !row.createdAt().isAfter(unsentBefore);
    }


    /** 요청 커밋, 파일 작업, 완료 커밋을 나눈다. 파일이 이미 없으면 삭제도 성공한다. */
    public boolean delete(ChatAttachment candidate, Instant now) {
        return delete(candidate, now, () -> attachments.findById(candidate.id()).orElseThrow());
    }


    public boolean delete(ChatAttachment candidate, Instant now, Supplier<ChatAttachment> authorized) {
        var target = new ChatContentMutationTarget(candidate.conversationId(), List.of(candidate.id()));
        ChatAttachment current = mutations.run(candidate.uploadedByUserId(), target, () -> {
            ChatAttachment row = authorized.get();
            if (row == null) {
                return null;
            }
            if (row.deletedAt() != null) {
                return null;
            }
            row.requestDeletion(now);
            drafts.invalidateForAttachment(row.conversationId(), row.id());
            observations.deleteForAttachment(row.conversationId(), row.id());
            return row;
        });
        if (current == null) {
            return false;
        }
        store.delete(current);
        mutations.run(current.uploadedByUserId(), target, () -> {
            attachments.findById(current.id()).orElseThrow().markDeleted(clock.instant());
            return null;
        });
        return true;
    }
}

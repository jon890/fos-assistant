package com.bifos.assistant.chat.attachment.application;

import com.bifos.assistant.chat.attachment.application.dto.ChatContentMutationTarget;
import com.bifos.assistant.chat.attachment.infra.repository.MediaObservationRepository;
import com.bifos.assistant.chat.attachment.infra.projection.ObservationCleanupRow;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 사용자별 삭제 장벽 안에서 관찰 줄을 지운다. */
@Component
@RequiredArgsConstructor
@Slf4j
public class MediaObservationCleaner {
    private final MediaObservationRepository observations;
    private final ChatContentMutationCoordinator mutations;
    private final Clock clock;


    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteForAttachment(Long conversationId, Long attachmentId) {
        mutations.requireParticipant(conversationId);
        observations.deleteForAttachment(conversationId, attachmentId);
    }


    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteForConversation(Long conversationId) {
        mutations.requireParticipant(conversationId);
        observations.deleteForConversation(conversationId);
    }


    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(cron = "${assistant.attachment.cleanup-cron}")
    public void runScheduled() {
        cleanExpired(clock.instant());
    }


    public int cleanExpired(Instant now) {
        int deleted = 0;
        for (ObservationCleanupRow candidate : observations.findCleanupCandidates(now)) {
            Long conversationId = candidate.conversationId();
            Long attachmentId = candidate.attachmentId();
            try {
                deleted += mutations.run(
                    candidate.userId(),
                    new ChatContentMutationTarget(conversationId, List.of(attachmentId)),
                    () -> {
                        boolean stillBlocked = observations.findCleanupCandidates(now).stream()
                            .anyMatch(row -> conversationId.equals(row.conversationId()) && attachmentId.equals(row.attachmentId()));
                        return stillBlocked ? observations.deleteForAttachment(conversationId, attachmentId) : 0;
                    });
            } catch (RuntimeException ex) {
                log.warn(
                    "관찰 정리 실패 attachmentId={} error={}",
                    attachmentId,
                    ex.getClass().getSimpleName());
            }
        }
        return deleted;
    }
}

package com.bifos.assistant.chat.artifact.application.service;

import com.bifos.assistant.chat.artifact.application.dto.VaultDocumentPlace;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultBodies;
import com.bifos.assistant.chat.artifact.infra.repository.ChatArtifactRepository;
import com.bifos.assistant.chat.attachment.application.AttachmentCleaner;
import com.bifos.assistant.chat.attachment.application.ChatContentMutationCoordinator;
import com.bifos.assistant.chat.attachment.application.DraftImageCopies;
import com.bifos.assistant.chat.attachment.application.dto.ChatContentMutationTarget;
import com.bifos.assistant.chat.attachment.config.AttachmentProperties;
import com.bifos.assistant.chat.attachment.domain.AttachmentDocuments;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import java.time.Clock;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 「내 파일」 문서를 비서가 읽도록 첨부 폴더에 놓고, 원본을 지우면 함께 지운다(docs/features/agent/file-space-read/design.md 의 「문서를 놓는
 * 흐름」).
 *
 * <p>놓는 자리와 이름, 지우는 일은 대화 첨부의 것을 그대로 쓴다. 첨부 폴더는 사용자마다 나뉘고 실행 공간에는 요청자의 폴더만 붙는다(ADR-091).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class VaultDocumentCopies {
    private final ChatArtifactRepository rows;
    private final ArtifactVaultBodies bodies;
    private final DraftImageCopies copies;
    private final ChatContentMutationCoordinator mutations;
    private final ChatAttachmentRepository attachments;
    private final AttachmentCleaner cleaner;
    private final AttachmentProperties properties;
    private final Clock clock;


    /**
     * 보관 행을 쓰기 잠금으로 다시 읽고 놓는다. 먼저 지웠으면 놓지 않고, 놓는 동안 들어온 지우기는 기다렸다가 {@link #deleteOf} 로 사본까지
     * 지운다. 그래서 지운 파일의 사본이 남지 않는다.
     *
     * @param conversationId 이 실행의 대화. 대화의 주인이 {@code ownerUserId} 와 다르면 거절된다
     */
    public VaultDocumentPlace place(Long ownerUserId, Long artifactId, Long conversationId) {
        return mutations.run(ownerUserId, new ChatContentMutationTarget(conversationId, List.of()), () -> {
            ChatArtifact root = rows.findVaultedForUpdate(artifactId, ownerUserId).orElse(null);
            String type = root == null ? null : AttachmentDocuments.typeOf(root.path()).orElse(null);
            if (type == null) {
                return VaultDocumentPlace.of(VaultDocumentPlace.Status.NOT_FOUND);
            }
            // 본문을 풀기 전에 대화 첨부의 크기 상한을 본다
            if (root.byteSize() > properties.maxBytes()) {
                return VaultDocumentPlace.of(VaultDocumentPlace.Status.TOO_LARGE);
            }
            return new VaultDocumentPlace(VaultDocumentPlace.Status.PLACED,
                copies.placeDocument(ownerUserId, conversationId, root.id(), type, () -> bodies.open(root)));
        });
    }


    /**
     * 사용자가 「내 파일」 에서 지운 문서의 사본을 지운다. 만든 그림의 원고용 사본은 지우지 않는다.
     *
     * <p>원본은 이미 지워졌으므로 실패해도 알리지 않는다. 남은 사본은 다음 첨부 정리가 지운다.
     */
    public void deleteOf(Long ownerUserId, Long artifactId) {
        for (ChatAttachment copy : attachments.findBySourceArtifactIdAndUploadedByUserIdAndDeletedAtIsNull(artifactId, ownerUserId)) {
            if (copy.isPhoto()) {
                continue;
            }
            try {
                cleaner.delete(copy, clock.instant());
            } catch (RuntimeException ex) {
                log.warn("could not delete a document copy attachmentId={} error={}", copy.id(), ex.getClass().getSimpleName());
            }
        }
    }
}

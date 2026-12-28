package com.bifos.assistant.chat.artifact.application.service;

import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultBodies;
import com.bifos.assistant.chat.attachment.application.AttachmentCleaner;
import com.bifos.assistant.chat.attachment.application.ChatContentMutationCoordinator;
import com.bifos.assistant.chat.attachment.application.DraftImageCopies;
import com.bifos.assistant.chat.attachment.application.dto.ChatContentMutationTarget;
import com.bifos.assistant.chat.attachment.config.AttachmentProperties;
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
    private final ArtifactVaultBodies bodies;
    private final DraftImageCopies copies;
    private final ChatContentMutationCoordinator mutations;
    private final ChatAttachmentRepository attachments;
    private final AttachmentCleaner cleaner;
    private final AttachmentProperties properties;
    private final Clock clock;


    /** 대화 첨부의 크기 상한 안인가. 본문을 풀기 전에 본다. */
    public boolean fits(ChatArtifact root) {
        return root.byteSize() <= properties.maxBytes();
    }


    /**
     * @param root 주인을 확인한 보관 뿌리 행
     * @param conversationId 이 실행의 대화. 대화의 주인이 보관본의 주인과 다르면 거절된다
     * @return 에이전트가 볼 파일 경로
     */
    public String place(ChatArtifact root, Long conversationId, String contentType) {
        Long owner = root.vaultUserId();
        return mutations.run(owner, new ChatContentMutationTarget(conversationId, List.of()),
            () -> copies.placeDocument(owner, conversationId, root.id(), contentType, () -> bodies.open(root)));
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

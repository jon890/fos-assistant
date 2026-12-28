package com.bifos.assistant.chat.attachment.domain;

import com.bifos.assistant.shared.domain.CreatedAtEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Duration;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 대화에 올린 사진 한 장이나 문서 하나다. 본문은 파일로 두고 이 행은 그 파일을 가리키기만 한다.
 *
 * <p>보관 기간이 지나도 행은 지우지 않는다. 파일을 지우면 {@code deletedAt} 을 적어, 지난 대화에 그 자리에 사진이
 * 있었다는 것을 남긴다. 사용자가 대화를 지우면 정리 작업이 파일과 행을 함께 지운다.
 */
@Entity
@Table(name = "chat_attachment")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Accessors(fluent = true)
public class ChatAttachment extends CreatedAtEntity {

    /**
     * 사용자가 올렸지만 메시지에 묶지 않은 첨부를 두는 기간이다. 지나면 그다음 정리 때 지운다(첨부 스펙 DECISION6).
     * 원고용 그림 사본은 이 규칙을 받지 않는다(DECISION7). 비서가 읽으려고 놓은 「내 파일」 문서 사본의 보관 기간도 이 값이다.
     */
    public static final Duration UNSENT_RETENTION = Duration.ofDays(1);

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Getter
    private Long id;

    @Column(name = "conversation_id", nullable = false)
    @Getter
    private Long conversationId;

    /** 함께 보낸 메시지. 아직 보내지 않았으면 비어 있다. */
    @Column(name = "message_id")
    @Getter
    private Long messageId;

    /** 같은 메시지 안에서 사용자가 고른 순서다. 0부터 시작한다. 화면, 실행 입력, 사진 순번이 함께 쓰고, 지운 첨부도 그 자리를 차지한다. */
    @Column(name = "position", nullable = false)
    @Getter
    private int position;

    @Column(name = "uploaded_by_user_id", nullable = false)
    @Getter
    private Long uploadedByUserId;

    /** 올릴 때의 파일 이름. 화면에 보이기만 하고 디스크 이름으로 쓰지 않는다. */
    @Column(name = "original_name", nullable = false, length = 255)
    @Getter
    private String originalName;

    /** 디스크에 둔 이름. 번호가 생긴 뒤 같은 트랜잭션에서 채운다. */
    @Column(name = "stored_name", length = 255)
    @Getter
    private String storedName;

    /** 문서는 브라우저가 보낸 형식이 아니라 올린 이름의 확장자로 정한다({@link AttachmentDocuments}). */
    @Column(name = "content_type", nullable = false, length = 100)
    @Getter
    private String contentType;

    @Column(name = "byte_size", nullable = false)
    @Getter
    private long byteSize;

    /** 이 시각이 지나면 파일을 지운다. 파일 정리가 늦어도 원본과 관찰은 이 시각부터 내주지 않는다. */
    @Column(name = "expires_at", nullable = false)
    @Getter
    private Instant expiresAt;

    /** 파일을 실제로 지운 시각. 접근 가능 여부는 삭제 요청과 함께 판정한다. */
    @Column(name = "deleted_at")
    @Getter
    private Instant deletedAt;

    /** 최초 삭제 요청이다. 파일 삭제가 실패해도 접근 차단을 유지한다. */
    @Column(name = "deletion_requested_at")
    @Getter
    private Instant deletionRequestedAt;

    /**
     * 만든 그림을 블로그 원고에 넣으려고 만든 사본이면 그 그림 행 번호다(ADR-20261120 / generated-image-draft).
     * 비서가 읽으려고 놓은 「내 파일」 문서의 사본이면 그 보관 행 번호다(docs/features/agent/file-space-read/design.md).
     *
     * <p>사본은 메시지에 묶지 않는다. 그래서 대화 화면과 사진 순번, 실행 입력의 사진 참조 목록에 나오지 않는다.
     * 사용자가 올린 사진이면 비어 있다. 대화 정리가 그림 행도 함께 지우므로 외래 키를 두지 않는다.
     */
    @Column(name = "source_artifact_id")
    @Getter
    private Long sourceArtifactId;


    private ChatAttachment(
        Long conversationId,
        Long uploadedByUserId,
        String originalName,
        String contentType,
        long byteSize,
        Instant expiresAt) {
        this.conversationId = conversationId;
        this.uploadedByUserId = uploadedByUserId;
        this.originalName = originalName;
        this.contentType = contentType;
        this.byteSize = byteSize;
        this.expiresAt = expiresAt;
    }


    /** 아직 메시지에 묶이지 않은 첨부를 만든다. 디스크 이름은 번호를 받은 뒤 채운다. */
    public static ChatAttachment of(
        Long conversationId,
        Long uploadedByUserId,
        String originalName,
        String contentType,
        long byteSize,
        Instant expiresAt) {
        return new ChatAttachment(
            conversationId, uploadedByUserId, originalName, contentType, byteSize, expiresAt);
    }


    /**
     * 서버가 만드는 사본이다. 만든 그림의 원고용 사본과 비서가 읽을 「내 파일」 문서의 사본에 쓴다.
     * 올린 사람은 대화 주인이고 메시지에는 묶지 않는다. 디스크 이름은 번호를 받은 뒤 채운다.
     */
    public static ChatAttachment serverCopy(
        Long conversationId,
        Long ownerUserId,
        Long sourceArtifactId,
        String originalName,
        String contentType,
        long byteSize,
        Instant expiresAt) {
        ChatAttachment copy = new ChatAttachment(
            conversationId, ownerUserId, originalName, contentType, byteSize, expiresAt);
        copy.sourceArtifactId = sourceArtifactId;
        return copy;
    }


    /**
     * 서버가 만든 사본인가. 원고에 넣을 그림의 사본과 비서가 읽을 「내 파일」 문서의 사본이다. 문서 사본은 {@link #isPhoto()} 가
     * 거짓이라 원고에 들어가지 않는다. 사본은 사용자가 보낸 첨부로 세지 않는다.
     */
    public boolean isServerCopy() {
        return sourceArtifactId != null;
    }


    /**
     * 사진인가. 아니면 문서(PDF, DOCX, MD, TXT)다. 줄인 사본, 원본 조회, 이미지 파트, 사진 순번은 사진만 쓴다
     * (docs/features/connectors/career-evidence/design.md 의 「대화 문서 첨부」).
     */
    public boolean isPhoto() {
        return contentType != null && contentType.startsWith("image/");
    }


    /** 사본을 다시 읽을 때 보관 기간을 늘린다. 더 이른 시각으로 줄이지 않는다. */
    public void keepUntil(Instant until) {
        if (until.isAfter(expiresAt)) {
            expiresAt = until;
        }
    }


    public void nameStoredFile(String storedName) {
        this.storedName = storedName;
    }


    /** 파일을 지웠다고 적는다. 이미 적혀 있으면 처음 시각을 그대로 둔다. */
    public void markDeleted(Instant now) {
        if (this.deletedAt == null) {
            this.deletedAt = now;
        }
    }


    public boolean isVisible() {
        return deletedAt == null && deletionRequestedAt == null;
    }


    /**
     * 요청자가 올렸지만 보내지 않아 하루 정리로 지운 첨부인가. 삭제 요청이 올린 뒤 하루가 지나서 들어왔으면 하루 정리다.
     * 입력창에서 바로 뺀 첨부는 하루 안에 요청이 들어와 여기 들지 않는다.
     */
    public boolean isUnsentCleanedFor(Long requesterId) {
        return requesterId != null && requesterId.equals(uploadedByUserId) && messageId == null && !isServerCopy()
            && deletionRequestedAt != null && createdAt() != null
            && !deletionRequestedAt.isBefore(createdAt().plus(UNSENT_RETENTION));
    }


    public void requestDeletion(Instant now) {
        if (deletionRequestedAt == null) {
            deletionRequestedAt = now;
        }
    }
}

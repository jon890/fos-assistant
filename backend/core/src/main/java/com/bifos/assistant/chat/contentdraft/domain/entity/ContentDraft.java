package com.bifos.assistant.chat.contentdraft.domain.entity;

import com.bifos.assistant.shared.domain.CreatedAtEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/** 원고 하나의 식별자와 현재 revision, 보관 기한이다. 제목과 본문은 {@link ContentDraftRevision} 의 암호문에만 둔다. */
@Entity
@Table(name = "content_draft")
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContentDraft extends CreatedAtEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, columnDefinition = "CHAR(36)")
    private String publicId;

    @Column(name = "conversation_id", nullable = false)
    private Long conversationId;

    /** 저장할 때의 주인이다. 현재 대화 주인과 매번 비교한다. */
    @Column(name = "owner_user_id", nullable = false)
    private Long ownerUserId;

    /** 마지막으로 받아들인 번호다. 그 revision 을 무효로 해도 줄이지 않는다. */
    @Column(name = "current_revision", nullable = false)
    private long currentRevision;

    /** 만든 때부터 30일과 참조한 첨부의 만료 가운데 이른 시각이다. 고칠 때 새 참조로 짧아질 수 있고 길어지지 않는다. */
    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;


    public ContentDraft(String publicId, Long conversationId, Long ownerUserId, Instant expiresAt) {
        this.publicId = publicId;
        this.conversationId = conversationId;
        this.ownerUserId = ownerUserId;
        this.currentRevision = 1;
        this.expiresAt = expiresAt;
    }
}

package com.bifos.assistant.chat.contentdraft.domain.entity;

import com.bifos.assistant.chat.contentdraft.domain.type.ContentDraftRevisionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 고치지 않는 원고 본문 한 판이다. 제목, 카테고리, 태그, 블록은 암호화한 {@code body} 에만 둔다.
 *
 * <p>무효로 할 때는 상태와 본문, key 를 한 update 로 함께 바꾸고, 지운 본문은 되살리지 않는다. 암호화를 쓸 수 없으면 평문으로 두지 않고 거절한다.
 */
@Entity
@Table(name = "content_draft_revision")
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ContentDraftRevision {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "draft_id", nullable = false)
    private Long draftId;

    @Column(name = "revision", nullable = false)
    private long revision;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private ContentDraftRevisionStatus status;

    @Column(name = "schema_version", nullable = false)
    private int schemaVersion;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "body", columnDefinition = "LONGTEXT")
    private String body;

    @Column(name = "body_key_id")
    private Long bodyKeyId;

    /**
     * 본문의 사진 블록이 가리키는 첨부다. position 순서이고 사진이 없으면 빈 목록이다. 본문을 지운 뒤에도 남아, 정리가 본문을 풀지 않고 참조를 본다.
     *
     * <p>첨부와 관찰에 외래 키가 없어 대응은 서비스가 잠금 안에서 확인한다. H2 와 MySQL 의 JSON 형 바인딩이 달라 칸은 JSON 형이 아닌 글이다.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "assets_json", nullable = false, columnDefinition = "LONGTEXT")
    private List<ContentDraftAsset> assets;


    public ContentDraftRevision(Long draftId, long revision, Instant now, String body, Long keyId, List<ContentDraftAsset> assets) {
        this.draftId = draftId;
        this.revision = revision;
        this.status = ContentDraftRevisionStatus.VALID;
        this.schemaVersion = 1;
        this.createdAt = now;
        this.body = body;
        this.bodyKeyId = keyId;
        this.assets = List.copyOf(assets);
    }
}

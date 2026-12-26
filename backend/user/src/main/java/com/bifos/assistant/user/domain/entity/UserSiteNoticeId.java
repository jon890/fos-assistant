package com.bifos.assistant.user.domain.entity;

import com.bifos.assistant.user.domain.type.SiteNoticeKind;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import java.io.Serializable;

/** 사용자와 안내의 종류, 사이트(등록 도메인)로 이루어진 안내 기록의 key 다. */
@Embeddable
public record UserSiteNoticeId(
    @Column(name = "user_id", nullable = false) Long userId,

    @Enumerated(EnumType.STRING) @Column(name = "kind", nullable = false, length = 16) SiteNoticeKind kind,

    @Column(name = "site", nullable = false, length = 253) String site)
    implements
        Serializable {
}

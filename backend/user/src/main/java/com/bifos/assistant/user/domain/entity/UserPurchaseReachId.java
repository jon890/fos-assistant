package com.bifos.assistant.user.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;

/** 사용자와 사이트(등록 도메인)로 이루어진 구매 단계의 key 다. */
@Embeddable
public record UserPurchaseReachId(
    @Column(name = "user_id", nullable = false) Long userId,

    @Column(name = "site", nullable = false, length = 253) String site)
    implements
        Serializable {
}

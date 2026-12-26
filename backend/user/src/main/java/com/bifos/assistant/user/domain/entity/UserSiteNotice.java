package com.bifos.assistant.user.domain.entity;

import com.bifos.assistant.user.domain.type.SiteNoticeKind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/** 한 사용자에게 한 사이트의 안내 하나를 보였다는 사실이다. 유일 제약이 같은 사실을 두 번 적지 않게 한다. */
@Entity
@Table(name = "user_site_notice", uniqueConstraints = @UniqueConstraint(name = "uk_user_site_notice", columnNames = {"user_id", "kind", "site"}))
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserSiteNotice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "kind", nullable = false, length = 16)
    private SiteNoticeKind kind;

    /** 등록 도메인이다. */
    @Column(name = "site", nullable = false, length = 253)
    private String site;
}

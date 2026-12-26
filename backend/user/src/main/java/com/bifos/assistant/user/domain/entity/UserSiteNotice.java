package com.bifos.assistant.user.domain.entity;

import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/** 한 사용자에게 한 사이트의 안내 하나를 보였다는 사실이다. 사실 전체가 key 라 같은 사실을 두 번 적지 못한다. */
@Entity
@Table(name = "user_site_notice")
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UserSiteNotice {

    @EmbeddedId
    private UserSiteNoticeId id;
}

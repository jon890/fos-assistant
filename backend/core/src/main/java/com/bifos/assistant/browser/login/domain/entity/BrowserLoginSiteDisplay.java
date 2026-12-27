package com.bifos.assistant.browser.login.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 로그인 사이트의 공개 표시다. 사용자와 그룹 기록에는 소속되지 않는다.
 *
 * <p>이름과 그림은 따로 확인하므로 확인한 로그인 호스트와 읽기 시작한 시각도 따로 갖는다. 로그인 호스트가 같은 카드에서만 다시 쓴다
 * ({@code docs/features/browser/in-chat-login/design.md} 의 「로그인 카드의 사이트 표시」).
 */
@Entity
@Table(name = "browser_login_site_display")
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BrowserLoginSiteDisplay {

    @Id
    @Column(name = "site", nullable = false, length = 253)
    private String site;

    @Column(name = "display_name", length = 256)
    private String displayName;

    @Column(name = "name_host", length = 253)
    private String nameHost;

    @Column(name = "name_read_at")
    private Instant nameReadAt;

    /** 최대 64×64 픽셀, 24 KiB 의 정지 PNG 다. */
    @Column(name = "icon_png", length = 24576)
    private byte[] iconPng;

    @Column(name = "icon_host", length = 253)
    private String iconHost;

    @Column(name = "icon_read_at")
    private Instant iconReadAt;
}

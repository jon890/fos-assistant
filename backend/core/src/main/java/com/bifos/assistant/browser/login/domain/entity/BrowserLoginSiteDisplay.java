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

/** 로그인 사이트의 공개 표시다. 사용자와 그룹 기록에는 소속되지 않는다. */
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

    @Column(name = "name_read_at", columnDefinition = "DATETIME(6)")
    private Instant nameReadAt;

    @Column(name = "icon_png", length = 24576)
    private byte[] iconPng;

    @Column(name = "icon_host", length = 253)
    private String iconHost;

    @Column(name = "icon_read_at", columnDefinition = "DATETIME(6)")
    private Instant iconReadAt;
}

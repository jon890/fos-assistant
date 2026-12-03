package com.bifos.assistant.hermes.application.dto;

import java.util.Set;

/**
 * 커넥터 카드의 아이콘과 링크다. 검증을 통과한 값만 담고, 없거나 틀린 칸은 null 이다(ADR-20261008 connector-card).
 *
 * @param icon {@code data:<media type>;base64,<data>} 형태의 data URL
 * @param link {@code https://} 로 시작하는 커넥터 소개나 서비스 주소
 * @param readmeUrl 커넥터 README의 {@code https://} 주소
 * @param linkKind 첫 링크의 종류. {@code service}, {@code project}, 직접 만든 서비스인 {@code own} 중 하나
 * @param release 버전과 바뀐 점. 없으면 {@link ConnectorRelease#NONE}
 * @param tier 등급. {@code stable} 또는 {@code experimental}. 화면 구역과 사용 사례 묶음에만 쓰고 권한 판정에는 쓰지 않는다
 */
public record ConnectorAppearance(
    String icon, String link, String readmeUrl, String linkKind, ConnectorRelease release, String tier) {


    /**
     * 대시보드 plugin 의 {@code LINK_KINDS} 와 같은 목록이다. 그 밖의 값은 {@code service} 로 읽는다.
     * {@link #NONE} 을 만들 때 생성자가 읽으므로 그보다 먼저 둔다.
     */
    private static final Set<String> LINK_KINDS = Set.of("service", "project", "own");

    public static final ConnectorAppearance NONE = new ConnectorAppearance(null, null);

    private static final String STABLE = "stable";

    public ConnectorAppearance {
        linkKind = linkKind != null && LINK_KINDS.contains(linkKind) ? linkKind : "service";
        release = release == null ? ConnectorRelease.NONE : release;
        tier = STABLE.equals(tier) ? STABLE : "experimental";
    }


    /** 등급을 모르는 옛 카탈로그와 호출자를 받는다. 실험으로 읽는다. */
    public ConnectorAppearance(String icon, String link, String readmeUrl, String linkKind, ConnectorRelease release) {
        this(icon, link, readmeUrl, linkKind, release, null);
    }


    /** 버전과 바뀐 점이 없는 옛 카탈로그와 호출자를 받는다. */
    public ConnectorAppearance(String icon, String link, String readmeUrl, String linkKind) {
        this(icon, link, readmeUrl, linkKind, ConnectorRelease.NONE);
    }


    /** README와 링크 종류가 없는 옛 카탈로그와 호출자를 받는다. */
    public ConnectorAppearance(String icon, String link) {
        this(icon, link, null, "service");
    }


    /** 플러그인이 안정으로 선언했는지다. 카탈로그에서 빠진 연결({@link #NONE})은 실험이다. */
    public boolean stable() {
        return STABLE.equals(tier);
    }
}

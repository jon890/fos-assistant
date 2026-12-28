package com.bifos.assistant.browser.domain;

import org.jspecify.annotations.Nullable;

/**
 * 켜진 브라우저 하나의 버전이다. 운영 배포 검사에 보여 주기만 한다. 버전이 다른지는 {@link BrowserHealth#OUTDATED} 로만 안다.
 *
 * @param release 그 브라우저를 켤 때 쓴 배포물의 이름. 모르면 비어 있다
 * @param commit 서비스가 알린 commit. 닿지 못했거나 알리지 않았으면 비어 있다
 * @param reachable 서비스가 서명이 확인된 응답으로 답했는가
 */
public record HostedVersion(@Nullable String release, @Nullable String commit, boolean reachable) {
}

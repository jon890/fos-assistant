package com.bifos.assistant.task.domain;

import java.time.Instant;

/**
 * 아침 브리핑이 내 브라우저로 읽는 웹 서비스 하나다({@code task.briefing_items} 의 {@code web} 목록,
 * docs/features/proactive/briefing-personalization/design.md 의 「저장」).
 *
 * @param id {@code w} 뒤 임의 16진 8자리. 목록 안에서 유일하다
 * @param name 저장한 로그인의 사이트 이름이나 등록 도메인. 더할 때 정하고 바꾸지 않는다
 * @param url 브리핑이 여는 {@code https} 주소
 * @param site {@code url} 호스트의 등록 도메인. 브라우저 범위 판정이 이 값으로 등록 사이트를 정한다
 * @param read 사용자가 쓴 「무엇을 읽을지」
 * @param loginRequired 마지막 읽기에서 로그인 줄을 냈는가. 다음에 읽으면 거짓이 된다
 */
public record BriefingWebService(String id, String name, String url, String site, String read, boolean enabled, boolean loginRequired,
    Instant addedAt) {
}

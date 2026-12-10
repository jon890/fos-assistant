package com.bifos.assistant.browser.domain;

/**
 * 플러그인이 맡는 사이트 하나다. 브라우저 서비스에 판정 목록으로 보낸다(docs/features/browser/browser-service/design.md 의 「사이트 판정 순서와 응답」).
 *
 * @param host 맡는 호스트. 그 아래 호스트도 맡는다
 * @param connectorId 맡는 플러그인 번호
 */
public record OwnedSite(String host, String connectorId) {
}

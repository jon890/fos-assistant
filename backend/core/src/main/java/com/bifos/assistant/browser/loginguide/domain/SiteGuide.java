package com.bifos.assistant.browser.loginguide.domain;

/**
 * 공용 작업 지식 하나가 연결 화면에 주는 안내다.
 *
 * @param name 작업 지식 제목
 * @param summary {@code summary} 절 본문. 없으면 null 이다
 * @param notice {@code terms} 절의 첫 줄. 없으면 null 이다
 */
public record SiteGuide(String name, String summary, String notice) {
}

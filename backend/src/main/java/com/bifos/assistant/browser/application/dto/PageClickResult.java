package com.bifos.assistant.browser.application.dto;

/**
 * 카드 없는 누르기의 결과와 그 탭의 사이트다.
 *
 * @param site 누른 탭 주소의 호스트. 탭에 붙기 전에 끝났으면 빈 글이다
 */
public record PageClickResult(PageClickStatus status, String site) {

    public static PageClickResult of(PageClickStatus status) {
        return new PageClickResult(status, "");
    }
}

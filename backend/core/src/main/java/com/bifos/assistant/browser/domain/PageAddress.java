package com.bifos.assistant.browser.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 두 주소가 같은 화면을 가리키는지 견줄 때 쓰는 모양이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PageAddress {

    /** 문서 안의 위치({@code #})와 끝의 {@code /} 를 뗀다. 이 둘만 다르면 같은 주소다. */
    public static String of(String url) {
        int fragment = url.indexOf('#');
        String page = (fragment < 0 ? url : url.substring(0, fragment)).strip();
        return page.endsWith("/") ? page.substring(0, page.length() - 1) : page;
    }
}

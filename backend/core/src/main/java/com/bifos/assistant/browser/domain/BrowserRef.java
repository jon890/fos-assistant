package com.bifos.assistant.browser.domain;

import java.util.Objects;

/**
 * 켠 브라우저 하나를 가리킨다. 뜻은 그것을 만든 {@link BrowserRuntime} 만 안다(docs/features/browser/browser-runtime/design.md 의 「번호」).
 *
 * <p>같은 프로필로 다시 켜도 새 값이다. 부르는 쪽은 저장하고, 같은지 견주고, 되돌려 줄 뿐 값을 풀어 읽지 않는다. {@link BrowserKey} 는 어느 일의 자리인지를
 * 가리키고 이 값은 그 자리에 지금 켜진 브라우저를 가리킨다.
 */
public record BrowserRef(String value) {

    public BrowserRef {
        Objects.requireNonNull(value, "value");
    }


    /** 로그에 풀어 적지 않게 값을 가린다. */
    @Override
    public String toString() {
        return "BrowserRef[***]";
    }
}

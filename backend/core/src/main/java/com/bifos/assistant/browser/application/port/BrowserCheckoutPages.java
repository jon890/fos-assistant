package com.bifos.assistant.browser.application.port;

import java.util.function.Predicate;

/** 판매처의 주문서 선언에 따라 조작을 막을 주소를 판정한다. 카탈로그를 읽지 못하면 조작을 보내지 않는다. */
public interface BrowserCheckoutPages {
    Predicate<String> blocked();
}

package com.bifos.assistant.browser.application.port;

import java.util.List;

/** 판매처가 주문서로 선언한 주소의 앞부분이다. 카탈로그를 읽지 못하면 조작을 보내지 않는다. */
public interface BrowserCheckoutPages {
    List<String> checkoutPages();
}

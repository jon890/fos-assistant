package com.bifos.assistant.browser.application.dto;

/** 화면은 그대로인데 서버가 첫 단계를 보내지 않은 까닭이다. 이름만 로그와 비서에게 가고 화면 글과 값은 담지 않는다. */
public enum PageActBlock {
    /** 그 번호의 요소가 화면에 없다. */
    ELEMENT_MISSING,
    /** 사람만 할 요소다. */
    HUMAN_ONLY,
    /** 결제 화면이라 모든 요소를 잠갔다. */
    PAYMENT_SCREEN,
    /** 비밀 칸과 한 양식이거나 비밀 칸이라 잠갔다. */
    PROTECTED_FORM,
    /** 플러그인이 맡은 주문서 주소다. */
    CHECKOUT_PAGE,
    /** 주문서 주소 목록을 지금 읽지 못해 결제 화면인지 확인하지 못했다. 잠시 뒤에는 될 수 있다. */
    CHECKOUT_UNCHECKED,
    /** 구매로 이어지는 요소다. */
    PURCHASE,
    /** 링크가 가는 주소를 열 수 없다. */
    LINK_ADDRESS,
    /** 화면의 주소를 읽지 못했거나 https 가 아니다. */
    PAGE_ADDRESS,
    /** 요청 하나에 담기지 않게 크다. */
    TOO_LARGE,
    /** 그 밖의 허락하지 않는 조작이다. */
    NOT_ALLOWED
}

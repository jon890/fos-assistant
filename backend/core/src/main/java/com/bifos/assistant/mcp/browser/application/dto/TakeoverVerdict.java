package com.bifos.assistant.mcp.browser.application.dto;

/** 사용자가 구매 화면을 직접 하겠다고 했는지 본 판단이다. */
public enum TakeoverVerdict {
    /** 직접 하겠다고 분명히 말했다. */
    YES,
    /** 그런 말이 없거나 거두었다. 판단을 부르는 횟수를 다 썼을 때도 이것이다. */
    NO,
    /** 판단이 실패했거나 답이 오지 않았다. 넘기지 않되, 다음 부름에서 다시 본다. */
    UNKNOWN
}

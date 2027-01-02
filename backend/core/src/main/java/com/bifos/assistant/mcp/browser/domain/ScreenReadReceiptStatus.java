package com.bifos.assistant.mcp.browser.domain;

/** 읽은 번호의 관측 결과다. 사이트에서 일이 되었는지와는 다르다. */
public enum ScreenReadReceiptStatus {
    MATCHED,
    MISSING,
    STALE,
    UNAVAILABLE
}

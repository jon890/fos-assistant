package com.bifos.assistant.mcp.browser.application.dto;

/** 간편인증 카드를 띄우지 않을 까닭이다. */
public enum SimpleAuthRefusal {
    /** 결제 화면이거나 결제를 보낸 뒤의 결제 인증 화면이다. */
    PAYMENT,
    /** 그 탭의 화면을 읽지 못했다. */
    UNREADABLE
}

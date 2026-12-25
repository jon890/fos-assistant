package com.bifos.assistant.browser.login.domain.type;

/** 요청 뒤의 화면이다. */
public enum SimpleAuthWatch {
    /** 칸이나 요청 단추가 남아 있거나 문서가 그대로다. 승인을 기다린다. */
    WAITING,
    /** 칸과 요청 단추가 사라지고 문서가 바뀌었다. 간편인증을 마쳤다. */
    DONE,
    /** 인증 탭이 닫혔다. */
    GONE,
    /** 인증 탭을 읽지 못했다. 브라우저가 꺼졌거나 서비스가 답하지 않는다. */
    UNREAD
}

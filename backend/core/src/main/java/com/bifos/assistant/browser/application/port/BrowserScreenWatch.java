package com.bifos.assistant.browser.application.port;

/** 사용자가 원격 화면을 열고 닫는 것을 듣는다. 화면을 여닫는 스레드에서 부르므로 오래 걸리는 일은 따로 돌린다. */
public interface BrowserScreenWatch {


    /** 화면을 열기 시작했다. 다른 화면으로 바꿔 연 때도 부른다. */
    void opened(Long userId);


    /** 보던 화면이 닫혔다. 다른 화면으로 바꿔 열어 닫힌 것은 부르지 않는다. */
    void closed(Long userId);
}

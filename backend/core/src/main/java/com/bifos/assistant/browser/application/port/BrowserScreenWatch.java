package com.bifos.assistant.browser.application.port;

import java.util.UUID;

/** 사용자가 넘기기 카드의 원격 화면을 열고 닫는 것을 듣는다. 카드 없이 연 화면은 알리지 않는다. 화면을 여닫는 스레드에서 부르므로 오래 걸리는 일은 따로 돌린다. */
public interface BrowserScreenWatch {

    /** 그 카드의 화면을 열기 시작했다. 사람이 화면을 보기 전에 부른다. 예외를 던지면 화면을 열지 않는다. */
    void opened(Long userId, UUID card);


    /** 그 카드의 화면이 닫혔다. 다른 카드의 화면으로 바꿔 열어 닫힌 때도 부르고, 같은 카드를 다시 연 때는 부르지 않는다. */
    void closed(Long userId, UUID card);
}

package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.port.BrowserScreenCards;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 화면을 넘긴 카드가 끝나면 그 카드로 연 화면을 닫는다(docs/features/browser/browser-per-subtask/design.md 의 「로그인과 화면」). 입력은 요청마다 카드를 다시
 * 보고, 이미 열린 화면은 여기서 끊는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BrowserScreenCardClose {

    private final BrowserScreens screens;
    private final BrowserScreenCards cards;


    /** 넘기기 카드가 바뀌었다. 카드를 읽지 못하면 화면을 두고, 다음 입력이 카드를 다시 본다. */
    @EventListener
    public void onOwnerChanged(BrowserOwnerChanged event) {
        try {
            screens.closeFinished(event.browserKey(), card -> cards.find(event.browserKey().userId(), card).isPresent());
        } catch (RuntimeException ex) {
            log.warn("finished card screen close failed userId={} kind={}", event.browserKey().userId(), ex.getClass().getSimpleName());
        }
    }
}

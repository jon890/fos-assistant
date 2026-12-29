package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.FakeRemoteScreen;
import com.bifos.assistant.browser.application.RecordingScreenSink;
import com.bifos.assistant.browser.domain.BrowserRef;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import java.util.UUID;
import org.springframework.test.util.ReflectionTestUtils;

/** 카드의 원격 화면을 실제 화면 관리 코드로 여닫는다. 브라우저 서비스와의 연결만 대역이고, 닫으면 원래 연결로 되돌린다. */
final class CardScreen implements AutoCloseable {
    private final BrowserScreens screens;
    private final Long userId;
    private final Object remote;


    private CardScreen(BrowserScreens screens, Long userId) {
        this.screens = screens;
        this.userId = userId;
        this.remote = ReflectionTestUtils.getField(screens, "remote");
    }


    static CardScreen open(BrowserScreens screens, Long userId, UUID card) {
        CardScreen opened = new CardScreen(screens, userId);
        ReflectionTestUtils.setField(screens, "remote", new FakeRemoteScreen());
        try {
            opened.show(card);
        } catch (RuntimeException ex) {
            opened.close();
            throw ex;
        }
        return opened;
    }


    /** 보던 화면을 그 카드의 화면으로 바꾼다. */
    void show(UUID card) {
        screens.open(userId, new BrowserSeat(userId, 1), card, new BrowserScreenLink.Target(new BrowserRef("test")), new RecordingScreenSink());
    }


    @Override
    public void close() {
        screens.close(userId);
        ReflectionTestUtils.setField(screens, "remote", remote);
    }
}

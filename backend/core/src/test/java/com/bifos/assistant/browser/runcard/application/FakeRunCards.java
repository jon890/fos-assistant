package com.bifos.assistant.browser.runcard.application;

import com.bifos.assistant.browser.runcard.application.port.BrowserRunCards;
import java.util.HashSet;
import java.util.Set;

/** 도는 루트와 열린 사람 카드가 있는 루트를 집합으로 정하는 테스트 대역이다. */
public final class FakeRunCards implements BrowserRunCards {

    public final Set<Long> running = new HashSet<>();
    public final Set<Long> waiting = new HashSet<>();
    public RuntimeException failure;


    @Override
    public boolean waiting(long rootExecutionId) {
        if (failure != null) {
            throw failure;
        }
        return waiting.contains(rootExecutionId);
    }


    @Override
    public boolean running(long rootExecutionId) {
        if (failure != null) {
            throw failure;
        }
        return running.contains(rootExecutionId);
    }


    /** 모든 루트가 도는 것으로 보는 대역이다. */
    public static BrowserRunCards allRunning() {
        return new BrowserRunCards() {
            @Override
            public boolean waiting(long rootExecutionId) {
                return false;
            }


            @Override
            public boolean running(long rootExecutionId) {
                return true;
            }
        };
    }
}

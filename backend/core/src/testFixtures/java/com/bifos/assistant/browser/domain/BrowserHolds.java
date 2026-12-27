package com.bifos.assistant.browser.domain;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import org.springframework.beans.factory.ObjectProvider;

/** 브라우저가 하나인 사용자의 로그인 잠금이다. 어느 일로 물어도 첫 자리다. */
public final class BrowserHolds {

    private BrowserHolds() {
    }


    @SuppressWarnings("unchecked")
    public static BrowserLoginHold login() {
        BrowserTurns turns = mock(BrowserTurns.class);
        when(turns.seat(any())).thenAnswer(call -> new BrowserSeat(call.<BrowserKey>getArgument(0).userId(), 1));
        ObjectProvider<BrowserTurns> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(turns);
        return new BrowserLoginHold(provider);
    }
}

package com.bifos.assistant.browser.domain;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;

/** 브라우저가 하나인 사용자의 로그인 잠금이다. 어느 일로 물어도 첫 자리다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BrowserHolds {

    public static BrowserLoginHold login() {
        return login(key -> new BrowserSeat(key.userId(), 1));
    }


    @SuppressWarnings("unchecked")
    public static BrowserLoginHold login(BrowserSeatMap seats) {
        ObjectProvider<BrowserSeatMap> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(seats);
        return new BrowserLoginHold(provider);
    }
}

package com.bifos.assistant.browser.application;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import static org.mockito.ArgumentMatchers.any;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwner;
import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerView;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 아무도 브라우저를 쓰지 않는 주인 판정의 대역이다. 화면과 되살리기를 만드는 테스트가 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestBrowserOwners {

    /** 주인이 늘 {@link BrowserOwner#NONE} 인 판정이다. */
    public static BrowserOwnership nobody() {
        BrowserOwnership owners = mock(BrowserOwnership.class);
        when(owners.owner(any(BrowserSeat.class))).thenReturn(BrowserOwner.NONE);
        when(owners.refreshed(any(BrowserSeat.class))).thenReturn(BrowserOwner.NONE);
        when(owners.view(any(BrowserSeat.class))).thenReturn(BrowserOwnerView.NOBODY);
        return owners;
    }


    /** 사람이 늘 쥔 판정이다. 원격 화면의 입력이 가는 화면 테스트가 쓴다. 사람만 입력한다(browser-lock 스펙 DECISION27). */
    public static BrowserOwnership human() {
        BrowserOwnership owners = mock(BrowserOwnership.class);
        when(owners.owner(any(BrowserSeat.class))).thenReturn(BrowserOwner.HUMAN);
        when(owners.refreshed(any(BrowserSeat.class))).thenReturn(BrowserOwner.HUMAN);
        when(owners.view(any(BrowserSeat.class))).thenReturn(new BrowserOwnerView(BrowserOwner.HUMAN, BrowserOwnerView.HANDED, null, 0));
        return owners;
    }


    /** 사람 차지와 승인 실행이 늘 없는 판정이다. */
    public static BrowserHumanCharge noCharge() {
        BrowserHumanCharge charge = mock(BrowserHumanCharge.class);
        when(charge.cached(anyLong())).thenReturn(HumanCharge.NOBODY);
        when(charge.read(anyLong())).thenReturn(HumanCharge.NOBODY);
        return charge;
    }
}

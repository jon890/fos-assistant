package com.bifos.assistant.testsupport;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.browser.application.BrowserScreens;
import com.bifos.assistant.browser.application.BrowserSeats;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.dto.BrowserSeatVacated;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.config.BrowserTurnProperties;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.shared.config.LiveProperties;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;

/** 자리 수 제한과 컨테이너 없이 도는 {@link BrowserTurns} 다. 자리 배정이 아니라 조작 차례를 보는 테스트가 쓴다. */
public final class TestBrowserTurns {

    private TestBrowserTurns() {
    }


    public static BrowserTurns turns(BrowserHumanCharge charge, BrowserTurnHolders holders, ApplicationEventPublisher events,
        LiveProperties<BrowserTurnProperties> properties, Clock clock) {
        Set<BrowserKey> assigned = Collections.synchronizedSet(new LinkedHashSet<>());
        BrowserSeats seats = mock(BrowserSeats.class);
        when(seats.assign(any())).thenAnswer(call -> {
            assigned.add(call.getArgument(0));
            return true;
        });
        when(seats.holds(any())).thenAnswer(call -> assigned.contains(call.<BrowserKey>getArgument(0)));
        when(seats.assigned()).thenAnswer(call -> new ArrayList<>(assigned));
        AtomicReference<BrowserTurns> turns = new AtomicReference<>();
        UserBrowserService browsers = mock(UserBrowserService.class);
        doAnswer(call -> {
            assigned.remove(call.<BrowserKey>getArgument(0));
            turns.get().onVacated(new BrowserSeatVacated(call.getArgument(0)));
            return null;
        }).when(browsers).vacate(any(BrowserKey.class));
        turns.set(new BrowserTurns(seats, charge, holders, events, properties, clock, provider(mock(BrowserScreens.class)), provider(browsers), mock(BackgroundTasks.class)));
        return turns.get();
    }


    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T bean) {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getObject()).thenReturn(bean);
        return provider;
    }
}

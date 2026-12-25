package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.lock.application.BrowserHumanCharge;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.orchestration.application.Subtasks;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

/** 다른 곳에서 로그인했을 때 함께 닫는 카드에 성공을 적는지 본다(docs/features/browser/login-card-reopen/design.md 의 "카드의 사이트"). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class WorkLoopLoggedInTest {

    private static final Instant NOW = Instant.parse("2026-12-25T03:00:00Z");
    private static final CurrentUser OWNER = new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER);

    @Mock
    Subtasks work;
    @Mock
    ReloginGate gate;
    @Mock
    AppUserRepository users;
    @Mock
    BrowserLogins logins;
    @Mock
    ConnectorHandoffs handoffs;
    @Mock
    ConnectorHandoffRepository handoffRows;
    @Mock
    Clock clock;
    @Mock
    BrowserHumanCharge charge;
    @Mock
    ConnectorActionBodies bodies;
    @Mock
    BrowserOwnership owners;
    @Mock
    CardBrowserKeys keys;
    @InjectMocks
    WorkLoopLoginRequests requests;


    @ParameterizedTest
    @CsvSource({"example.org, true, true", "example.org, false, true", "coupang.com, true, false", "coupang.com, false, false"})
    @DisplayName("다른 곳에서 로그인하면 카드의 로그인 탭이 그 사이트로 열려 있어도, 카드의 사이트가 그 사이트일 때만 카드에 성공을 적는다")
    void recordsOnlyCardsOfTheSite(String cardSite, boolean free, boolean recorded) {
        UUID cardId = UUID.randomUUID();
        ConnectorAction card = mock(ConnectorAction.class);
        when(card.id()).thenReturn(3L);
        when(keys.of(card)).thenReturn(browser(OWNER.id()));
        when(card.userId()).thenReturn(OWNER.id());
        when(card.publicId()).thenReturn(cardId);
        when(card.loginSite()).thenReturn(cardSite);
        when(card.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", NOW));
        when(clock.instant()).thenReturn(NOW);
        when(gate.enterExpiry(browser(OWNER.id()))).thenReturn(free);
        when(charge.read(browser(OWNER.id()))).thenReturn(new HumanCharge(false, NOW, null));
        when(users.findByIdForUpdate(OWNER.id())).thenReturn(Optional.of(mock(AppUser.class)));
        when(work.locked(anyLong(), any())).thenAnswer(call -> call.<Function<Instant, Object>>getArgument(1).apply(NOW));
        when(handoffRows.findOpenHandoffsSince(OWNER.id(), NOW)).thenReturn(List.of(card));
        when(handoffRows.closeLogin(any(), any(), any(), any(), any(), any())).thenReturn(1);
        when(logins.site(any(), eq(cardId))).thenReturn(Optional.of("example.org"));

        requests.loggedIn(OWNER, browser(OWNER.id()), "example.org");

        verify(handoffs, times(free ? 1 : 0)).finishClosed(card, false, HandoffOutcome.DONE);
        verify(handoffRows, times(free && recorded ? 1 : 0)).confirmClosedLogin(3L, OWNER.id());
        verify(handoffRows, times(!free && recorded ? 1 : 0)).confirmLogin(cardId, OWNER.id());
    }
}

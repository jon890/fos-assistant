package com.bifos.assistant.connector.handoff.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.LoginApprovals;
import com.bifos.assistant.browser.login.application.LoginCardFollow;
import com.bifos.assistant.browser.login.application.LoginWaits;
import com.bifos.assistant.browser.login.application.ProviderLogins;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.HandoffLoginDisplays;
import com.bifos.assistant.connector.action.application.HandoffOpenings;
import com.bifos.assistant.connector.action.application.dto.HandoffNotice;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** 접힌 로그인 카드의 뒤 따라가기가 알린 것을 넘기기가 받아 다시 알리고, 알림 줄을 남기고, 끝난 카드를 닫는지 본다(in-chat-login 설계 「PR11 접힌 줄과 서버 단계」). */
@DisplayName("접힌 로그인 카드의 알림과 닫기")
class HandoffLoginSignalsTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private static final Long CONVERSATION = 30L;
    private static final UUID HANDOFF = UUID.randomUUID();

    private final ConnectorHandoffRepository actions = mock(ConnectorHandoffRepository.class);
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final ReloginGate gate = mock(ReloginGate.class);
    private final LoginCardFollow follow = mock(LoginCardFollow.class);
    private final HandoffButtons buttons = mock(HandoffButtons.class);
    private final HandoffOpenings openings = mock(HandoffOpenings.class);
    private final ConversationNotices notices = mock(ConversationNotices.class);
    private final AppUserRepository users = mock(AppUserRepository.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final HandoffLoginTurns turns = mock(HandoffLoginTurns.class);
    private final HandoffLoginDisplays displays = mock(HandoffLoginDisplays.class);
    private final HandoffLogins api = new HandoffLogins(actions, logins, gate, mock(HandoffRelogins.class), mock(LoginApprovals.class),
        mock(ProviderLogins.class), turns, mock(SimpleAuths.class), new LoginWaits(mock(BrowserLoginDriver.class),
            Clock.systemUTC()),
        follow, buttons, openings, notices, users, transactions, mock(BackgroundTasks.class), cardKeys(), displays);
    private ConnectorAction open;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        when(gate.enterCard(anyLong())).thenReturn(true);
        when(turns.touched(any())).thenReturn(true);
        doAnswer(call -> {
            ((Consumer<TransactionStatus>)call.getArgument(0)).accept(mock(TransactionStatus.class));
            return null;
        }).when(transactions).executeWithoutResult(any());
        open = mock(ConnectorAction.class);
        when(open.publicId()).thenReturn(HANDOFF);
        when(open.userId()).thenReturn(OWNER.id());
        when(open.conversationId()).thenReturn(CONVERSATION);
        when(open.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(open));
        when(displays.decorate(any(), any(), any())).thenAnswer(call -> call.getArgument(2));
    }


    @Test
    @DisplayName("값을 넣어 카드가 접히면(WORKING) 뒤 따라가기를 그 넘기기로 시작하고, 접히지 않은 응답이면 시작하지 않는다")
    void startsFollowOnlyWhenCollapsed() {
        LoginCardState working = new LoginCardState("naver.com", "네이버", LoginStep.CREDENTIALS, List.of(), null, null).asWorking(LoginCardMarks.CREDENTIALS);
        when(logins.submit(eq(browser(OWNER.id())), eq(HANDOFF), anyString(), any(), any())).thenReturn(working);

        assertThat(api.submit(OWNER, CONVERSATION, HANDOFF, values()).step()).isEqualTo(LoginStep.WORKING);
        verify(follow).start(browser(OWNER.id()), HANDOFF, api);

        LoginCardState unknown = new LoginCardState("naver.com", "네이버", LoginStep.UNKNOWN, List.of(), null, null);
        when(logins.submit(eq(browser(OWNER.id())), eq(HANDOFF), anyString(), any(), any())).thenReturn(unknown);
        api.submit(OWNER, CONVERSATION, HANDOFF, values());
        verify(follow).start(any(), any(), any());
    }


    @Test
    @DisplayName("사이트 거부로 다시 펼치면 넘기기를 이미 알렸어도 한 건 더 알리고, 사이트 문구를 넣은 정해 둔 문장의 알림 줄을 그 대화에 남긴다")
    void rejectedReopenNotifiesAndPostsLine() {
        var state = new LoginCardState("example.com", "example.com", LoginStep.REJECTED, List.of(), null, null);
        var selected = state.withDisplay("처음 고른 공개 이름 & Co.", null, null).withSite("잠시 뒤 다시 시도해 주세요", null);
        when(displays.decorate(OWNER.id(), HANDOFF, state)).thenReturn(selected);
        api.reopened(HANDOFF, browser(OWNER.id()), state);

        verify(openings).renotify(eq(open), eq(HandoffNotice.of("처음 고른 공개 이름 & Co. (example.com)")));
        verify(notices).post(CONVERSATION,
            "처음 고른 공개 이름 & Co. (example.com) 사이트가 로그인을 받지 않았어요(잠시 뒤 다시 시도해 주세요). 화면에서 직접 로그인해 주세요");
    }


    @Test
    @DisplayName("인증번호 단계로 다시 펼치면 알림만 한 건 내고 알림 줄은 남기지 않으며, 다시 펼칠 때마다 한 건씩이다")
    void codeReopenNotifiesEachTime() {
        var state = new LoginCardState("naver.com", "네이버", LoginStep.CODE, List.of(), null, null);
        api.reopened(HANDOFF, browser(OWNER.id()), state);
        api.reopened(HANDOFF, browser(OWNER.id()), state);

        verify(openings, times(2)).renotify(eq(open), any(HandoffNotice.class));
        verify(notices, never()).post(anyLong(), anyString());
    }


    @Test
    @DisplayName("이미 닫힌 넘기기나 남의 넘기기면 다시 펼쳐도 알리지 않는다")
    void closedHandoffIsNotNotified() {
        api.reopened(HANDOFF, browser(99L), new LoginCardState("naver.com", "네이버", LoginStep.WRONG, List.of(), null, null));

        verify(openings, never()).renotify(any(), any());
    }


    @Test
    @DisplayName("알림 줄은 거부 문구가 없으면 앞 문장만이고 다른 단계에는 없다")
    void noticeLines() {
        assertThat(HandoffLogins.noticeLine(LoginStep.REJECTED, "쿠팡", null)).contains("쿠팡 사이트가 로그인을 받지 않았어요. 화면에서 직접 로그인해 주세요");
        assertThat(HandoffLogins.noticeLine(LoginStep.HUMAN, "쿠팡", null)).isEmpty();
    }


    @Test
    @DisplayName("끝난 접힌 카드는 아직 열려 있으면 넘기기 주인으로 서버가 대신 닫는 입구로 닫고, 웹이 먼저 닫았으면 아무것도 하지 않는다")
    void finishedClosesOpenHandoff() {
        AppUser user = mock(AppUser.class);
        when(user.id()).thenReturn(OWNER.id());
        when(user.email()).thenReturn(OWNER.email());
        when(user.displayName()).thenReturn(OWNER.displayName());
        when(user.groupId()).thenReturn(OWNER.groupId());
        when(user.role()).thenReturn(OWNER.role());
        when(users.findById(OWNER.id())).thenReturn(Optional.of(user));

        api.closeFinished(HANDOFF, OWNER.id());
        verify(buttons).closeForGiveBack(OWNER, open);

        ConnectorAction closed = mock(ConnectorAction.class);
        when(closed.userId()).thenReturn(OWNER.id());
        ActionHandoff done = mock(ActionHandoff.class);
        when(done.closedAt()).thenReturn(Instant.now());
        when(closed.handoff()).thenReturn(done);
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(closed));
        api.closeFinished(HANDOFF, OWNER.id());
        verify(buttons, never()).closeForGiveBack(OWNER, closed);
    }


    private static LoginValues values() {
        return new LoginValues(Map.of("password", "fos-test-secret-Sg5".getBytes(StandardCharsets.UTF_8)));
    }
}

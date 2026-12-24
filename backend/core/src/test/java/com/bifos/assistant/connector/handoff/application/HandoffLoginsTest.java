package com.bifos.assistant.connector.handoff.application;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.browser.login.application.LoginWaits;
import com.bifos.assistant.browser.login.application.LoginCardFollow;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.HandoffOpenings;
import com.bifos.assistant.connector.action.application.HandoffLoginDisplays;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.user.infra.AppUserRepository;
import org.springframework.transaction.support.TransactionTemplate;
import com.bifos.assistant.browser.login.application.LoginApprovals;
import com.bifos.assistant.browser.login.application.ProviderLogins;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthUnconfirmed;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 로그인 카드의 칸 API 가 주인의 대화에 있는 열린 로그인 넘기기에만 닿는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」). */
@DisplayName("로그인 카드의 칸 API 주인 확인")
class HandoffLoginsTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "owner@example.com", "주인", 1L, UserRole.MEMBER);
    private static final CurrentUser ADMIN = new CurrentUser(8L, "admin@example.com", "관리자", 1L, UserRole.ADMIN);
    private static final Long CONVERSATION = 30L;
    private static final UUID HANDOFF = UUID.randomUUID();

    private final ConnectorHandoffRepository actions = mock(ConnectorHandoffRepository.class);
    private final BrowserLogins logins = mock(BrowserLogins.class);
    private final ReloginGate gate = mock(ReloginGate.class);
    private final HandoffRelogins relogins = mock(HandoffRelogins.class);
    private final LoginApprovals approvals = mock(LoginApprovals.class);
    private final SimpleAuths simpleAuths = mock(SimpleAuths.class);
    private final HandoffLoginTurns turns = mock(HandoffLoginTurns.class);
    private final LoginWaits follows = new LoginWaits(mock(BrowserLoginDriver.class), Clock.systemUTC());
    private final ConversationNotices notices = mock(ConversationNotices.class);
    private final HandoffLogins api = new HandoffLogins(actions, logins, gate, relogins, approvals, mock(ProviderLogins.class),
        turns, simpleAuths, follows, mock(LoginCardFollow.class), mock(HandoffButtons.class), mock(HandoffOpenings.class),
        notices, mock(AppUserRepository.class), mock(TransactionTemplate.class), mock(BackgroundTasks.class),
        cardKeys(), mock(HandoffLoginDisplays.class));


    @BeforeEach
    void setUp() {
        when(gate.enterCard(anyLong())).thenReturn(true);
        when(turns.touched(any())).thenReturn(true);
    }


    /** 그 로그인 넘기기를 낸 실행이다. 판단이 이 실행의 에이전트 profile 로 돈다. */
    private static final Long ORIGIN = 41L;


    private static ConnectorAction action(Long userId, Long conversationId, ActionHandoff handoff) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.userId()).thenReturn(userId);
        when(action.conversationId()).thenReturn(conversationId);
        when(action.handoff()).thenReturn(handoff);
        when(action.originExecutionId()).thenReturn(ORIGIN);
        return action;
    }


    private static LoginValues values() {
        return new LoginValues(Map.of("password", "fos-test-secret-Hn4".getBytes(StandardCharsets.UTF_8)));
    }


    @Test
    @DisplayName("주인의 열린 로그인 넘기기면 그 넘기기의 탭과 넘기기를 낸 실행으로 진행 기록을 부른다")
    void reachesOwnOpenLogin() {
        ConnectorAction action = action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        LoginCardState state = new LoginCardState("naver.com", "네이버", LoginStep.CREDENTIALS, List.of("username", "password"), null, "TAB1");
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN)).thenReturn(state);

        assertThat(api.view(OWNER, CONVERSATION, HANDOFF)).isEqualTo(state);
    }


    @Test
    @DisplayName("그 넘기기의 다시 로그인이 도는 동안 카드는 칸 없이 relogging 이고, 그 브라우저의 다시 로그인 중 카드 제출과 원격 화면은 BROWSER_LOGIN_BUSY 다")
    void reloggingAndBusy() {
        ConnectorAction action = action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        when(relogins.running(HANDOFF)).thenReturn(true);

        LoginCardState state = api.view(OWNER, CONVERSATION, HANDOFF);
        assertThat(state.notice()).isEqualTo("relogging");
        assertThat(state.fields()).isEmpty();
        verify(logins, never()).view(any(), any(), anyString(), any());

        when(gate.enterCard(OWNER.id())).thenReturn(false);
        LoginValues values = values();
        assertThatThrownBy(() -> api.submit(OWNER, CONVERSATION, HANDOFF, values))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        assertThat(values.get("password").orElseThrow()).containsOnly((byte)0);
        assertThatThrownBy(() -> api.screen(OWNER, CONVERSATION, HANDOFF))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        verify(logins, never()).submit(any(), any(), anyString(), any());
        assertThat(api.action(OWNER, CONVERSATION, HANDOFF, "0123456789abcdef").notice()).isEqualTo("relogging");

        when(relogins.running(HANDOFF)).thenReturn(false);
        assertThatThrownBy(() -> api.action(OWNER, CONVERSATION, HANDOFF, "0123456789abcdef"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        assertThatThrownBy(() -> api.retry(OWNER, CONVERSATION, HANDOFF))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        verifyNoInteractions(approvals);
    }


    @Test
    @DisplayName("(c) 다른 카드의 로그인을 따라가는 넘기기는 칸 없이 elsewhere 로 보이고 제출과 원격 화면은 BROWSER_LOGIN_BUSY 이며, 앞 카드가 닫히면 보통 카드다")
    void followerShowsElsewhereUntilTheLeaderCloses() {
        ConnectorAction action = action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        UUID leaderId = UUID.randomUUID();
        ConnectorAction leader = action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB0", Instant.now()));
        when(actions.findByPublicId(leaderId)).thenReturn(Optional.of(leader));
        when(gate.enterCard(OWNER.id())).thenReturn(true);
        follows.follow(HANDOFF, leaderId, "naver.com");

        LoginCardState state = api.view(OWNER, CONVERSATION, HANDOFF);

        assertThat(state.notice()).isEqualTo("elsewhere");
        assertThat(state.siteName()).isEqualTo("네이버");
        assertThat(state.fields()).isEmpty();
        verify(logins, never()).view(any(), any(), anyString(), any());
        assertThatThrownBy(() -> api.submit(OWNER, CONVERSATION, HANDOFF, new LoginValues(Map.of("password", "x".getBytes(StandardCharsets.UTF_8)))))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));
        assertThatThrownBy(() -> api.screen(OWNER, CONVERSATION, HANDOFF))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_LOGIN_BUSY));

        // 앞 카드를 그만뒀다. 따라가던 넘기기는 보통 로그인 카드가 된다
        when(actions.findByPublicId(leaderId)).thenReturn(Optional.empty());
        LoginCardState own = new LoginCardState("naver.com", "네이버", LoginStep.CREDENTIALS, List.of("username", "password"), null, "TAB1");
        when(logins.view(browser(OWNER.id()), HANDOFF, "TAB1", ORIGIN)).thenReturn(own);

        assertThat(api.view(OWNER, CONVERSATION, HANDOFF)).isEqualTo(own);
        assertThat(follows.following(HANDOFF)).isEmpty();
    }


    @Test
    @DisplayName("(c) 앞 카드가 로그인으로 닫힌 직후 닫힘 사건보다 먼저 온 상태 읽기는 따라가기 기록을 지우지 않고, 그만둔 앞 카드면 지운다")
    void readBeforeTheCloseEventKeepsFollowingADoneLeader() {
        ConnectorAction action = action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        UUID leaderId = UUID.randomUUID();
        ActionHandoff done = ActionHandoff.open(HandoffNeed.LOGIN, "TAB0", Instant.now());
        done.close(Instant.now(), HandoffOutcome.DONE);
        ConnectorAction doneLeader = action(OWNER.id(), CONVERSATION, done);
        when(actions.findByPublicId(leaderId)).thenReturn(Optional.of(doneLeader));
        follows.follow(HANDOFF, leaderId, "naver.com");

        assertThat(api.view(OWNER, CONVERSATION, HANDOFF).notice()).isEqualTo("elsewhere");
        assertThat(follows.following(HANDOFF)).as("닫힘 사건이 이 넘기기를 닫을 수 있게 기록이 남아야 한다").isPresent();

        ActionHandoff stopped = ActionHandoff.open(HandoffNeed.LOGIN, "TAB0", Instant.now());
        stopped.close(Instant.now(), HandoffOutcome.STOPPED);
        ConnectorAction stoppedLeader = action(OWNER.id(), CONVERSATION, stopped);
        when(actions.findByPublicId(leaderId)).thenReturn(Optional.of(stoppedLeader));

        api.view(OWNER, CONVERSATION, HANDOFF);
        assertThat(follows.following(HANDOFF)).isEmpty();
    }


    @Test
    @DisplayName("주인의 열린 로그인 넘기기면 승인 카드의 단추와 다시 요청이 그 넘기기의 탭으로 진행 기록을 부른다")
    void reachesApprovals() {
        ConnectorAction action = action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        LoginCardState state = new LoginCardState("naver.com", "네이버", LoginStep.HUMAN, List.of(), null, "TAB1");
        when(approvals.action(browser(OWNER.id()), HANDOFF, "TAB1", "0123456789abcdef")).thenReturn(state);
        when(approvals.retry(browser(OWNER.id()), HANDOFF, "TAB1")).thenReturn(state);

        assertThat(api.action(OWNER, CONVERSATION, HANDOFF, "0123456789abcdef")).isEqualTo(state);
        assertThat(api.retry(OWNER, CONVERSATION, HANDOFF)).isEqualTo(state);
        verify(gate, times(2)).leaveCard(OWNER.id());
    }


    @Test
    @DisplayName("값을 다시 받는 카드를 돌려줄 때는 로그인이 끝난 넘기기로 적지 않아 서버가 카드를 먼저 닫지 않고, 정말 끝난 카드를 돌려줄 때만 적는다")
    void reenterCardIsNotConfirmed() {
        ConnectorAction action = action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now()));
        when(action.publicId()).thenReturn(HANDOFF);
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        LoginCardState reenter = new LoginCardState("naver.com", "네이버", LoginStep.DONE, List.of("username", "password"), "reenter", null);
        when(approvals.retry(browser(OWNER.id()), HANDOFF, "TAB1")).thenReturn(reenter);
        when(approvals.action(browser(OWNER.id()), HANDOFF, "TAB1", "0123456789abcdef"))
            .thenReturn(new LoginCardState("naver.com", "네이버", LoginStep.DONE, List.of(), null, null));

        assertThat(api.retry(OWNER, CONVERSATION, HANDOFF)).isEqualTo(reenter);
        verify(turns, never()).confirmed(any(), any());

        api.action(OWNER, CONVERSATION, HANDOFF, "0123456789abcdef");
        verify(turns).confirmed(HANDOFF, OWNER.id());
    }


    @Test
    @DisplayName("남의 넘기기, 다른 대화, 로그인이 아닌 넘기기, 탭 없는 넘기기는 관리자라도 없는 대화와 같고 받은 값을 지우며 원격 화면 열기와 마치기도 같다")
    void hidesOtherHandoffs() {
        List<ConnectorAction> others = List.of(
            action(OWNER.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now())),
            action(OWNER.id(), 31L, ActionHandoff.open(HandoffNeed.LOGIN, "TAB1", Instant.now())),
            action(ADMIN.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.CAPTCHA, "TAB1", Instant.now())),
            action(ADMIN.id(), CONVERSATION, ActionHandoff.open(HandoffNeed.LOGIN, null, Instant.now())));

        for (ConnectorAction other : others) {
            when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(other));
            LoginValues values = values();

            assertThatThrownBy(() -> api.submit(ADMIN, CONVERSATION, HANDOFF, values))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
            assertThat(values.get("password").orElseThrow()).containsOnly((byte)0);
            assertThatThrownBy(() -> api.screen(ADMIN, CONVERSATION, HANDOFF))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
            assertThatThrownBy(() -> api.done(ADMIN, CONVERSATION, HANDOFF))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
            assertThatThrownBy(() -> api.action(ADMIN, CONVERSATION, HANDOFF, "0123456789abcdef"))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
            assertThatThrownBy(() -> api.retry(ADMIN, CONVERSATION, HANDOFF))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
        }
        verifyNoInteractions(approvals);
        verify(logins, never()).submit(any(), any(), anyString(), any());
        verify(logins, never()).screen(any(), any(), anyString());
        verify(logins, never()).done(any(), any());
    }


    private static final SimpleAuthPlan PLAN = new SimpleAuthPlan("auth.example.com", List.of(new SimpleAuthPlan.Target("button|앱", "앱")),
        List.of(new SimpleAuthPlan.Field("name", new SimpleAuthPlan.Target("input|이름", "이름"), List.of())),
        new SimpleAuthPlan.Target("button|인증 요청", "인증 요청"), null);


    private ConnectorAction simpleAuthAction(Long userId, HandoffNeed need) {
        ConnectorAction action = action(userId, CONVERSATION, ActionHandoff.open(need, "TAB1", Instant.now()));
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.toolName()).thenReturn(ControlPlaneActions.BROWSER_SIMPLE_AUTH);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.BROWSER_SIMPLE_AUTH));
        when(action.executableArgs()).thenReturn(Optional.of(PLAN.json()));
        when(actions.findByPublicId(HANDOFF)).thenReturn(Optional.of(action));
        return action;
    }


    @Test
    @DisplayName("주인의 열린 간편인증 넘기기면 줄의 인자에서 읽은 화면 요소와 넘기기의 탭으로 요청하고, 사람이 한 요청이라 실행 번호는 없다")
    void reachesOwnOpenSimpleAuth() {
        simpleAuthAction(OWNER.id(), HandoffNeed.SIMPLE_AUTH);
        SimpleAuthValues values = new SimpleAuthValues(Map.of("name", "홍길동".getBytes(StandardCharsets.UTF_8)));

        api.simpleAuthSubmit(OWNER, CONVERSATION, HANDOFF, values);

        verify(simpleAuths).submit(browser(OWNER.id()), HANDOFF, "example.com", PLAN, "TAB1", values, null);
        verify(gate).leaveCard(OWNER.id());
    }


    @Test
    @DisplayName("간편인증 요청이 갔는지 끝까지 모르면 그 대화에 휴대폰을 확인하라고 알린다")
    void tellsToCheckPhoneWhenUnconfirmed() {
        simpleAuthAction(OWNER.id(), HandoffNeed.SIMPLE_AUTH);

        api.onSimpleAuthUnconfirmed(new SimpleAuthUnconfirmed(HANDOFF));

        verify(notices).post(CONVERSATION, HandoffLogins.SIMPLE_AUTH_UNCONFIRMED);
    }


    @Test
    @DisplayName("남의 넘기기, 로그인 넘기기, 인자가 풀리지 않거나 해시가 다른 줄이면 간편인증 카드는 없는 대화와 같은 응답이고 받은 값을 지운다")
    void simpleAuthRefusesOthers() {
        simpleAuthAction(ADMIN.id(), HandoffNeed.SIMPLE_AUTH);
        assertThatThrownBy(() -> api.simpleAuthView(OWNER, CONVERSATION, HANDOFF)).isInstanceOf(ApiException.class)
            .extracting(ex -> ((ApiException)ex).code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND);

        simpleAuthAction(OWNER.id(), HandoffNeed.LOGIN);
        assertThatThrownBy(() -> api.simpleAuthView(OWNER, CONVERSATION, HANDOFF)).isInstanceOf(ApiException.class);

        ConnectorAction unreadable = simpleAuthAction(OWNER.id(), HandoffNeed.SIMPLE_AUTH);
        when(unreadable.executableArgs()).thenReturn(Optional.empty());
        byte[] name = "홍길동".getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> api.simpleAuthSubmit(OWNER, CONVERSATION, HANDOFF, new SimpleAuthValues(Map.of("name", name))))
            .isInstanceOf(ApiException.class);
        assertThat(name).containsOnly((byte)0);
        verify(simpleAuths, never()).submit(any(), any(), anyString(), any(), anyString(), any(), any());
    }
}

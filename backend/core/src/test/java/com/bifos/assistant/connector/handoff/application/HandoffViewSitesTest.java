package com.bifos.assistant.connector.handoff.application;

import static org.mockito.ArgumentMatchers.any;
import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.login.infra.repository.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.browser.login.infra.repository.BrowserSavedLoginRepository;
import com.bifos.assistant.connector.action.application.HandoffLoginDisplays;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.browser.application.dto.LeftTabUrls;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.connector.handoff.application.dto.HandoffView;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 넘기기 응답의 탭 주소가 필요한 사이트 이름 채우기를 본다(docs/features/browser/handoff-screen/design.md 의 「서버의 비서 글(3번)」 4). 브라우저는 대역이다. */
@DisplayName("넘기기 응답의 사이트 이름 채우기")
class HandoffViewSitesTest {

    private static final Instant AT = Instant.parse("2026-12-10T01:00:00Z");
    private final BrowserLeftTabs tabs = mock(BrowserLeftTabs.class);
    private final LoginSiteDisplays displays = new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class));
    private final HandoffLoginDisplays loginDisplays = mock(HandoffLoginDisplays.class);
    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final SimpleAuths auths = mock(SimpleAuths.class);
    private final HandoffViewSites sites = new HandoffViewSites(tabs, cardKeys(), displays, loginDisplays, actions, auths);


    private static HandoffView view(String connectorId, String tab, Instant at, String siteName) {
        return new HandoffView(UUID.randomUUID(), connectorId, "제목", HandoffNeed.LOGIN, tab, at, null, null, 3L, null, null, siteName);
    }


    @Test
    @DisplayName("Control Plane 넘기기 가운데 이름이 비고 탭이 있는 것만 한 번 읽은 탭 주소로 채운다. 플러그인과 이미 이름이 있는 것은 그대로다")
    void fillsOnlyControlPlaneTabViews() {
        when(tabs.urls(browser(7L))).thenReturn(Optional.of(new LeftTabUrls(AT.minusSeconds(60),
            Map.of("T1", "https://nid.naver.com/login", "T2", "https://accounts.kakao.com/login", "T9", "https://shop.example.com"))));
        List<HandoffView> views = List.of(view(ControlPlaneActions.CONNECTOR_ID, "T1", AT, null), view(ControlPlaneActions.CONNECTOR_ID, "T2", AT, null),
            view("naver-shopping", "T9", AT, null), view(ControlPlaneActions.CONNECTOR_ID, "T9", AT, "타임트리"));

        assertThat(sites.fill(7L, views)).extracting(HandoffView::siteName)
            .containsExactly(LoginSites.name("naver.com"), LoginSites.name("kakao.com"), null, "타임트리");
        verify(tabs, times(1)).urls(browser(7L));
    }


    @Test
    @DisplayName("이름을 채울 카드를 낸 일이 여럿이어도 사용자의 브라우저는 한 번만 읽는다")
    void readsOnceForManyWorks() {
        AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.userId()).thenReturn(7L);
        when(execution.subtaskId()).thenReturn(5L);
        when(executions.findById(31L)).thenReturn(Optional.of(execution));
        when(tabs.urls(browser(7L, "subtask:5"))).thenReturn(Optional.of(new LeftTabUrls(AT.minusSeconds(60),
            Map.of("T1", "https://nid.naver.com/login", "T2", "https://accounts.kakao.com/login"))));

        assertThat(new HandoffViewSites(tabs, new CardBrowserKeys(executions), displays, loginDisplays, actions, auths).fill(7L, List.of(loginView(31L, "T1"), loginView(32L, "T2"))))
            .extracting(HandoffView::siteName)
            .containsExactly(LoginSites.name("naver.com"), LoginSites.name("kakao.com"));
        verify(tabs, times(1)).urls(any());
    }


    private static HandoffView loginView(Long originExecutionId, String tab) {
        return new HandoffView(UUID.randomUUID(), ControlPlaneActions.CONNECTOR_ID, "제목", HandoffNeed.LOGIN, tab, AT, null, null, originExecutionId, null, null, null);
    }


    @Test
    @DisplayName("이름을 채운 뒤 Control Plane 넘기기의 tab 은 비워 응답하고, 플러그인 넘기기의 tab 은 그대로 둔다. 브라우저가 꺼져도 비운다")
    void clearsControlPlaneTab() {
        when(tabs.urls(browser(7L))).thenReturn(Optional.of(new LeftTabUrls(AT.minusSeconds(60), Map.of("T1", "https://nid.naver.com/login"))));
        List<HandoffView> views = List.of(view(ControlPlaneActions.CONNECTOR_ID, "T1", AT, null), view("naver-shopping", "T9", AT, null));

        List<HandoffView> filled = sites.fill(7L, views);

        assertThat(filled).extracting(HandoffView::tab).containsExactly(null, "T9");
        assertThat(filled.getFirst().siteName()).isEqualTo(LoginSites.name("naver.com"));
        when(tabs.urls(browser(7L))).thenReturn(Optional.empty());
        assertThat(sites.fill(7L, views)).extracting(HandoffView::tab).containsExactly(null, "T9");
    }


    @Test
    @DisplayName("브라우저가 꺼졌거나 탭 목록을 읽지 못하면 이름은 null 이고 목록은 그대로다")
    void browserOffLeavesNull() {
        when(tabs.urls(browser(7L))).thenReturn(Optional.empty());
        List<HandoffView> views = List.of(view(ControlPlaneActions.CONNECTOR_ID, "T1", AT, null));

        assertThat(sites.fill(7L, views)).extracting(HandoffView::siteName).containsOnlyNulls();
    }


    @Test
    @DisplayName("넘긴 뒤 브라우저가 다시 켜졌거나 탭이 없어졌으면 그 넘기기의 이름은 null 이다")
    void restartedOrGoneTabIsNull() {
        when(tabs.urls(browser(7L))).thenReturn(Optional.of(new LeftTabUrls(AT.plusSeconds(60), Map.of("T1", "https://nid.naver.com/login"))));

        assertThat(sites.fill(7L, List.of(view(ControlPlaneActions.CONNECTOR_ID, "T1", AT, null), view(ControlPlaneActions.CONNECTOR_ID, "T5",
            AT.plusSeconds(120), null)))).extracting(HandoffView::siteName).containsOnlyNulls();
    }


    @Test
    @DisplayName("채울 넘기기가 없으면 브라우저를 부르지 않는다")
    void noTabViewsSkipBrowser() {
        sites.fill(7L, List.of(view("naver-shopping", "T1", AT, null), view(ControlPlaneActions.CONNECTOR_ID, null, AT, null)));

        verify(tabs, never()).urls(any());
    }


    @Test
    @DisplayName("탭으로 채운 siteName은 이름표나 도메인이고, 이름표와 다른 공개 이름은 publicSiteName으로만 나간다")
    void keepsLabelInSiteNameAndPublishesDifferentName() {
        UUID id = UUID.randomUUID();
        ConnectorAction action = mock(ConnectorAction.class);
        when(actions.findByPublicId(id)).thenReturn(Optional.of(action));
        when(loginDisplays.name(action, "naver.com", "nid.naver.com")).thenReturn("네이버 로그인");
        when(tabs.urls(browser(7L))).thenReturn(Optional.of(new LeftTabUrls(AT.minusSeconds(60), Map.of("T1", "https://nid.naver.com/login"))));
        HandoffView named = new HandoffView(id, ControlPlaneActions.CONNECTOR_ID, "제목", HandoffNeed.LOGIN, "T1", AT, null, null, 3L, null, null, null);

        HandoffView filled = sites.fill(7L, List.of(named)).getFirst();

        assertThat(filled.siteName()).isEqualTo(LoginSites.name("naver.com"));
        assertThat(filled.publicSiteName()).isEqualTo("네이버 로그인");
        verify(loginDisplays).name(eq(action), eq("naver.com"), eq("nid.naver.com"));
    }


    @Test
    @DisplayName("사이트 이름이 100자를 넘으면 앞 100자만 남긴다. 계약의 maxLength 와 웹이 자르는 길이가 같아 응답이 계약을 어기지 않는다")
    void siteNameIsCutToContractMax() {
        String longName = "가".repeat(HandoffView.SITE_NAME_MAX + 20);

        assertThat(view(ControlPlaneActions.CONNECTOR_ID, "T1", AT, null).withSiteName(longName).siteName()).isEqualTo("가".repeat(100));
        assertThat(view(ControlPlaneActions.CONNECTOR_ID, "T1", AT, "가".repeat(100)).siteName()).hasSize(100);
        assertThat(view(ControlPlaneActions.CONNECTOR_ID, "T1", AT, null).siteName()).isNull();
    }


    private static HandoffView handed(HandoffNeed need, String tab, String note, String guide) {
        return new HandoffView(UUID.randomUUID(), ControlPlaneActions.CONNECTOR_ID, "제목", need, tab, AT, null, null, 3L, note, guide, null);
    }


    @Test
    @DisplayName("앞서 보낸 인증 요청이 갔는지 모르는 사이트의 넘기기에만 휴대폰 확인 표시를 붙인다. 다른 사이트와 자기 카드가 있는 로그인, 간편인증 넘기기에는 붙이지 않는다")
    void marksOnlyUnconfirmedSite() {
        when(tabs.urls(browser(7L))).thenReturn(Optional.of(new LeftTabUrls(AT.minusSeconds(60),
            Map.of("T1", "https://login.example.com/auth", "T2", "https://shop.other.com/"))));
        when(auths.unconfirmedAt(7L, "example.com")).thenReturn(Optional.of(AT));

        assertThat(sites.fill(7L, List.of(handed(HandoffNeed.UNEXPECTED_PAGE, "T1", null, null), handed(HandoffNeed.DEVICE_CHECK, "T1", null, null),
            handed(HandoffNeed.UNEXPECTED_PAGE, "T2", null, null), handed(HandoffNeed.LOGIN, "T1", null, null), handed(HandoffNeed.SIMPLE_AUTH, "T1", null, null))))
                .extracting(HandoffView::authUnconfirmed).containsExactly(true, true, false, false, false);
    }


    @Test
    @DisplayName("다시 보낸 요청이 간 것이 확실해져 기억이 지워지면 열려 있던 넘기기의 휴대폰 확인 표시도 사라진다")
    void clearsMarkWhenSettled() {
        when(tabs.urls(browser(7L))).thenReturn(Optional.of(new LeftTabUrls(AT.minusSeconds(60), Map.of("T1", "https://login.example.com/auth"))));
        when(auths.unconfirmedAt(7L, "example.com")).thenReturn(Optional.of(AT), Optional.empty());
        List<HandoffView> views = List.of(handed(HandoffNeed.UNEXPECTED_PAGE, "T1", null, null));

        assertThat(sites.fill(7L, views).getFirst().authUnconfirmed()).isTrue();
        assertThat(sites.fill(7L, views).getFirst().authUnconfirmed()).isFalse();
    }


    @Test
    @DisplayName("결제와 결제 인증 넘기기에 휴대폰 확인 표시가 붙어도 결제 안내와 비서 글은 잘리거나 바뀌지 않는다")
    void keepsPaymentNoteBesideMark() {
        when(tabs.urls(browser(7L))).thenReturn(Optional.of(new LeftTabUrls(AT.minusSeconds(60), Map.of("T1", "https://pay.example.com/order"))));
        when(auths.unconfirmedAt(7L, "example.com")).thenReturn(Optional.of(AT));
        String note = "가".repeat(200);
        String guide = "나".repeat(40);

        assertThat(sites.fill(7L, List.of(handed(HandoffNeed.PAYMENT, "T1", note, guide), handed(HandoffNeed.PAYMENT_AUTH, "T1", note, guide))))
            .allSatisfy(view -> {
                assertThat(view.authUnconfirmed()).isTrue();
                assertThat(view.note()).isEqualTo(note);
                assertThat(view.guide()).isEqualTo(guide);
            });
    }
}

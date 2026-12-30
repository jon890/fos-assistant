package com.bifos.assistant.mcp.browser.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.mcp.application.McpBrowserTabDefinitions;
import com.bifos.assistant.proactive.check.application.port.BriefingWebServices.ResumeScope;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.hermes.config.HermesProperties;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Web;
import com.bifos.assistant.proactive.check.application.port.BriefingWebOutcomes.Outcome;
import com.bifos.assistant.proactive.check.application.port.BriefingWebServices;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.shared.domain.type.UserRole;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 아침 브리핑 트리와 [이어 하기] 읽기 turn 의 브라우저 범위 판정을 본다(docs/features/proactive/briefing-personalization/design.md 의 「브리핑 트리의 브라우저
 * 경계」, 「서비스마다의 시간과 결과」). 주소는 지어낸 값이고 시간은 시계를 옮겨 본다.
 */
class BriefingBrowserScopeTest {
    private static final McpBrowserTabDefinitions RESOURCES = new McpBrowserTabDefinitions();

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private static final Instant START = Instant.parse("2026-11-02T22:00:00Z");
    private static final Web CALENDAR = new Web("w1", "example.com", "https://calendar.example.com/home", "example.com", "오늘 일정");
    private static final Web NEWS = new Web("w2", "example.org", "https://news.example.org/today", "example.org", "머리기사");
    private static final long ROOT = 31L;

    private final ProactiveCheckGuard checks = mock(ProactiveCheckGuard.class);
    private final BriefingWebServices services = mock(BriefingWebServices.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final LoginPages pages = mock(LoginPages.class);
    private final TestClock clock = new TestClock();
    private BriefingBrowserScope scope;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        clock.set(START);
        HermesProperties hermes = mock(HermesProperties.class);
        when(hermes.backgroundRunTimeout()).thenReturn(Duration.ofMinutes(30));
        when(hermes.runTimeout()).thenReturn(Duration.ofMinutes(15));
        LiveProperties<HermesProperties> live = mock(LiveProperties.class);
        when(live.current()).thenReturn(hermes);
        when(services.limits()).thenReturn(new BriefingWebServices.Limits(Duration.ofMinutes(5), Duration.ofSeconds(20)));
        when(services.enabled(OWNER.id())).thenReturn(List.of(CALENDAR, NEWS));
        when(services.resumed(anyLong(), anyLong())).thenReturn(Optional.empty());
        when(checks.checkOf(any())).thenReturn(Optional.empty());
        when(tabs.screenSince(browser(OWNER.id(), "turn:" + ROOT))).thenReturn(Optional.of(START.minusSeconds(60)));
        scope = new BriefingBrowserScope(checks, services, live, tabs, pages, clock, RESOURCES);
    }


    @Test
    @DisplayName("브리핑 루트는 등록 웹 서비스와 다른 공개 사이트 주소를 모두 열 수 있다")
    void briefingRootOpensPublicSites() {
        McpCaller caller = briefingRoot();
        BrowserScopeAccess access = scope.access(caller);

        assertThat(access.scoped()).isTrue();
        assertThat(scope.beforeOpen(access.root(), "https://calendar.example.com/home")).isEmpty();
        assertThat(scope.beforeOpen(access.root(), "https://m.example.com/week")).as("같은 등록 도메인의 다른 호스트").isEmpty();
        assertThat(scope.beforeOpen(access.root(), "https://shop.example.net/")).isEmpty();
    }


    @Test
    @DisplayName("이 실행이 열지 않은 화면과, 사람이 화면을 가져갔다 돌려준 뒤의 화면은 not_opened_here 로 거절한다")
    void onlyScreensOpenedByThisRootAreHandled() {
        McpCaller caller = briefingRoot();
        BrowserScopeAccess access = scope.access(caller);

        assertThat(text(scope.beforeScreen(access.root(), browser(OWNER.id(), "turn:" + ROOT)))).contains("not_opened_here");

        open(access, caller, CALENDAR.url(), CALENDAR.url());
        assertThat(scope.beforeScreen(access.root(), browser(OWNER.id(), "turn:" + ROOT))).isEmpty();

        // 사람이나 다른 일이 화면을 가져갔다 돌려주면 화면 시각이 새로 적힌다
        when(tabs.screenSince(browser(OWNER.id(), "turn:" + ROOT))).thenReturn(Optional.of(clock.instant().plusSeconds(5)));
        assertThat(text(scope.beforeScreen(access.root(), browser(OWNER.id(), "turn:" + ROOT)))).contains("not_opened_here");
    }


    @Test
    @DisplayName("이어 하기에서 다른 도메인으로 간 화면은 로그인 화면일 때만 받는다")
    void otherDomainIsAcceptedOnlyAsLoginScreen() {
        when(services.resumed(OWNER.id(), 71L)).thenReturn(Optional.of(new ResumeScope(List.of(CALENDAR))));
        McpCaller caller = caller(execution(71L, null), null);
        BrowserScopeAccess access = scope.access(caller);
        assertThat(scope.beforeOpen(access.root(), CALENDAR.url())).isEmpty();

        verdict(ScreenVerdict.LOGIN);
        assertThat(scope.afterOpen(access.root(), caller, "TAB1", "https://accounts.example.net/login")).as("열자마자 넘어간 로그인 화면").isEmpty();
        verdict(ScreenVerdict.NOT_LOGIN);
        assertThat(text(scope.onPage(access.root(), caller, "TAB1", "ads.example.net"))).contains("outside_service");
        verdict(ScreenVerdict.FAILED);
        assertThat(text(scope.onPage(access.root(), caller, "TAB1", "ads.example.net"))).contains("login_check_failed");

        assertThat(scope.onPage(access.root(), caller, "TAB1", "calendar.example.com")).as("서비스의 사이트는 판단 없이 받는다").isEmpty();
    }


    @Test
    @DisplayName("브리핑은 간편 로그인의 제공자처럼 다른 도메인 화면으로 넘어가도 화면을 판단하지 않고, 로그인하지 못하면 읽던 서비스가 로그인 필요로 남는다")
    void briefingKeepsServiceOnProviderScreen() {
        McpCaller caller = briefingRoot();
        BrowserScopeAccess access = scope.access(caller);
        open(access, caller, CALENDAR.url(), CALENDAR.url());

        assertThat(scope.onPage(access.root(), caller, "TAB1", "accounts.example.net")).isEmpty();
        scope.loginRequired(access.root());

        verifyNoInteractions(pages);
        assertThat(scope.finish(OWNER.id(), ROOT, List.of(CALENDAR))).containsEntry(CALENDAR.id(), Outcome.LOGIN_REQUIRED);
    }


    @Test
    @DisplayName("서비스마다 처음 연 때부터 5분이 지나면 그 서비스만 service_time_up 이고 다른 서비스는 읽는다")
    void eachServiceHasItsOwnFiveMinutes() {
        McpCaller caller = briefingRoot();
        BrowserScopeAccess access = scope.access(caller);
        open(access, caller, CALENDAR.url(), CALENDAR.url());

        clock.advance(Duration.ofMinutes(5));

        assertThat(text(scope.beforeScreen(access.root(), browser(OWNER.id(), "turn:" + ROOT)))).contains("service_time_up");
        assertThat(text(scope.beforeWait(access.root()))).contains("service_time_up");
        assertThat(text(scope.beforeOpen(access.root(), CALENDAR.url()))).as("같은 서비스를 다시 열어도 마감은 처음 연 때부터다").contains("service_time_up");
        assertThat(scope.beforeOpen(access.root(), NEWS.url())).as("다른 서비스는 자기 5분을 받는다").isEmpty();
    }


    @Test
    @DisplayName("실행 한도가 1분 아래로 남으면 모든 브라우저 도구를 run_time_up 으로 거절해 답을 쓸 시간을 남긴다")
    void browserStopsOneMinuteBeforeRunLimit() {
        McpCaller caller = briefingRoot();
        BrowserScopeAccess access = scope.access(caller);
        open(access, caller, CALENDAR.url(), CALENDAR.url());

        clock.set(START.plus(Duration.ofMinutes(29)));

        assertThat(text(scope.beforeOpen(access.root(), NEWS.url()))).contains("run_time_up");
        assertThat(text(scope.beforeScreen(access.root(), browser(OWNER.id(), "turn:" + ROOT)))).contains("run_time_up");
    }


    @Test
    @DisplayName("브리핑이 맡긴 실행과 웹 서비스가 없는 브리핑, 사건 살펴보기 트리도 브라우저를 읽는다")
    void treesWithoutRegisteredWebServicesCanRead() {
        McpCaller delegated = caller(execution(32L, ROOT), CheckTrigger.BRIEFING);
        assertThat(scope.access(delegated)).as("맡긴 실행").isEqualTo(BrowserScopeAccess.NONE);

        when(services.enabled(OWNER.id())).thenReturn(List.of());
        McpCaller emptyRoot = caller(execution(41L, null), CheckTrigger.BRIEFING);
        assertThat(scope.access(emptyRoot).scoped()).as("웹 서비스가 없는 브리핑").isTrue();

        McpCaller event = caller(execution(51L, null), CheckTrigger.EVENT);
        assertThat(scope.access(event)).as("사건 살펴보기의 루트").isEqualTo(BrowserScopeAccess.NONE);
        McpCaller eventChild = caller(execution(52L, 51L), CheckTrigger.EVENT);
        assertThat(scope.access(eventChild)).as("사건 살펴보기의 맡긴 실행").isEqualTo(BrowserScopeAccess.NONE);
    }


    @Test
    @DisplayName("프로필 처음 나누기의 루트와 맡긴 실행은 브라우저를 거절한다")
    void restrictedMemoryTreeRefusesBrowser() {
        assertThat(scope.access(caller(execution(53L, null), CheckTrigger.PROFILE_SEED)).refusal()).isNotNull();
        assertThat(scope.access(caller(execution(54L, 53L), CheckTrigger.PROFILE_SEED)).refusal()).isNotNull();
    }


    @Test
    @DisplayName("보통 대화와 다른 살펴보기는 판정하지 않아 도구가 지금 그대로 돈다")
    void ordinaryRunsAreNotJudged() {
        assertThat(scope.access(caller(execution(61L, null), null))).isEqualTo(BrowserScopeAccess.NONE);
        assertThat(scope.access(caller(execution(62L, null), CheckTrigger.MANUAL))).isEqualTo(BrowserScopeAccess.NONE);
    }


    @Test
    @DisplayName("[이어 하기] 읽기 turn 의 루트는 그 항목의 웹 서비스 하나만 범위이고, 그 turn 이 맡긴 실행은 거절한다")
    void resumeTurnIsScopedToItsOneService() {
        when(services.resumed(OWNER.id(), 71L)).thenReturn(Optional.of(new ResumeScope(List.of(NEWS))));
        McpCaller root = caller(execution(71L, null), null);
        McpCaller child = caller(execution(72L, 71L), null);

        BrowserScopeAccess access = scope.access(root);

        assertThat(access.scoped()).isTrue();
        assertThat(access.root().briefing()).isFalse();
        assertThat(scope.beforeOpen(access.root(), NEWS.url())).isEmpty();
        assertThat(text(scope.beforeOpen(access.root(), CALENDAR.url()))).contains("outside_service");
        assertThat(scope.access(child).refusal()).isNotNull();
    }


    @Test
    @DisplayName("[이어 하기] 읽기 turn 인데 그 서비스를 지웠거나 껐거나 실행을 적지 못했으면 루트와 맡긴 실행의 브라우저 도구를 모두 거절한다")
    void resumeTurnWithoutServiceIsRefusedNotUnscoped() {
        when(services.resumed(OWNER.id(), 81L)).thenReturn(Optional.of(new ResumeScope(List.of())));

        BrowserScopeAccess root = scope.access(caller(execution(81L, null), null));
        BrowserScopeAccess child = scope.access(caller(execution(82L, 81L), null));

        assertThat(root.scoped()).isFalse();
        assertThat(root.refusal()).as("보통 대화의 권한으로 풀리지 않는다").isNotNull();
        assertThat(String.valueOf(root.refusal())).contains("읽기만 하는 일");
        assertThat(child.refusal()).isNotNull();
    }


    @Test
    @DisplayName("[이어 하기] 읽기 turn 은 그 서비스의 로그인 화면이 아닌 화면을 읽었을 때만 로그인 필요 표시를 끄고, 같은 도메인의 로그인 화면이나 판단 실패에는 끄지 않는다")
    void resumeTurnClearsLoginMarkOnRead() {
        when(services.resumed(OWNER.id(), 71L)).thenReturn(Optional.of(new ResumeScope(List.of(NEWS))));
        McpCaller root = caller(execution(71L, null), null);
        BrowserScopeAccess access = scope.access(root);
        open(access, root, NEWS.url(), NEWS.url());

        verdict(ScreenVerdict.LOGIN);
        scope.read(access.root(), root, "T1", "news.example.org");
        verify(services, never()).readAgain(anyLong(), anyString());

        verdict(ScreenVerdict.FAILED);
        scope.read(access.root(), root, "T1", "news.example.org");
        verify(services, never()).readAgain(anyLong(), anyString());

        verdict(ScreenVerdict.NOT_LOGIN);
        scope.read(access.root(), root, "T1", "news.example.org");
        scope.read(access.root(), root, "T1", "news.example.org");

        verify(services, times(1)).readAgain(OWNER.id(), "w2");
    }


    @Test
    @DisplayName("[이어 하기] 여럿이 한 turn 으로 합쳐지면 그 루트는 누른 서비스 모두를 차례로 읽는다")
    void mergedResumeTurnReadsEveryPickedService() {
        when(services.resumed(OWNER.id(), 71L)).thenReturn(Optional.of(new ResumeScope(List.of(CALENDAR, NEWS))));
        McpCaller root = caller(execution(71L, null), null);

        BrowserScopeAccess access = scope.access(root);

        assertThat(access.scoped()).isTrue();
        assertThat(scope.beforeOpen(access.root(), CALENDAR.url())).isEmpty();
        assertThat(scope.beforeOpen(access.root(), NEWS.url())).isEmpty();
        assertThat(text(scope.beforeOpen(access.root(), "https://shop.example.net/"))).contains("outside_service");
    }


    @Test
    @DisplayName("끝 처리는 서비스마다 읽음, 로그인 필요, 읽지 못함을 돌려주고 이 실행이 연 화면을 빈 화면으로 보낸다")
    void finishReturnsOutcomesAndClosesScreen() {
        McpCaller caller = briefingRoot();
        BrowserScopeAccess access = scope.access(caller);
        open(access, caller, CALENDAR.url(), CALENDAR.url());
        scope.read(access.root(), caller, "T1", "calendar.example.com");
        open(access, caller, NEWS.url(), NEWS.url());
        scope.loginRequired(access.root());
        Web shop = new Web("w3", "example.net", "https://shop.example.net/", "example.net", "배송");

        Map<String, Outcome> outcomes = scope.finish(OWNER.id(), ROOT, List.of(CALENDAR, NEWS, shop));

        assertThat(outcomes).containsEntry("w1", Outcome.READ).containsEntry("w2", Outcome.LOGIN_REQUIRED).containsEntry("w3", Outcome.NOT_READ);
        verify(tabs).blankScreen(browser(OWNER.id(), "turn:" + ROOT));
        verify(services, never()).readAgain(anyLong(), anyString());
    }


    @Test
    @DisplayName("로그인이 필요했던 서비스도 다시 로그인한 뒤 읽으면 읽음으로 바뀐다")
    void readAfterLoginRequiredBecomesRead() {
        McpCaller caller = briefingRoot();
        BrowserScopeAccess access = scope.access(caller);
        open(access, caller, CALENDAR.url(), CALENDAR.url());
        scope.loginRequired(access.root());

        scope.read(access.root(), caller, "T1", "calendar.example.com");

        assertThat(scope.finish(OWNER.id(), ROOT, List.of(CALENDAR))).containsEntry("w1", Outcome.READ);
    }


    @Test
    @DisplayName("사람이 화면을 가져간 뒤에 끝나면 화면을 건드리지 않고, 브라우저 도구를 부르지 않은 브리핑은 모두 읽지 못함이다")
    void finishLeavesScreenTakenByPerson() {
        McpCaller caller = briefingRoot();
        BrowserScopeAccess access = scope.access(caller);
        open(access, caller, CALENDAR.url(), CALENDAR.url());
        when(tabs.screenSince(browser(OWNER.id(), "turn:" + ROOT))).thenReturn(Optional.of(clock.instant().plusSeconds(5)));

        scope.finish(OWNER.id(), ROOT, List.of(CALENDAR));

        verify(tabs, never()).blankScreen(any());
        assertThat(scope.finish(OWNER.id(), 99L, List.of(CALENDAR))).containsEntry("w1", Outcome.NOT_READ);
    }


    @Test
    @DisplayName("브리핑 루트만 화면 카드와 거절 알림 줄을 남기지 않는다")
    void onlyBriefingRootIsQuiet() {
        McpCaller briefing = briefingRoot();
        scope.access(briefing);
        when(services.resumed(OWNER.id(), 71L)).thenReturn(Optional.of(new ResumeScope(List.of(NEWS))));
        McpCaller resume = caller(execution(71L, null), null);
        scope.access(resume);

        assertThat(scope.quiet(briefing)).isTrue();
        assertThat(scope.quiet(resume)).isFalse();
    }


    private void open(BrowserScopeAccess access, McpCaller caller, String url, String arrived) {
        assertThat(scope.beforeOpen(access.root(), url)).isEmpty();
        assertThat(scope.afterOpen(access.root(), caller, "TAB1", arrived)).isEmpty();
    }


    private void verdict(ScreenVerdict verdict) {
        when(pages.screen(any(), anyLong(), anyLong(), anyString(), anyBoolean()))
            .thenReturn(new LoginScreenCheck(verdict, "https://accounts.example.net/login", true, "example.net"));
    }


    private McpCaller briefingRoot() {
        return caller(execution(ROOT, null), CheckTrigger.BRIEFING);
    }


    private McpCaller caller(AgentExecution origin, CheckTrigger trigger) {
        if (trigger != null) {
            ProactiveCheck check = mock(ProactiveCheck.class);
            when(check.trigger()).thenReturn(trigger);
            when(checks.checkOf(origin)).thenReturn(Optional.of(check));
        }
        return new McpCaller(OWNER, origin, new McpCallContext("root", "root", "call_1"));
    }


    private static AgentExecution execution(long id, Long rootId) {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(id);
        when(origin.treeRootId()).thenReturn(rootId == null ? id : rootId);
        when(origin.startedAt()).thenReturn(START);
        return origin;
    }


    private static String text(Optional<Map<String, Object>> refusal) {
        assertThat(refusal).isPresent();
        return String.valueOf(refusal.get());
    }
}

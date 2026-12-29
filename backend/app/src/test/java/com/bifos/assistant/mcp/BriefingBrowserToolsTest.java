package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.bifos.assistant.browser.lock.application.BrowserTurnSeats;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.domain.BrowserSeat;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.FakeBrowserScreens;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.UserBrowserSweeper;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.BriefingBrowserScope;
import com.bifos.assistant.mcp.browser.application.dto.BrowserScopeAccess;
import com.bifos.assistant.browser.login.application.BriefingLoginCard;
import com.bifos.assistant.browser.login.application.LoginCards;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.shared.error.ApiException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Web;
import com.bifos.assistant.proactive.check.application.port.BriefingWebOutcomes;
import com.bifos.assistant.proactive.check.application.port.BriefingWebOutcomes.Outcome;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.BriefingWebReads;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeCdpTargets;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.testsupport.SwitchableLoginJudgeRuns;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실제 HTTP 경계에서 아침 브리핑 트리의 브라우저 도구가 넣은 웹 서비스만 읽는지 본다(docs/features/proactive/briefing-personalization/spec.md 의 REQ6,
 * REQ7, REQ8, 설계 「브리핑 트리의 브라우저 경계」). Chrome 의 탭 창구와 컨테이너, 로그인 화면 판단만 대역이다. 주소는 지어낸 값이고 시간은 시계를 옮겨 본다.
 */
@BackendIntegrationTest
@OverrideProperties({"assistant.browser.enabled=true", "hermes.run-timeout=30m", "hermes.background-run-timeout=30m"})
class BriefingBrowserToolsTest {
    private static final String PROFILE = "mcp-briefing-browser";
    private static final String TITLE_OF_CHAT = "브리핑 브라우저 대화";
    /** {@link McpCallSigner} 가 만드는 실행 줄의 시작 시각 1분 뒤다. 실행 한도와 서비스 마감을 이 시계로 센다. */
    private static final Instant NOW = Instant.parse("2026-09-29T00:01:00Z");
    private static final String MAIL = "https://mail.example.com/inbox";
    private static final String NOT_LOGIN = "{\"login\": false}";
    private static final String LOGIN_PAGE = """
        {"result":{"value":{"url":"https://mail.example.com/login","document":"D1","title":"로그인","text":"로그인","elements":[
        {"ref":"e1","kind":"input","label":"아이디","input_type":"text"},
        {"ref":"e2","kind":"input","label":"비밀번호","input_type":"password"},
        {"ref":"e3","kind":"button","label":"로그인"}]}}}""";
    /** 달력 화면이다. 넘기는 단추와 탭, 지우는 단추와 제출 단추, 글 칸이 함께 있다. */
    private static final String CALENDAR = """
        {"result":{"value":{"url":"https://mail.example.com/inbox","title":"달력","text":"11월 4일 10시 회의","elements":[
        {"ref":"e1","kind":"link","effect":"link:test","label":"다음 쪽","href":"https://mail.example.com/inbox?page=2","free_click":true},
        {"ref":"e2","kind":"button","label":"다음 달","effect":"blocked"},
        {"ref":"e3","kind":"button","label":"주간","effect":"blocked"},
        {"ref":"e4","kind":"button","label":"일정 삭제","effect":"blocked"},
        {"ref":"e5","kind":"button","label":"검색"},
        {"ref":"e6","kind":"input","label":"제목","input_type":"text"},
        {"ref":"e7","kind":"link","effect":"link:test","label":"광고","href":"https://ads.example.org/landing","free_click":true},
        {"ref":"e8","kind":"link","label":"링크 메뉴","href":"https://ads.example.org/menu","effect":"blocked"},
        {"ref":"e9","kind":"link","label":"월간","href":"https://mail.example.com/month","effect":"blocked"}]}}}""";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ConnectorActionRepository actions;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    UserBrowserService browsers;

    @Autowired
    BrowserAgentControl control;

    @Autowired
    FakeCdpTargets cdp;

    @Autowired
    FakeBrowserScreens service;

    @Autowired
    SwitchableLoginJudgeRuns judgeRuns;

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    BriefingWebReads webSettings;

    @Autowired
    BriefingWebOutcomes outcomes;

    @Autowired
    TestClock clock;

    @Autowired
    ExecutionEventRepository events;

    @Autowired
    MemoryRepository memories;

    @Autowired
    TaskKnowledgeTrail trail;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    BrowserOwnership owners;

    @Autowired
    BriefingBrowserScope scope;

    @Autowired
    SavedLogins savedLogins;

    @Autowired
    LoginCards loginCards;

    @Autowired
    BrowserTurnSeats turnSeats;

    @Autowired
    UserBrowserSweeper sweeper;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private String token;
    private String root;
    private Conversation conversation;
    private AgentExecution run;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        dad = users.save(AppUser.of("briefing-web-" + UUID.randomUUID() + "@example.com", "아빠", 4474L, UserRole.MEMBER));
        people.save(AllowedPerson.of(dad.email(), dad.displayName(), PROFILE));
        token = tokens.issue(PROFILE, "briefing-browser").rawToken();
        Agent agent = agents.save(Agent.of(
            "briefing-browser-agent", "브리핑 비서", PROFILE, "http://runtime.test/p/" + PROFILE, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, dad.id()));
        conversation = conversations.save(Conversation.startedBy(dad.id(), TITLE_OF_CHAT, agent.id(), NOW));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
        cdp.pages.add(new BrowserWindow("TAB1", "새 탭", "about:blank"));
        cdp.pageRead = CALENDAR;
        judgeRuns.answer(NOT_LOGIN);
        briefings.ensure(dad.id()).orElseThrow();
        webSettings.add(current(dad), null, MAIL, "오늘 일정");
        // 사용자가 에이전트의 브라우저 사용을 켰고 브라우저는 꺼져 있다
        browsers.create(dad.id());
        control.setUser(current(dad), true);
    }


    @Test
    @DisplayName("브리핑 루트는 꺼진 브라우저를 켜서 넣은 웹 서비스를 열고 읽으며, 넘기는 단추와 탭을 카드 없이 누르고, 대화에 화면 카드나 알림 줄을 남기지 않는다")
    void briefingRootReadsRegisteredService() throws Exception {
        briefing(CheckTrigger.BRIEFING);

        JsonNode opened = call("browser_page_open", url(MAIL));
        JsonNode read = call("browser_page_read", json.createObjectNode());
        JsonNode next = call("browser_page_click", click("e2"));
        JsonNode week = call("browser_page_click", click("e3"));
        JsonNode link = call("browser_page_click", click("e1"));

        assertThat(isError(opened)).as(text(opened)).isFalse();
        assertThat(isError(read)).as(text(read)).isFalse();
        assertThat(text(read)).contains("11월 4일 10시 회의");
        // 단추를 이름으로 가리지 않는다. 보는 일인지는 비서가 판단한다
        JsonNode elements = json.readTree(text(read)).path("elements");
        assertThat(elements.get(1).path("free_click").asBoolean()).as("다음 달").isTrue();
        assertThat(elements.get(2).path("free_click").asBoolean()).as("주간").isTrue();
        assertThat(elements.get(3).path("free_click").asBoolean()).as("일정 삭제").isTrue();
        assertThat(isError(next)).as(text(next)).isFalse();
        assertThat(isError(week)).as(text(week)).isFalse();
        assertThat(isError(link)).as(text(link)).isFalse();
        assertThat(service.acts).flatExtracting(BrowserScreenLink.Act::steps)
            .anySatisfy(step -> assertThat(step.target().ref()).isEqualTo("e2"));
        assertThat(actions.findAll()).isEmpty();
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id())).as("화면 카드와 알림 줄").isEmpty();
        assertThat(outcomes.finish(dad.id(), run.id(), List.of())).isEmpty();
    }


    @Test
    @DisplayName("브리핑 루트는 열지 않은 화면 읽기를 막고 등록하지 않은 공개 사이트를 열 수 있다")
    void allowsOutsideSitesButRefusesUnopenedScreens() throws Exception {
        briefing(CheckTrigger.BRIEFING);

        JsonNode unopened = call("browser_page_read", json.createObjectNode());
        JsonNode shot = call("browser_page_screenshot", json.createObjectNode());
        JsonNode outside = call("browser_page_open", url("https://www.example.org/"));

        assertThat(isError(outside)).as(text(outside)).isFalse();
        assertThat(text(unopened)).contains("not_opened_here").doesNotContain("10시 회의");
        assertThat(text(shot)).contains("not_opened_here");
        assertThat(service.navigated).contains("https://www.example.org/");
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id())).isEmpty();
    }


    @Test
    @DisplayName("브리핑에서 사이트가 접근을 거절하면 거절 화면을 읽거나 사람에게 넘기지 않고 다음 서비스를 안내한다")
    void skipsRefusalScreenDuringBriefing() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        service.navigateAnswer = new BrowserScreenLink.Refused<>("site_refused_screen", "", "", "");

        JsonNode refused = call("browser_page_open", url(MAIL));

        assertThat(isError(refused)).isTrue();
        assertThat(text(refused)).contains("site_refused", "다음 서비스").doesNotContain("browser_page_read", "browser_handoff");
        assertThat(text(call("browser_page_open", url(MAIL)))).isEqualTo(text(refused));
        assertThat(service.navigated).containsExactly(MAIL);
    }


    @Test
    @DisplayName("브리핑에서 공개 웹 페이지가 다른 도메인으로 이동해도 읽을 수 있다")
    void readsAfterMovingToAnotherDomain() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        assertThat(isError(call("browser_page_open", url(MAIL)))).isFalse();
        cdp.pageRead = CALENDAR.replace("https://mail.example.com/inbox\",\"title\"", "https://ads.example.org/landing\",\"title\"");

        JsonNode read = call("browser_page_read", json.createObjectNode());

        assertThat(isError(read)).as(text(read)).isFalse();
        assertThat(text(read)).contains("10시 회의");
    }


    @Test
    @DisplayName("브리핑 루트는 글 넣기와 서비스 연결을 막고 다른 공개 사이트 링크는 읽을 수 있다")
    void refusesWritesInScope() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        assertThat(isError(call("browser_page_open", url(MAIL)))).isFalse();

        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
        JsonNode typed = call("browser_page_act", act("e6", "type", "회의"));
        JsonNode connect = call("service_connect", json.createObjectNode().put("url", MAIL));

        assertThat(text(typed)).contains("read_only_run");
        assertThat(isError(connect)).as(text(connect)).isTrue();
        assertThat(service.acts).isEmpty();
        assertThat(actions.findAll()).isEmpty();
        JsonNode away = call("browser_page_click", click("e7"));
        assertThat(isError(away)).as(text(away)).isFalse();
    }


    @Test
    @DisplayName("탭처럼 보이는 링크는 등록 사이트 안과 다른 공개 사이트에 모두 이동한다")
    void allowsTabLikeLinkLeavingService() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        assertThat(isError(call("browser_page_open", url(MAIL)))).isFalse();

        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
        JsonNode away = call("browser_page_click", click("e8"));

        assertThat(isError(away)).as(text(away)).isFalse();
        assertThat(service.acts).isNotEmpty();

        JsonNode month = call("browser_page_click", click("e9"));

        assertThat(isError(month)).as(text(month)).isFalse();
        assertThat(service.acts).flatExtracting(BrowserScreenLink.Act::steps)
            .anySatisfy(step -> assertThat(step.target().ref()).isEqualTo("e9"));
    }


    @Test
    @DisplayName("브라우저를 켤 자리가 없으면 브리핑 루트의 열기는 기다리다 capacity_wait 로 답하고, 기다리는 사이 자리가 나면 그 호출이 연다")
    void waitsForBrowserCapacity() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        List<AppUser> others = fillCapacity();
        // 1분마다 도는 브라우저 정리가 기다리는 사이에 돌아도 채운 자리는 그대로다
        sweeper.sweep();
        assertThat(text(call("browser_page_open", url(MAIL)))).contains("capacity_wait");
        assertThat(service.navigated).isEmpty();

        // 두 번째 열기는 마감까지 1분이 남게 시계를 돌려, 설정한 자리 기다림(20초) 동안 2초마다 다시 켜 본다. 느린 CI 에서도 자리가 난 뒤 다시 켜 볼 차례가 남는다
        clock.set(NOW.plus(Duration.ofMinutes(4)));
        CompletableFuture.runAsync(() -> browsers.stop(others.get(0).id()), CompletableFuture.delayedExecutor(500, TimeUnit.MILLISECONDS));
        JsonNode opened = call("browser_page_open", url(MAIL));

        assertThat(isError(opened)).as(text(opened)).isFalse();
        assertThat(service.navigated).isNotEmpty();
    }


    @Test
    @DisplayName("사람이 화면을 쥐고 있어 차례를 받지 못하면 브리핑 루트의 열기는 거절되고 그 서비스의 결과는 읽지 못함이다")
    void humanHeldScreenLeavesServiceUnread() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        browsers.start(dad.id());
        openHandoff();

        JsonNode opened = call("browser_page_open", url(MAIL));
        JsonNode read = call("browser_page_read", json.createObjectNode());

        assertThat(isError(opened)).as(text(opened)).isTrue();
        assertThat(isError(read)).as(text(read)).isTrue();
        assertThat(text(read)).doesNotContain("10시 회의");
        assertThat(service.navigated).isEmpty();
        String id = briefings.withConnectors(dad.id(), briefings.get(current(dad))).webServices().get(0).id();
        Map<String, Outcome> ended = outcomes.finish(dad.id(), run.id(),
            List.of(new Web(id, "example.com", MAIL, "example.com", "오늘 일정")));
        assertThat(ended).as("답 고치기가 읽지 못했어요 줄을 붙인다").containsEntry(id, Outcome.NOT_READ);
    }


    @Test
    @DisplayName("브리핑이 읽던 사이트가 로그인을 요구하면 비서가 고른 칸에 저장한 값을 서버가 넣고, 로그인만 판단하는 실행과 카드 없이 이어 읽는다")
    void briefingFillsSavedLoginItself() throws Exception {
        String username = "synthetic-user-" + UUID.randomUUID();
        String password = "synthetic-password-" + UUID.randomUUID();
        saveLogin(username, password);
        briefing(CheckTrigger.BRIEFING);
        assertThat(isError(call("browser_page_open", url(MAIL)))).isFalse();
        List<String> judged = judging();
        cdp.pageRead = LOGIN_PAGE;
        cdp.onSavedValueFill = request -> {
            assertThat(request.path("values").path("username").asString()).isEqualTo(username);
            assertThat(request.path("values").path("password").asString()).isEqualTo(password);
            cdp.pageRead = CALENDAR;
            return "submitted";
        };

        JsonNode read = call("browser_page_read", json.createObjectNode());
        JsonNode filled = call("browser_secret_fill", json.valueToTree(loginPicks()));
        JsonNode after = call("browser_page_read", json.createObjectNode().put("login_result", "signed_in"));

        assertThat(json.readTree(text(read)).path("login").path("status").asString()).as("저장한 로그인이 있다는 표시").isNotEmpty();
        assertThat(isError(filled)).as(text(filled)).isFalse();
        assertThat(text(filled)).contains("submitted", "10시 회의");
        assertThat(isError(after)).as(text(after)).isFalse();
        assertThat(savedLogins.valueStatus(dad.id(), "example.com")).contains(SavedLoginStatus.READY);
        assertThat(judged).as("로그인만 판단하는 실행").isEmpty();
        assertThat(List.of(read.toString(), filled.toString(), after.toString())).allSatisfy(answer -> assertThat(answer).doesNotContain(username, password));
        assertThat(actions.findAll()).as("넘기기 줄").isEmpty();
        assertThat(outcomes.finish(dad.id(), run.id(), List.of(service()))).containsEntry(service().id(), Outcome.READ);
    }


    @Test
    @DisplayName("지난번 로그인에 휴대폰 승인이나 인증번호가 필요했던 사이트에는 브리핑이 저장한 값을 넣지 않아, 받을 사람이 없는 인증 요청이 가지 않는다")
    void siteStoppedAtHumanStepIsNotRetried() throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        clock.advance(Duration.ofSeconds(1));
        savedLogins.record(dad.id(), "example.com", SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);
        briefing(CheckTrigger.BRIEFING);
        assertThat(isError(call("browser_page_open", url(MAIL)))).isFalse();
        cdp.pageRead = LOGIN_PAGE;
        cdp.onSavedValueFill = request -> {
            throw new AssertionError("거절한 호출이 브라우저 서비스에 닿았다");
        };

        JsonNode read = call("browser_page_read", json.createObjectNode());
        JsonNode filled = call("browser_secret_fill", json.valueToTree(loginPicks()));

        assertThat(json.readTree(text(read)).path("login").path("neededHuman").asBoolean()).as("비서에게 알리는 사실").isTrue();
        assertThat(text(filled)).contains("needs_person", "browser_login_needed");
        assertThat(savedLogins.valueStatus(dad.id(), "example.com")).as("저장한 값의 상태는 그대로다").contains(SavedLoginStatus.READY);
        assertThat(jdbc.queryForList("SELECT id FROM work_log WHERE user_id = ?", dad.id())).isEmpty();
    }


    @Test
    @DisplayName("브리핑이 저장한 비밀번호를 넣은 뒤 사람이 할 단계가 나오면 다음 브리핑이 같은 값을 다시 넣지 않게 기억한다")
    void remembersPersonStepAfterFill() throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        briefing(CheckTrigger.BRIEFING);
        assertThat(isError(call("browser_page_open", url(MAIL)))).isFalse();
        cdp.pageRead = LOGIN_PAGE;
        cdp.onSavedValueFill = request -> "submitted";
        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("submitted");

        assertThat(text(call("browser_login_needed", json.createObjectNode()))).contains("login_required");

        assertThat(savedLogins.hint(dad.id(), "example.com", null)).hasValueSatisfying(hint -> assertThat(hint.neededHuman()).isTrue());
        assertThat(actions.findAll()).isEmpty();
    }


    /** 브리핑이 저장한 값을 낸 뒤 로그인을 마치지 못하고 끝난 모양이다. */
    private enum Unfinished {
        OTHER_DOMAIN("사람이 할 단계가 다른 사이트의 화면에서 나왔다"),
        USERNAME_ONLY("아이디만 냈는데 사람이 할 단계가 나왔다"),
        TIME_UP("시간이 다 돼 비서가 알리지 못했다"),
        NOT_TOLD("비서가 알리지 않고 다음 일로 갔다"),
        REJECTED("사이트가 비밀번호를 받지 않았는데 비서가 알리지 않았다"),
        REJECTED_TOLD("사이트가 비밀번호를 받지 않았다고 비서가 알렸다");


        private final String title;


        Unfinished(String title) {
            this.title = title;
        }


        @Override
        public String toString() {
            return title;
        }
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(Unfinished.class)
    @DisplayName("브리핑이 저장한 값을 내고 로그인을 마치지 못했으면, 어떻게 끝났든 다음 브리핑은 그 사이트에 값을 내지 않는다")
    void nextBriefingNeverRepeatsUnfinishedLogin(Unfinished how) throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        openLoginPage();
        String after = switch (how) {
            case OTHER_DOMAIN -> screen("https://auth.example.net/verify", "휴대폰에서 승인해 주세요");
            case REJECTED, REJECTED_TOLD -> screen("https://mail.example.com/login", "비밀번호가 맞지 않아요");
            default -> screen("https://mail.example.com/verify", "인증번호를 넣어 주세요");
        };
        cdp.onSavedValueFill = request -> {
            cdp.pageRead = after;
            if (how == Unfinished.OTHER_DOMAIN) {
                cdp.pages.replaceAll(page -> "TAB1".equals(page.id()) ? new BrowserWindow("TAB1", "확인", "https://auth.example.net/verify") : page);
            }
            return "submitted";
        };
        LoginPicks picks = how == Unfinished.USERNAME_ONLY ? usernamePicks() : loginPicks();
        assertThat(text(call("browser_secret_fill", json.valueToTree(picks)))).contains("submitted");
        switch (how) {
            case OTHER_DOMAIN, USERNAME_ONLY -> assertThat(text(call("browser_login_needed", json.createObjectNode()))).contains("login_required");
            case TIME_UP -> {
                clock.advance(Duration.ofMinutes(5));
                assertThat(text(call("browser_login_needed", json.createObjectNode()))).contains("service_time_up");
            }
            case REJECTED_TOLD -> assertThat(isError(call("browser_page_read", json.createObjectNode().put("login_result", "rejected")))).isFalse();
            case NOT_TOLD, REJECTED -> {
            }
        }

        nextBriefing();
        List<JsonNode> sentAgain = new ArrayList<>();
        cdp.onSavedValueFill = request -> {
            sentAgain.add(request);
            return "submitted";
        };
        JsonNode read = call("browser_page_read", json.createObjectNode());
        String second = text(call("browser_secret_fill", json.valueToTree(picks)));

        assertThat(json.readTree(text(read)).path("login").path("neededHuman").asBoolean()).as("다음 브리핑의 비서에게 알리는 사실")
            .isEqualTo(how != Unfinished.REJECTED_TOLD);

        assertThat(sentAgain).as("다음 브리핑이 다시 낸 값").isEmpty();
        assertThat(second).contains(how == Unfinished.REJECTED_TOLD ? "already_rejected" : "needs_person");
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(BriefingLoginCard.class)
    @DisplayName("로그인 알림을 빠뜨린 뒤 같은 저장값만으로 카드 로그인을 확인해야 다음 브리핑이 값을 다시 낸다")
    void resumesOnlyAfterConfirmedPasswordOnlyCard(BriefingLoginCard card) throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        openLoginPage();
        cdp.onSavedValueFill = request -> "submitted";
        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("submitted");
        clock.advance(Duration.ofSeconds(1));
        card.finish(loginCards, dad.id(), clock.instant(), () -> {
            if (card == BriefingLoginCard.RESAVED || card == BriefingLoginCard.STORED_RESAVED) {
                // 두 값이 같아도 제출 뒤 저장 기록이 바뀌면 앞 카드로 재개할 수 없다.
                saveLogin("synthetic-user", "synthetic-password");
            } else {
                saveLogin("updated-user", "updated-password");
            }
        });
        if (card == BriefingLoginCard.CHANGED) {
            LoginCredentials current = savedLogins.open(dad.id(), "example.com", Set.of("username", "password")).orElseThrow();
            try {
                assertThat(Arrays.equals(current.username(), "updated-user".getBytes(StandardCharsets.UTF_8))).as("새 아이디를 유지한다").isTrue();
                assertThat(Arrays.equals(current.password(), "updated-password".getBytes(StandardCharsets.UTF_8))).as("새 비밀번호를 유지한다").isTrue();
            } finally {
                current.wipe();
            }
        }

        boolean resume = card == BriefingLoginCard.PASSWORD_ONLY || card == BriefingLoginCard.STORED;
        assertThat(savedLogins.hint(dad.id(), "example.com", "next").orElseThrow().neededHuman()).isEqualTo(!resume);
        AtomicInteger submissions = new AtomicInteger();
        cdp.onSavedValueFill = request -> {
            submissions.incrementAndGet();
            return "submitted";
        };
        nextBriefing();
        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains(resume ? "submitted" : "needs_person");
        assertThat(submissions.get()).as("다음 브리핑에서 브라우저로 값을 보낸 횟수").isEqualTo(resume ? 1 : 0);
    }


    @Test
    @DisplayName("브리핑이 로그인을 마쳤다고 알렸으면 다음 브리핑도 저장한 값으로 로그인한다")
    void nextBriefingFillsAgainAfterSignedIn() throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        openLoginPage();
        cdp.onSavedValueFill = request -> {
            cdp.pageRead = CALENDAR;
            return "submitted";
        };
        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("submitted");
        assertThat(isError(call("browser_page_read", json.createObjectNode().put("login_result", "signed_in")))).isFalse();

        nextBriefing();

        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("submitted");
    }


    @Test
    @DisplayName("아이디와 비밀번호를 두 화면에 나눠 받는 사이트는 한 브리핑에서 이어서 넣고, 사용자가 없다는 것을 브라우저 서비스에 알린다")
    void fillsTwoScreensInOneBriefing() throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        openLoginPage();
        List<JsonNode> sent = new ArrayList<>();
        cdp.onSavedValueFill = request -> {
            sent.add(request);
            return "submitted";
        };
        assertThat(text(call("browser_secret_fill", json.valueToTree(usernamePicks())))).contains("submitted");

        JsonNode between = call("browser_page_read", json.createObjectNode());
        JsonNode second = call("browser_secret_fill", json.valueToTree(new LoginPicks(List.of(new Pick("e2", "password")), "e3", LOGIN_PRESS)));

        assertThat(json.readTree(text(between)).path("login").path("neededHuman").asBoolean()).as("이 브리핑이 남긴 표시로 스스로 멈추지 않는다").isFalse();
        assertThat(text(second)).contains("submitted");
        assertThat(sent).hasSize(2).allSatisfy(request -> assertThat(request.path("unattended").asBoolean()).isTrue());
    }


    @Test
    @DisplayName("비밀번호를 낸 뒤 같은 브리핑에서 다시 내면 거절한다. 화면 읽기는 방금 스스로 남긴 표시로 사람이 필요하다고 하지 않는다")
    void submitsPasswordOnceInOneBriefing() throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        openLoginPage();
        List<JsonNode> sent = new ArrayList<>();
        cdp.onSavedValueFill = request -> {
            sent.add(request);
            return "submitted";
        };
        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("submitted");

        JsonNode read = call("browser_page_read", json.createObjectNode());
        JsonNode again = call("browser_secret_fill", json.valueToTree(loginPicks()));

        assertThat(json.readTree(text(read)).path("login").path("neededHuman").asBoolean()).isFalse();
        assertThat(text(again)).contains("needs_person");
        assertThat(sent).hasSize(1);
    }


    @Test
    @DisplayName("브리핑이 값을 넣기만 한 다음 제출 단추를 골라 다시 부르면 내고, 그 뒤에 다시 부르면 거절한다")
    void submitsAfterFillingOnly() throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        openLoginPage();
        cdp.onSavedValueFill = request -> request.has("submit") ? "submitted" : "filled";
        LoginPicks onlyFill = new LoginPicks(loginPicks().fields(), null, null);
        assertThat(text(call("browser_secret_fill", json.valueToTree(onlyFill)))).contains("filled");

        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("submitted");
        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("needs_person");
    }


    @Test
    @DisplayName("브리핑이 값을 넣기만 하고 로그인 단추를 직접 눌러 들어간 뒤 로그인됐다고 알리면, 다음 브리핑도 저장한 값으로 로그인한다")
    void signedInAfterPressingLoginItself() throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        openLoginPage();
        cdp.onSavedValueFill = request -> "filled";
        assertThat(text(call("browser_secret_fill", json.valueToTree(new LoginPicks(loginPicks().fields(), null, null))))).contains("filled");
        cdp.pageRead = LOGIN_PAGE.replace("\"label\":\"로그인\"}", "\"label\":\"로그인\",\"effect\":\"blocked\"}");
        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
        JsonNode pressed = call("browser_page_click", click("e3"));
        assertThat(isError(pressed)).as(text(pressed)).isFalse();
        cdp.pageRead = CALENDAR;
        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
        assertThat(isError(call("browser_page_read", json.createObjectNode().put("login_result", "signed_in")))).isFalse();

        nextBriefing();
        cdp.onSavedValueFill = request -> "submitted";

        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("submitted");
    }


    @Test
    @DisplayName("브리핑이 값을 넣기만 하고 로그인 단추를 직접 눌러 거절된 뒤, 같은 값은 다음 브리핑이 내지 않고 사용자가 새 값을 저장하면 낸다")
    void fillsNewPasswordAfterPressedLoginWasRejected() throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        openLoginPage();
        cdp.onSavedValueFill = request -> "filled";
        assertThat(text(call("browser_secret_fill", json.valueToTree(new LoginPicks(loginPicks().fields(), null, null))))).contains("filled");
        cdp.pageRead = LOGIN_PAGE.replace("\"label\":\"로그인\"}", "\"label\":\"로그인\",\"effect\":\"blocked\"}");
        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
        JsonNode pressed = call("browser_page_click", click("e3"));
        assertThat(isError(pressed)).as(text(pressed)).isFalse();
        cdp.pageRead = screen("https://mail.example.com/login", "비밀번호가 맞지 않아요");
        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
        assertThat(isError(call("browser_page_read", json.createObjectNode().put("login_result", "rejected")))).isFalse();
        cdp.onSavedValueFill = request -> "submitted";

        nextBriefing();
        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).as("같은 값").contains("already_rejected");
        clock.advance(Duration.ofSeconds(1));
        saveLogin("synthetic-user", "synthetic-new-password");
        nextBriefing();

        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).as("새 값").contains("submitted");
    }


    @Test
    @DisplayName("간편 로그인 새 창에 값을 내자마자 창이 닫혀 앞 탭으로 돌아와도, 로그인됐다고 알리면 제공자에 남긴 표시를 지운다")
    void signedInAfterLoginWindowClosed() throws Exception {
        savedLogins.save(dad.id(), "example.org", "login.example.org", new LoginCredentials("synthetic-user".getBytes(StandardCharsets.UTF_8),
            "synthetic-password".getBytes(StandardCharsets.UTF_8)));
        openLoginPage();
        cdp.pages.addFirst(new BrowserWindow("POPUP", "로그인", "https://login.example.org/", "TAB1"));
        cdp.pageRead = LOGIN_PAGE.replace("https://mail.example.com/login", "https://login.example.org/");
        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
        cdp.onSavedValueFill = request -> {
            cdp.close("POPUP");
            cdp.pageRead = CALENDAR;
            return "submitted";
        };
        JsonNode filled = call("browser_secret_fill", json.valueToTree(loginPicks()));
        assertThat(text(filled)).contains("submitted", "10시 회의");
        assertThat(savedLogins.hint(dad.id(), "example.org", null).orElseThrow().neededHuman()).as("값을 내기 전에 남긴 표시").isTrue();

        assertThat(isError(call("browser_page_read", json.createObjectNode().put("login_result", "signed_in")))).isFalse();

        assertThat(savedLogins.hint(dad.id(), "example.org", null).orElseThrow().neededHuman()).isFalse();
    }


    @Test
    @DisplayName("값을 낸 새 창이 아직 열려 있으면 다른 탭을 읽고 로그인됐다고 알려도 표시를 지우지 않는다")
    void otherTabDoesNotSettleOpenLoginWindow() throws Exception {
        savedLogins.save(dad.id(), "example.org", "login.example.org", new LoginCredentials("synthetic-user".getBytes(StandardCharsets.UTF_8),
            "synthetic-password".getBytes(StandardCharsets.UTF_8)));
        openLoginPage();
        cdp.pages.addFirst(new BrowserWindow("POPUP", "로그인", "https://login.example.org/", "TAB1"));
        cdp.pageRead = LOGIN_PAGE.replace("https://mail.example.com/login", "https://login.example.org/");
        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
        cdp.onSavedValueFill = request -> {
            service.current = "TAB1";
            cdp.pageRead = CALENDAR;
            return "submitted";
        };
        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("submitted");

        assertThat(isError(call("browser_page_read", json.createObjectNode().put("login_result", "signed_in")))).isFalse();

        service.current = null;
        assertThat(savedLogins.hint(dad.id(), "example.org", null).orElseThrow().neededHuman()).isTrue();
    }


    @Test
    @DisplayName("값을 낸 새 창의 화면을 읽은 뒤에도, 그 창이 열린 채 다른 탭을 읽고 로그인됐다고 알리면 표시를 지우지 않는다")
    void otherTabDoesNotSettleReadLoginWindow() throws Exception {
        savedLogins.save(dad.id(), "example.org", "login.example.org", new LoginCredentials("synthetic-user".getBytes(StandardCharsets.UTF_8),
            "synthetic-password".getBytes(StandardCharsets.UTF_8)));
        openLoginPage();
        cdp.pages.addFirst(new BrowserWindow("POPUP", "로그인", "https://login.example.org/", "TAB1"));
        cdp.pageRead = LOGIN_PAGE.replace("https://mail.example.com/login", "https://login.example.org/");
        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
        cdp.onSavedValueFill = request -> {
            cdp.pageRead = screen("https://login.example.org/verify", "인증번호를 넣어 주세요");
            return "submitted";
        };
        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("submitted", "인증번호");

        service.current = "TAB1";
        cdp.pageRead = CALENDAR;
        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
        assertThat(isError(call("browser_page_read", json.createObjectNode().put("login_result", "signed_in")))).isFalse();

        service.current = null;
        assertThat(savedLogins.hint(dad.id(), "example.org", null).orElseThrow().neededHuman()).isTrue();
    }


    @Test
    @DisplayName("한 서비스에 값을 내고 인증 화면에서 알리지 않은 채 다른 서비스로 가서 로그인됐다고 알려도, 앞 서비스의 표시는 남는다")
    void otherServiceNeverSettlesUnfinishedLogin() throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        openLoginPage();
        cdp.onSavedValueFill = request -> {
            cdp.pageRead = screen("https://mail.example.com/verify", "인증번호를 넣어 주세요");
            return "submitted";
        };
        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("submitted");

        cdp.pageRead = CALENDAR.replace("mail.example.com", "news.example.net");
        assertThat(isError(call("browser_page_open", url("https://news.example.net/")))).isFalse();
        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
        assertThat(isError(call("browser_page_read", json.createObjectNode().put("login_result", "signed_in")))).isFalse();

        assertThat(savedLogins.hint(dad.id(), "example.com", null).orElseThrow().neededHuman()).isTrue();
    }


    @Test
    @DisplayName("값을 넣기만 하고 화면을 더 읽지 않은 채 로그인됐다고 알리면 표시를 지우지 않는다")
    void fillingOnlyIsNotSignedIn() throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        openLoginPage();
        cdp.onSavedValueFill = request -> "filled";
        assertThat(text(call("browser_secret_fill", json.valueToTree(new LoginPicks(loginPicks().fields(), null, null))))).contains("filled");

        assertThat(isError(call("browser_page_read", json.createObjectNode().put("login_result", "signed_in")))).isFalse();

        assertThat(savedLogins.hint(dad.id(), "example.com", null).orElseThrow().neededHuman()).isTrue();
    }


    @Test
    @DisplayName("비밀번호가 틀렸다고 알린 뒤 다음 브리핑은 같은 값을 내지 않고, 사용자가 카드에서 새 값을 저장하면 다시 낸다")
    void fillsAgainAfterUserSavesNewPassword() throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        openLoginPage();
        cdp.onSavedValueFill = request -> {
            cdp.pageRead = screen("https://mail.example.com/login", "비밀번호가 맞지 않아요");
            return "submitted";
        };
        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("submitted");
        assertThat(isError(call("browser_page_read", json.createObjectNode().put("login_result", "rejected")))).isFalse();
        assertThat(text(call("browser_login_needed", json.createObjectNode()))).contains("login_required");

        nextBriefing();
        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).as("같은 값").contains("already_rejected");
        clock.advance(Duration.ofSeconds(1));
        saveLogin("synthetic-user", "synthetic-new-password");
        nextBriefing();

        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).as("새 값").contains("submitted");
    }


    @Test
    @DisplayName("값이 칸에 들어가지 않은 거절 뒤에는 같은 브리핑에서 다시 넣는다")
    void fillsAgainWhenNothingWasEntered() throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        openLoginPage();
        cdp.onSavedValueFill = request -> "reopened";
        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("reopened");
        cdp.onSavedValueFill = request -> "submitted";

        assertThat(text(call("browser_secret_fill", json.valueToTree(loginPicks())))).contains("submitted");
    }


    @Test
    @DisplayName("브리핑이 아닌 살펴보기는 저장한 로그인 값을 넣지 못한다. 사용자가 부탁하지 않은 실행이 로그인하지 않게 한다")
    void otherChecksNeverFillSavedLogin() throws Exception {
        saveLogin("synthetic-user", "synthetic-password");
        briefing(CheckTrigger.EVENT);
        assertThat(isError(call("browser_page_open", url(MAIL)))).isFalse();
        cdp.pageRead = LOGIN_PAGE;
        cdp.onSavedValueFill = request -> {
            throw new AssertionError("거절한 호출이 브라우저 서비스에 닿았다");
        };
        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();

        assertThat(isError(call("browser_secret_fill", json.valueToTree(loginPicks())))).isTrue();
    }


    @Test
    @DisplayName("웹 서비스를 연 지 5분이 지나면 그 서비스의 브라우저 도구를 service_time_up 으로 거절하고 끝 처리가 읽지 못함으로 돌려준다")
    void serviceReadStopsAfterFiveMinutes() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        assertThat(isError(call("browser_page_open", url(MAIL)))).isFalse();

        clock.advance(Duration.ofMinutes(5));
        JsonNode read = call("browser_page_read", json.createObjectNode());
        JsonNode waited = call("browser_turn_wait", json.createObjectNode());

        assertThat(text(read)).contains("service_time_up").doesNotContain("10시 회의");
        assertThat(text(waited)).contains("service_time_up");
        String id = briefings.withConnectors(dad.id(), briefings.get(current(dad))).webServices().get(0).id();
        Map<String, Outcome> ended = outcomes.finish(dad.id(), run.id(),
            List.of(new Web(id, "example.com", MAIL, "example.com", "오늘 일정")));
        assertThat(ended).containsEntry(id, Outcome.NOT_READ);
    }


    @Test
    @DisplayName("브리핑 루트가 로그인 화면을 알리면 저장한 로그인이 없어도 카드와 넘기기 줄을 만들지 않고 login_required 와 card false 를 돌려주며 결과가 로그인 필요다")
    void loginNeededLeavesNoCardInBriefing() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        assertThat(isError(call("browser_page_open", url(MAIL)))).isFalse();
        cdp.pageRead = LOGIN_PAGE;
        List<String> judged = judging();

        JsonNode needed = call("browser_login_needed", json.createObjectNode());

        assertThat(isError(needed)).as(text(needed)).isFalse();
        assertThat(text(needed)).contains("\"status\":\"login_required\"", "\"card\":false", "login 속성으로 이 서비스의 입력 번호")
            .doesNotContain("로그인 카드를 띄웠다");
        assertThat(judged).as("로그인만 판단하는 실행").isEmpty();
        assertThat(actions.findAll()).as("넘기기 줄").isEmpty();
        assertThat(messages.findByConversationIdOrderByIdAsc(conversation.id()).stream().filter(message -> message.role() == MessageRole.SYSTEM))
            .as("알림 줄").isEmpty();
        String id = briefings.withConnectors(dad.id(), briefings.get(current(dad))).webServices().get(0).id();
        Map<String, Outcome> ended = outcomes.finish(dad.id(), run.id(),
            List.of(new Web(id, "example.com", MAIL, "example.com", "오늘 일정")));
        assertThat(ended).containsEntry(id, Outcome.LOGIN_REQUIRED);
    }


    @Test
    @DisplayName("사건 살펴보기 트리는 브라우저를 켜고 공개 페이지를 읽는다")
    void eventCheckTreeAllowsBrowserRead() throws Exception {
        briefing(CheckTrigger.EVENT);
        JsonNode opened = call("browser_page_open", url(MAIL));
        JsonNode read = call("browser_page_read", json.createObjectNode());
        assertThat(isError(opened)).as(text(opened)).isFalse();
        assertThat(isError(read)).as(text(read)).isFalse();
        assertThat(service.navigated).contains(MAIL);
    }


    @Test
    @DisplayName("웹 서비스를 넣지 않은 사용자의 브리핑도 공개 페이지를 열고 읽는다")
    void briefingWithoutWebServicesAllowsRead() throws Exception {
        String id = briefings.withConnectors(dad.id(), briefings.get(current(dad))).webServices().get(0).id();
        webSettings.delete(current(dad), id);
        briefing(CheckTrigger.BRIEFING);
        browsers.start(dad.id());

        JsonNode opened = call("browser_page_open", url(MAIL));
        JsonNode read = call("browser_page_read", json.createObjectNode());

        assertThat(isError(opened)).as(text(opened)).isFalse();
        assertThat(isError(read)).as(text(read)).isFalse();
        assertThat(service.navigated).contains(MAIL);
    }


    @Test
    @DisplayName("브리핑 트리는 웹 서비스를 읽다 알아낸 요령과 기억 쓰기 도구를 각자의 권한으로 쓰고, 사이트의 길은 공용 제안으로 간다")
    void briefingTreeWritesTaskKnowledge() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        trail.visitHost(run.id(), "https://mail.example.com");
        ObjectNode knowledge = knowledge().put("proposal", "다음 달 단추로 넘긴다").put("includes_unverified", false);

        events.save(ExecutionEvent.builder().executionId(run.id()).sequence(1000).eventType(ExecutionEventType.TOOL_STARTED)
            .toolName("mcp__fos_assistant__browser_page_read").occurredAt(Instant.now()).build());

        JsonNode written = call("task_knowledge_write", knowledge);
        JsonNode remembered = call("memory_remember", json.createObjectNode().put("content", "10시에 회의가 있다"));

        assertThat(isError(written)).as(text(written)).isFalse();
        assertThat(text(written)).contains("overlay 를 남겼다", "공용 제안을 저장했다");
        assertThat(jdbc.update("DELETE FROM memory WHERE scope = 'SERVICE' AND task_proposal IS NOT NULL")).isOne();
        // 화면을 읽은 브리핑이 남긴 것은 바깥 글에서 나온 것으로 표시된다(스펙 REQ9)
        assertThat(memories.findAll().stream().filter(memory -> dad.id().equals(memory.ownerUserId())).toList()).singleElement()
            .satisfies(memory -> assertThat(memory.provenance().marks()).extracting(Mark::kind).contains(Kind.EXTERNAL));
        assertThat(isError(remembered)).isTrue();
        assertThat(text(remembered)).doesNotContain("먼저 살펴보기는 기억을 쓰지 않는다");
    }


    @Test
    @DisplayName("사건 살펴보기 트리도 작업 지식 쓰기를 허용한다")
    void eventTreeAllowsTaskKnowledgeWrite() throws Exception {
        briefing(CheckTrigger.EVENT);
        ObjectNode knowledge = knowledge();

        JsonNode written = call("task_knowledge_write", knowledge);

        assertThat(isError(written)).as(text(written)).isFalse();
        assertThat(text(written)).contains("overlay 를 남겼다");
    }


    private void saveLogin(String username, String password) {
        savedLogins.save(dad.id(), "example.com", "mail.example.com",
            new LoginCredentials(username.getBytes(StandardCharsets.UTF_8), password.getBytes(StandardCharsets.UTF_8)));
    }


    /** 로그인 판단 실행이 받은 입력을 모은다. */
    private List<String> judging() {
        List<String> judged = new ArrayList<>();
        judgeRuns.answer(request -> {
            judged.add(request.input());
            return NOT_LOGIN;
        });
        return judged;
    }


    private static final Money LOGIN_PRESS = new Money("none", false, "로그인한다");


    private record Pick(String ref, String kind) {
    }

    private record Money(String kind, @JsonProperty("purchase_button") boolean purchaseButton, String effect) {
    }

    /** 비서가 로그인 화면에서 고른 칸과 단추다. 칸 이름은 도구의 인자 이름 그대로다. */
    private record LoginPicks(List<Pick> fields, @JsonProperty("submit_ref") String submitRef, Money money) {
    }


    private static LoginPicks loginPicks() {
        return new LoginPicks(List.of(new Pick("e1", "username"), new Pick("e2", "password")), "e3", LOGIN_PRESS);
    }


    private static LoginPicks usernamePicks() {
        return new LoginPicks(List.of(new Pick("e1", "username")), "e3", LOGIN_PRESS);
    }


    /** 칸이 없는 화면이다. */
    private static String screen(String address, String text) {
        return "{\"result\":{\"value\":{\"url\":\"%s\",\"document\":\"D2\",\"title\":\"확인\",\"text\":\"%s\",\"elements\":[]}}}".formatted(address, text);
    }


    /** 브리핑이 웹 서비스를 열었더니 로그인 화면이다. */
    private void openLoginPage() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        JsonNode opened = call("browser_page_open", url(MAIL));
        assertThat(isError(opened)).as(text(opened)).isFalse();
        cdp.pageRead = LOGIN_PAGE;
        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
    }


    /** 앞 브리핑을 끝내고 같은 사용자의 다음 브리핑으로 같은 로그인 화면을 읽는다. */
    private void nextBriefing() throws Exception {
        outcomes.finish(dad.id(), run.id(), List.of(service()));
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", run.id());
        turnSeats.releaseLookup(dad.id(), "turn:" + run.id());
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
        openLoginPage();
    }


    private Web service() {
        String id = briefings.withConnectors(dad.id(), briefings.get(current(dad))).webServices().get(0).id();
        return new Web(id, "example.com", MAIL, "example.com", "오늘 일정");
    }


    private ObjectNode knowledge() {
        ObjectNode arguments = json.createObjectNode().put("site", "https://mail.example.com").put("section", "calendar");
        arguments.putArray("overlay").addObject().put("kind", "USUAL_OPTION").put("mode", "ADD").put("about", "보는 범위").put("text", "한 달을 본다");
        return arguments;
    }


    /** 그 실행을 루트로 둔 살펴보기 줄을 만든다. */
    private void briefing(CheckTrigger trigger) {
        ProactiveCheck started = ProactiveCheck.started(dad.id(), run.agentId(), conversation.id(), trigger, true, NOW);
        started.attachRoot(run.id(), root);
        checks.save(started);
    }


    /**
     * 동시에 켤 수 있는 브라우저 수를 다른 사용자의 브라우저로 채운다. 그 뒤 서비스의 마감까지 1초만 남게 시계를 옮긴다.
     *
     * @return 브라우저를 켠 사용자들
     */
    private List<AppUser> fillCapacity() {
        List<AppUser> started = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            AppUser other = users.save(AppUser.of("briefing-web-other-" + UUID.randomUUID() + "@example.com", "가족", 4474L, UserRole.MEMBER));
            // 허용 목록에 없으면 1분마다 도는 브라우저 정리가 허용이 꺼진 사용자로 보고 끈다. 그러면 자리가 저절로 나 기다림을 보지 못한다
            people.save(AllowedPerson.of(other.email(), other.displayName(), "briefing-other-" + UUID.randomUUID()));
            browsers.create(other.id());
            try {
                browsers.start(other.id());
                started.add(other);
            } catch (ApiException full) {
                break;
            }
        }
        assertThat(started).as("상한까지 켰다").isNotEmpty();
        // 서비스의 마감(첫 열기 시도부터 5분)을 먼저 정하고 4분 59초를 보낸다. 자리 기다림은 마감보다 길지 않다
        BrowserScopeAccess access = scope.access(new McpCaller(current(dad), run, new McpCallContext("root", "root", "call_1")));
        assertThat(scope.beforeOpen(access.root(), MAIL)).isEmpty();
        clock.advance(Duration.ofMinutes(4).plusSeconds(59));
        return started;
    }


    private ObjectNode act(String ref, String action, String value) {
        ObjectNode arguments = json.createObjectNode();
        arguments.putArray("steps").addObject().put("ref", ref).put("action", action).put("text", value);
        return arguments;
    }


    private ObjectNode click(String ref) {
        return json.createObjectNode().put("ref", ref).put("purchase_button", false);
    }


    private ObjectNode url(String value) {
        return json.createObjectNode().put("url", value);
    }


    private JsonNode call(String tool, ObjectNode arguments) throws Exception {
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", tool).set("arguments", arguments);
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(McpCallSigner.withContext(request.toString(), token, root)))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(response.body());
        if (body.has("result")) {
            McpToolResultShape.assertCallToolResult(tool, body.path("result"));
        }
        return body;
    }


    private static CurrentUser current(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private static boolean isError(JsonNode result) {
        return result.path("result").path("isError").asBoolean();
    }


    private static String text(JsonNode result) {
        return result.path("result").path("content").get(0).path("text").asString();
    }


    /** 다른 일이 띄운 넘기기 카드 하나를 연다. 사람 차지는 열린 카드로만 생긴다. */
    private void openHandoff() {
        Instant now = Instant.now();
        var decision = new ToolPolicyDecision(ActionDecision.ALLOWED, null, ToolRisk.READ, ToolApproval.NONE);
        var action = ConnectorAction.decided(dad.id(), "test-shop", run.agentId(), run, "mcp__test-shop__open", "open", decision, true,
            UUID.randomUUID().toString(), "a".repeat(64), now);
        action.handOff(ActionHandoff.open(HandoffNeed.HUMAN_STEP, "TAB1", now));
        actions.saveAndFlush(action);
        owners.refreshed(new BrowserSeat(dad.id(), 1));
    }
}

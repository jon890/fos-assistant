package com.bifos.assistant.mcp;

import com.bifos.assistant.browser.application.UserBrowserRevival;
import com.bifos.assistant.browser.domain.BrowserUse;
import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.application.BrowserSeats;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.BrowserKey;
import static org.assertj.core.api.Assertions.assertThat;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ToolPolicyDecision;
import com.bifos.assistant.connector.action.domain.type.ActionDecision;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.memory.domain.MemoryProvenance.Mark;
import com.bifos.assistant.memory.domain.MemoryProvenance.Kind;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.FakeBrowserScreens;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.UserBrowserSweeper;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.mcp.browser.application.BriefingBrowserScope;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.AllowedPersonRepository;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Web;
import com.bifos.assistant.proactive.check.application.port.BriefingWebOutcomes;
import com.bifos.assistant.proactive.check.application.port.BriefingWebOutcomes.Outcome;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.BriefingWebReads;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.testsupport.FakeCdpTargets;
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
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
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
@OverrideProperties({"assistant.browser.enabled=true", "assistant.browser.max-running=4", "hermes.run-timeout=30m", "hermes.background-run-timeout=30m"})
class BriefingBrowserToolsTest {
    private static final String PROFILE = "mcp-briefing-browser";
    private static final String TITLE_OF_CHAT = "브리핑 브라우저 대화";
    /** {@link McpCallSigner} 가 만드는 실행 줄의 시작 시각 1분 뒤다. 실행 한도와 서비스 마감을 이 시계로 센다. */
    private static final Instant NOW = Instant.parse("2026-09-29T00:01:00Z");
    private static final String MAIL = "https://mail.example.com/inbox";
    private static final String NOT_LOGIN = "{\"login\": false}";
    private static final String LOGIN = "{\"login\": true, \"stage\": \"credentials\"}";
    /** 달력 화면이다. 넘기는 단추와 탭은 넓힌 누르기 종류가 있고, 쓰기 이름 단추와 제출 단추, 글 칸이 함께 있다. */
    private static final String CALENDAR = """
        {"result":{"value":{"url":"https://mail.example.com/inbox","title":"달력","text":"11월 4일 10시 회의","elements":[
        {"ref":"e1","kind":"link","effect":"link:test","label":"다음 쪽","href":"https://mail.example.com/inbox?page=2","free_click":true},
        {"ref":"e2","kind":"button","label":"다음 달","effect":"wide:test","click_kind":"undecided"},
        {"ref":"e3","kind":"button","label":"주간","effect":"wide:test","click_kind":"tab_like"},
        {"ref":"e4","kind":"button","label":"일정 삭제","effect":"wide:test","click_kind":"undecided"},
        {"ref":"e5","kind":"button","label":"검색"},
        {"ref":"e6","kind":"input","label":"제목","input_type":"text"},
        {"ref":"e7","kind":"link","effect":"link:test","label":"광고","href":"https://ads.example.org/landing","free_click":true},
        {"ref":"e8","kind":"link","label":"링크 메뉴","href":"https://ads.example.org/menu","effect":"wide:test","click_kind":"tab_like"},
        {"ref":"e9","kind":"link","label":"월간","href":"https://mail.example.com/month","effect":"wide:test","click_kind":"tab_like"}]}}}""";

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
    BrowserSeats seats;

    @Autowired
    UserBrowserRevival revival;

    @Autowired
    BriefingBrowserScope scope;

    @Autowired
    SavedLogins savedLogins;

    @Autowired
    UserBrowserSweeper sweeper;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private AllowedPerson dadAccess;
    private final List<AllowedPerson> otherAccess = new ArrayList<>();
    private String token;
    private String root;
    private Conversation conversation;
    private AgentExecution run;
    private ProactiveCheck check;


    @BeforeEach
    void setUp() {
        clean();
        clock.set(NOW);
        dad = users.save(AppUser.of("briefing-web-" + UUID.randomUUID() + "@example.com", "아빠", 4474L, UserRole.MEMBER));
        dadAccess = people.save(AllowedPerson.of(dad.email(), dad.displayName(), PROFILE));
        token = tokens.issue(PROFILE, "briefing-browser").rawToken();
        Agent agent = agents.save(Agent.of(
            "briefing-browser-agent", "브리핑 비서", PROFILE, "http://runtime.test/p/" + PROFILE, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id()));
        conversation = conversations.save(Conversation.startedBy(dad.id(), TITLE_OF_CHAT, agent.id(), NOW));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
        cdp.pages.add(new CdpTarget("TAB1", "새 탭", "about:blank"));
        cdp.pageRead = CALENDAR;
        judgeRuns.answer(NOT_LOGIN);
        briefings.ensure(dad.id()).orElseThrow();
        webSettings.add(current(dad), null, MAIL, "오늘 일정");
        // 사용자가 에이전트의 브라우저 사용을 켰고 브라우저는 꺼져 있다
        control.setUser(current(dad), true);
    }


    @AfterEach
    void tearDown() {
        try {
            if (check != null) {
                checks.delete(check);
            }
            clean();
        } finally {
            if (dadAccess != null) {
                people.delete(dadAccess);
            }
            people.deleteAll(otherAccess);
            otherAccess.clear();
        }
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
        assertThat(text(read)).contains("11월 4일 10시 회의").doesNotContain("click_kind");
        // 넓힌 누르기로 받는 요소는 모델에게 누를 수 있다고 보이고, 쓰기 이름 단추와 제출 단추는 보이지 않는다
        JsonNode elements = json.readTree(text(read)).path("elements");
        assertThat(elements.get(1).path("free_click").asBoolean()).as("다음 달").isTrue();
        assertThat(elements.get(2).path("free_click").asBoolean()).as("주간").isTrue();
        assertThat(elements.get(3).has("free_click")).as("일정 삭제").isFalse();
        assertThat(elements.get(4).has("free_click")).as("검색").isFalse();
        assertThat(isError(next)).as(text(next)).isFalse();
        assertThat(isError(week)).as(text(week)).isFalse();
        assertThat(isError(link)).as(text(link)).isFalse();
        assertThat(service.acts).flatExtracting(BrowserScreenLink.Act::steps)
            .anySatisfy(step -> assertThat(step.target().ref().equals("e2") && step.wide()).as("넓힌 표시를 단 누르기").isTrue());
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
    @DisplayName("브리핑 루트는 글 넣기와 쓰기 단추, 제출을 막고 다른 공개 사이트 링크는 읽을 수 있다")
    void refusesWritesInScope() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        assertThat(isError(call("browser_page_open", url(MAIL)))).isFalse();

        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();
        JsonNode typed = call("browser_page_act", act("e6", "type", "회의"));
        JsonNode delete = call("browser_page_click", click("e4"));
        JsonNode submit = call("browser_page_click", click("e5"));
        JsonNode connect = call("service_connect", json.createObjectNode().put("url", MAIL));

        assertThat(text(typed)).contains("read_only_run");
        assertThat(isError(delete)).as(text(delete)).isTrue();
        assertThat(text(delete)).contains("write_required");
        assertThat(isError(submit)).as(text(submit)).isTrue();
        assertThat(text(submit)).contains("write_required");
        assertThat(isError(connect)).as(text(connect)).isTrue();
        assertThat(service.acts).isEmpty();
        assertThat(actions.findAll()).isEmpty();
        JsonNode away = call("browser_page_click", click("e7"));
        assertThat(isError(away)).as(text(away)).isFalse();
    }


    @Test
    @DisplayName("브리핑 넓힌 누르기는 매수, 포인트 충전 단추를 거절하고 CDP 에 조작 명령이 가지 않는다")
    void refusesMoneyButtonsInScope() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        // 읽기 식은 이름으로 사람 몫을 정하지 않아 이 단추들은 정할 수 없는 단추(undecided)로 온다(사용자 결정 2026-12-15)
        cdp.pageRead = CALENDAR.replace("\"label\":\"다음 달\"", "\"label\":\"매수\"").replace("\"label\":\"주간\"", "\"label\":\"포인트 충전\"");
        assertThat(isError(call("browser_page_open", url(MAIL)))).isFalse();
        assertThat(isError(call("browser_page_read", json.createObjectNode()))).isFalse();

        for (String ref : List.of("e2", "e3")) {
            JsonNode clicked = call("browser_page_click", click(ref));
            assertThat(isError(clicked)).as(text(clicked)).isTrue();
            assertThat(text(clicked)).contains("write_required");
        }
        assertThat(service.acts).isEmpty();
        assertThat(actions.findAll()).isEmpty();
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
            .anySatisfy(step -> assertThat(step.target().ref().equals("e9") && step.wide()).as("넓힌 표시를 단 누르기").isTrue());
    }


    @Test
    @DisplayName("다른 일들이 브라우저를 모두 쓰면 브리핑 루트의 열기는 기다리라고 답하고, 기다리는 도구가 자리를 받으면 다시 부른 열기가 연다")
    void waitsForBrowserSeat() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        List<AppUser> others = fillCapacity();
        // 1분마다 도는 브라우저 정리가 기다리는 사이에 돌아도 채운 자리는 그대로다
        sweeper.sweep();
        assertThat(text(call("browser_page_open", url(MAIL)))).contains("not_your_turn", "browser_turn_wait");
        assertThat(service.navigated).isEmpty();

        CompletableFuture.runAsync(() -> browsers.vacate(BrowserKeys.browser(others.get(0).id())), CompletableFuture.delayedExecutor(500, TimeUnit.MILLISECONDS));
        assertThat(text(call("browser_turn_wait", json.createObjectNode()))).contains("granted");
        JsonNode opened = call("browser_page_open", url(MAIL));

        assertThat(isError(opened)).as(text(opened)).isFalse();
        assertThat(service.navigated).isNotEmpty();
    }


    @Test
    @DisplayName("이 일이 사람에게 넘긴 카드가 열려 있으면 브리핑 루트의 열기는 거절되고 그 서비스의 결과는 읽지 못함이다")
    void humanHeldScreenLeavesServiceUnread() throws Exception {
        briefing(CheckTrigger.BRIEFING);
        turnOn();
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
    @DisplayName("저장한 로그인의 최근 다시 로그인이 사람 단계에서 멈춘 사이트는 브리핑이 다시 해 보지 않고 로그인 필요로 둔다")
    void siteStoppedAtHumanStepIsNotRetried() throws Exception {
        savedLogins.rememberProvider(dad.id(), "example.com", "mail.example.com",
            LoginMethod.provider("예시로 로그인", "예시", List.of(new LoginMethod.Option("예시", "예시로 로그인"))).confirmedByUser());
        clock.advance(Duration.ofSeconds(1));
        savedLogins.record(dad.id(), "example.com", SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);
        assertThat(savedLogins.lastNeededHuman(dad.id(), "example.com")).isTrue();
        briefing(CheckTrigger.BRIEFING);
        assertThat(isError(call("browser_page_open", url(MAIL)))).isFalse();
        cdp.pageRead = "{\"result\":{\"value\":{\"url\":\"https://mail.example.com/login\",\"title\":\"로그인\",\"text\":\"로그인\",\"elements\":["
            + "{\"ref\":\"e1\",\"kind\":\"input\",\"label\":\"비밀번호\",\"human_only\":true,\"reason\":\"secret\"}]}}}";
        cdp.loginForm = "{\"result\":{\"value\":{\"url\":\"https://mail.example.com/login\",\"top\":true,\"timeOrigin\":1.5,\"newPassword\":false,"
            + "\"fields\":[{\"n\":0,\"kind\":\"username\",\"empty\":true},{\"n\":1,\"kind\":\"password\",\"empty\":true}]}}}";
        judgeRuns.answer(LOGIN);
        int tabsBefore = cdp.created.size();

        JsonNode needed = call("browser_login_needed", json.createObjectNode());

        assertThat(text(needed)).contains("\"status\":\"login_required\"", "\"card\":false");
        assertThat(cdp.created).as("로그인 탭을 열지 않는다").hasSize(tabsBefore);
        assertThat(service.acts).isEmpty();
        assertThat(jdbc.queryForObject("SELECT browser_logins FROM agent_execution WHERE id = ?", String.class, run.id())).as("자동 로그인의 기회를 쓰지 않는다").isNull();
        assertThat(actions.findAll()).isEmpty();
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
        cdp.pageRead = "{\"result\":{\"value\":{\"url\":\"https://mail.example.com/login\",\"title\":\"로그인\",\"text\":\"로그인\",\"elements\":["
            + "{\"ref\":\"e1\",\"kind\":\"input\",\"label\":\"비밀번호\",\"human_only\":true,\"reason\":\"secret\"}]}}}";
        cdp.loginForm = "{\"result\":{\"value\":{\"url\":\"https://mail.example.com/login\",\"top\":true,\"timeOrigin\":1.5,\"newPassword\":false,"
            + "\"fields\":[{\"n\":0,\"kind\":\"username\",\"empty\":true},{\"n\":1,\"kind\":\"password\",\"empty\":true}]}}}";
        judgeRuns.answer(LOGIN);

        JsonNode needed = call("browser_login_needed", json.createObjectNode());

        assertThat(isError(needed)).as(text(needed)).isFalse();
        assertThat(text(needed)).contains("\"status\":\"login_required\"", "\"card\":false", "login 속성으로 이 서비스의 입력 번호")
            .doesNotContain("로그인 카드를 띄웠다");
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
        turnOn();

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


    private ObjectNode knowledge() {
        ObjectNode arguments = json.createObjectNode().put("site", "https://mail.example.com").put("section", "calendar");
        arguments.putArray("overlay").addObject().put("kind", "USUAL_OPTION").put("mode", "ADD").put("about", "보는 범위").put("text", "한 달을 본다");
        return arguments;
    }


    private void turnOn() {
        BrowserKey key = BrowserTurnKeys.browser(run);
        assertThat(seats.assign(key)).isTrue();
        revival.ensureUsable(key, BrowserUse.AUTOMATION);
    }


    /** 그 실행을 루트로 둔 살펴보기 줄을 만든다. */
    private void briefing(CheckTrigger trigger) {
        ProactiveCheck started = ProactiveCheck.started(dad.id(), run.agentId(), conversation.id(), trigger, true, NOW);
        started.attachRoot(run.id(), root);
        check = checks.save(started);
    }


    /**
     * 동시에 켤 수 있는 브라우저 수를 다른 사용자의 브라우저로 채운다.
     *
     * @return 브라우저를 켠 사용자들
     */
    private List<AppUser> fillCapacity() {
        List<AppUser> started = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            AppUser other = users.save(AppUser.of("briefing-web-other-" + UUID.randomUUID() + "@example.com", "가족", 4474L, UserRole.MEMBER));
            // 허용 목록에 없으면 1분마다 도는 브라우저 정리가 허용이 꺼진 사용자로 보고 끈다. 그러면 자리가 저절로 나 기다림을 보지 못한다
            otherAccess.add(people.save(AllowedPerson.of(other.email(), other.displayName(), "briefing-other-" + UUID.randomUUID())));
            BrowserKey key = BrowserKeys.browser(other.id());
            if (!seats.assign(key)) {
                break;
            }
            revival.ensureUsable(key, BrowserUse.AUTOMATION);
            started.add(other);
        }
        assertThat(started).as("상한까지 켰다").isNotEmpty();
        return started;
    }


    private ObjectNode act(String ref, String action, String value) {
        ObjectNode arguments = json.createObjectNode();
        arguments.putArray("steps").addObject().put("ref", ref).put("action", action).put("text", value);
        return arguments;
    }


    private ObjectNode click(String ref) {
        return json.createObjectNode().put("ref", ref);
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


    private void clean() {
        actions.deleteAll();
        jdbc.update("DELETE FROM user_browser");
        if (dad != null) {
            jdbc.update("DELETE FROM browser_saved_login WHERE user_id = ?", dad.id());
            jdbc.update("DELETE FROM memory_capture WHERE user_id = ?", dad.id());
            jdbc.update("DELETE FROM memory_revision WHERE owner_user_id = ?", dad.id());
            jdbc.update("DELETE FROM memory WHERE owner_user_id = ?", dad.id());
        }
        if (dad != null) {
            jdbc.update("DELETE FROM task WHERE owner_user_id = ?", dad.id());
        }
        jdbc.update("DELETE FROM chat_message WHERE conversation_id IN (SELECT id FROM conversation WHERE title = ?)", TITLE_OF_CHAT);
        jdbc.update("DELETE FROM conversation WHERE title = ?", TITLE_OF_CHAT);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM agent WHERE hermes_profile = ?", PROFILE);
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
        owners.refreshed(BrowserTurnKeys.browser(run));
    }
}

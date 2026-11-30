package com.bifos.assistant.mcp;

import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.application.ControlPlaneApprovals;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseOutcome;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.mcp.application.McpBrowserTabTools;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeCdpTargets;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.List;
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
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실제 HTTP 경계에서 「내 브라우저」 탭 도구의 계약을 본다(docs/features/agent-browser/design.md 의 「PR1 도구」, 「PR1 먼저 살펴보기와 사람이
 * 없는 실행」). Chrome 의 탭 창구와 컨테이너만 대역이다.
 *
 * <p>테스트 클래스에 트랜잭션을 두지 않는다. 승인한 동작은 승인 트랜잭션 밖에서 돈다.
 */
@BackendIntegrationTest
@OverrideProperties("assistant.browser.enabled=true")
class McpBrowserTabToolsTest {
    private static final String PROFILE = "mcp-browser-tabs";
    private static final String TITLE_OF_CHAT = "브라우저 탭 대화";
    /** 구매 단추가 있는 상품 화면이다. */
    private static final String PRODUCT = """
        {"result":{"value":{"url":"https://mail.example.com/inbox","title":"상품","text":"구매하기 장바구니","elements":[
        {"ref":"e1","kind":"link","label":"홈"},
        {"ref":"e2","kind":"button","label":"장바구니"},
        {"ref":"e3","kind":"link","label":"구매하기","human_only":true,"reason":"payment"}]}}}""";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    BrowserSiteBlocks siteBlocks;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ConnectorActionService actionService;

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
    McpBrowserTabTools browserTools;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    ControlPlaneApprovals approvals;

    @Autowired
    ConnectorHandoffs handoffs;

    @Autowired
    HandoffButtons buttons;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private AppUser mom;
    private String token;
    private String root;
    private Conversation conversation;
    private AgentExecution run;


    @BeforeEach
    void setUp() {
        clean();
        dad = users.save(AppUser.of("tabs-dad-" + UUID.randomUUID() + "@example.com", "아빠", 4473L, UserRole.MEMBER));
        mom = users.save(AppUser.of("tabs-mom-" + UUID.randomUUID() + "@example.com", "엄마", 4473L, UserRole.MEMBER));
        token = tokens.issue(PROFILE, "browser-tabs").rawToken();
        Agent agent = agents.save(Agent.of(
            "browser-tabs-agent", "탭 비서", PROFILE, "http://runtime.test/p/" + PROFILE, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id()));
        conversation = conversations.save(Conversation.startedBy(dad.id(), TITLE_OF_CHAT, agent.id(), Instant.now()));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
        cdp.pages.add(new CdpTarget("TAB1", "받은 편지함", "https://mail.example.com/inbox"));
        cdp.pages.add(new CdpTarget("TAB2", "오늘의 뉴스", "https://news.example.com/today"));
    }


    @AfterEach
    void tearDown() {
        clean();
    }


    @Test
    @DisplayName("브라우저가 없거나 사용자가 켜지 않았으면 탭을 보이지 않고 까닭과 「내 브라우저」 화면을 돌려준다")
    void refusesUntilUserTurnsItOn() throws Exception {
        JsonNode missing = call("browser_tabs", json.createObjectNode());
        assertThat(isError(missing)).isTrue();
        assertThat(text(missing)).contains("no_browser", "/browser").doesNotContain("받은 편지함");

        browsers.create(dad.id());
        JsonNode off = call("browser_tabs", json.createObjectNode());
        assertThat(isError(off)).isTrue();
        assertThat(text(off)).contains("user_off", "/browser").doesNotContain("받은 편지함");
        assertThat(cdp.closed).isEmpty();
    }


    @Test
    @DisplayName("켜면 켜진 브라우저의 탭을 보고, 꺼진 브라우저는 켜지 않고 빈 목록이다")
    void listsTabsWhenOn() throws Exception {
        browsers.create(dad.id());
        control.setUser(current(dad), true);

        JsonNode stopped = call("browser_tabs", json.createObjectNode());
        assertThat(text(stopped)).contains("browser_stopped").doesNotContain("TAB1");

        browsers.start(dad.id());
        JsonNode listed = call("browser_tabs", json.createObjectNode());
        assertThat(isError(listed)).as(text(listed)).isFalse();
        assertThat(text(listed)).contains("TAB1", "받은 편지함", "https://mail.example.com/inbox", "TAB2");
    }


    @Test
    @DisplayName("닫기는 카드만 띄우고, 카드는 탭 제목과 사이트를 보이며 실행 칸을 보이지 않는다. 승인하면 그 탭만 닫고 알림 줄에 수만 남긴다")
    void closesAfterApproval() throws Exception {
        turnOn(dad);

        JsonNode result = call("browser_tab_close", tabIds("TAB1"));

        assertThat(isError(result)).as(text(result)).isFalse();
        assertThat(text(result)).contains("approval_requested", "아직 닫지 않았다");
        assertThat(cdp.closed).isEmpty();
        ConnectorAction card = actions.findAll().getFirst();
        assertThat(card.conversationId()).isEqualTo(conversation.id());
        var view = actionService.listForConversation(current(dad), conversation.id()).getFirst();
        assertThat(view.title()).isEqualTo("브라우저 탭 닫기");
        assertThat(view.argsJson()).contains("받은 편지함 · mail.example.com").doesNotContain("targets", "TAB1");

        var approved = actionService.approve(current(dad), card.publicId(), null, false);

        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(cdp.closed).containsExactly("TAB1");
        assertThat(notices()).singleElement().asString().startsWith("탭 1개를 닫았어요").doesNotContain("받은 편지함", "mail.example.com");
    }


    @Test
    @DisplayName("다른 사용자는 그 카드를 승인할 수 없고, 승인 전에 탭이 다른 페이지로 가면 닫지 않는다")
    void otherUserCannotApproveAndMovedTabStays() throws Exception {
        turnOn(dad);
        call("browser_tab_close", tabIds("TAB1", "TAB2"));
        ConnectorAction card = actions.findAll().getFirst();

        assertThatThrownBy(() -> actionService.approve(current(mom), card.publicId(), null, false)).isInstanceOf(ApiException.class);
        assertThat(cdp.closed).isEmpty();

        cdp.pages.removeIf(page -> page.id().equals("TAB2"));
        cdp.pages.add(new CdpTarget("TAB2", "다른 글", "https://news.example.com/other"));
        actionService.approve(current(dad), card.publicId(), null, false);

        assertThat(cdp.closed).containsExactly("TAB1");
        assertThat(cdp.pages).extracting(CdpTarget::id).containsExactly("TAB2");
    }


    @Test
    @DisplayName("카드를 띄운 뒤 사용자가 스위치를 끄면 승인해도 닫지 않고 실패로 끝난다")
    void switchOffBeforeApprovalRefuses() throws Exception {
        turnOn(dad);
        call("browser_tab_close", tabIds("TAB1"));
        ConnectorAction card = actions.findAll().getFirst();
        control.setUser(current(dad), false);

        var finished = actionService.approve(current(dad), card.publicId(), null, false);

        assertThat(finished.status()).isEqualTo(ActionStatus.FAILED);
        assertThat(cdp.closed).isEmpty();
    }


    @Test
    @DisplayName("목록에 없는 탭 번호, 내부 주소는 카드 없이 거절하고 공개 주소는 승인 뒤 연다")
    void validatesBeforeCard() throws Exception {
        turnOn(dad);

        assertThat(text(call("browser_tab_close", tabIds("TAB1", "NOPE")))).contains("unknown_tab");
        assertThat(text(call("browser_tab_open", url("http://192.168.0.1/admin")))).contains("invalid_url");
        assertThat(text(call("browser_tab_open", url("file:///etc/passwd")))).contains("invalid_url");
        assertThat(actions.findAll()).isEmpty();

        JsonNode opened = call("browser_tab_open", url("https://www.example.com/reserve"));
        assertThat(isError(opened)).as(text(opened)).isFalse();
        actionService.approve(current(dad), actions.findAll().getFirst().publicId(), null, false);
        assertThat(cdp.created).containsExactly("https://www.example.com/reserve");
    }


    @Test
    @DisplayName("쓰기를 켜지 않은 먼저 살펴보기에서도 탭을 보고 닫기 카드를 띄운다")
    void checkTreeAcceptsBrowserTools() throws Exception {
        turnOn(dad);
        ProactiveCheck check = ProactiveCheck.started(dad.id(), run.agentId(), conversation.id(), CheckTrigger.MANUAL, false, Instant.now());
        check.attachRoot(run.id(), root);
        ProactiveCheck saved = checks.save(check);
        try {
            JsonNode listed = call("browser_tabs", json.createObjectNode());
            assertThat(isError(listed)).as(text(listed)).isFalse();
            assertThat(text(call("browser_page_read", tabId("NOPE")))).contains("unknown_tab");
            JsonNode closing = call("browser_tab_close", tabIds("TAB2"));
            assertThat(isError(closing)).as(text(closing)).isFalse();
            assertThat(actions.findAll()).singleElement()
                .satisfies(card -> assertThat(card.status()).isEqualTo(ActionStatus.PENDING));
            assertThat(cdp.closed).isEmpty();
        } finally {
            checks.delete(saved);
        }
    }


    @Test
    @DisplayName("카드에서 가려지는 주소, 대화 없는 실행은 카드를 띄우지 않고, 모양이 틀린 인자는 인자 오류다")
    void refusesUndisplayableAndMalformed() throws Exception {
        turnOn(dad);

        JsonNode hidden = call("browser_tab_open", url("https://www.example.com/reset?token=" + "a1b2c3d4".repeat(6)));
        assertThat(text(hidden)).contains("url_not_displayable");
        assertThat(call("browser_tab_close", tabIds()).has("error")).isTrue();
        assertThat(call("browser_tab_close", tabIds(new String[21])).has("error")).isTrue();
        assertThat(call("browser_tab_open", url("https://www.example.com/" + "a".repeat(2001))).has("error")).isTrue();
        assertThat(call("browser_tabs", url("https://www.example.com/")).has("error")).isTrue();

        jdbc.update("UPDATE agent_execution SET conversation_id = NULL WHERE id = ?", run.id());
        assertThat(text(call("browser_tab_close", tabIds("TAB1")))).contains("no_conversation");
        assertThat(actions.findAll()).isEmpty();
    }


    @Test
    @DisplayName("카드를 띄운 뒤 관리자가 그룹 전체를 끄면 승인해도 닫지 않고, 다음 호출도 거절한다")
    void adminOffBeforeApprovalRefuses() throws Exception {
        turnOn(dad);
        call("browser_tab_close", tabIds("TAB1"));
        ConnectorAction card = actions.findAll().getFirst();
        control.setAdmin(dad.groupId(), false);
        try {
            var finished = actionService.approve(current(dad), card.publicId(), null, false);

            assertThat(finished.status()).isEqualTo(ActionStatus.FAILED);
            assertThat(cdp.closed).isEmpty();
            assertThat(text(call("browser_tabs", json.createObjectNode()))).contains("admin_off").doesNotContain("TAB1");
        } finally {
            jdbc.update("DELETE FROM group_setting WHERE setting_key = 'BROWSER_AGENT_CONTROL'");
        }
    }


    @Test
    @DisplayName("읽기는 스위치가 꺼졌으면 까닭을, 막는 사이트와 목록에 없는 탭은 붙지 않고 거절을 돌려준다. 막는 사이트는 목록에도 없고 열기 카드도 없다")
    void readAndBlockedSites() throws Exception {
        cdp.pages.add(new CdpTarget("BANK1", "인터넷 뱅킹", "https://obank.kbstar.com/quics"));
        assertThat(text(call("browser_page_read", tabId("TAB1")))).contains("no_browser").doesNotContain("받은 편지함");
        turnOn(dad);

        assertThat(text(call("browser_tabs", json.createObjectNode()))).contains("TAB1").doesNotContain("BANK1", "인터넷 뱅킹");
        JsonNode bank = call("browser_page_read", tabId("BANK1"));
        assertThat(isError(bank)).isTrue();
        assertThat(text(bank)).contains("blocked_site").doesNotContain("인터넷 뱅킹", "kbstar");
        assertThat(text(call("browser_page_read", tabId("NOPE")))).contains("unknown_tab");
        assertThat(text(call("browser_tab_open", url("https://accounts.google.com/")))).contains("blocked_site");
        assertThat(actions.findAll()).isEmpty();
        assertThat(call("browser_page_read", json.createObjectNode()).has("error")).isTrue();
        assertThat(call("browser_page_read", tabId("TAB1").put("x", 1)).has("error")).isTrue();
    }


    @Test
    @DisplayName("관리자가 더한 사이트는 목록, 읽기, 사진, 열기에서 빠지고, 사진은 글과 JPEG 그림 두 조각으로 돌아온다")
    void groupBlockedSitesAndScreenshot() throws Exception {
        turnOn(dad);
        cdp.pageRead = """
            {"result":{"value":{"url":"https://mail.example.com/inbox","title":"받은 편지함","text":"새 메일","elements":[],
            "secret_filled":false,"frames":[],"frames_truncated":false}}}
            """;
        siteBlocks.replace(dad.groupId(), List.of("news.example.com"));
        try {
            assertThat(text(call("browser_tabs", json.createObjectNode()))).contains("TAB1").doesNotContain("TAB2", "오늘의 뉴스");
            assertThat(text(call("browser_page_read", tabId("TAB2")))).contains("blocked_site");
            assertThat(text(call("browser_page_screenshot", tabId("TAB2")))).contains("blocked_site");
            assertThat(text(call("browser_tab_open", url("https://m.news.example.com/")))).contains("blocked_site");
            assertThat(actions.findAll()).isEmpty();

            JsonNode shot = call("browser_page_screenshot", tabId("TAB1"));
            assertThat(isError(shot)).isFalse();
            assertThat(text(shot)).contains("\"site\":\"mail.example.com\"").doesNotContain("새 메일", "inbox");
            assertThat(shot.path("result").path("content").get(1).path("type").asString()).isEqualTo("image");
            assertThat(shot.path("result").path("content").get(1).path("mimeType").asString()).isEqualTo("image/jpeg");
        } finally {
            jdbc.update("DELETE FROM group_setting WHERE setting_key = 'BROWSER_BLOCKED_SITES'");
        }
    }


    @Test
    @DisplayName("화면 조작은 스위치가 꺼졌으면 까닭을 돌려주고, 모양이 틀린 단계는 인자 오류이며, 카드를 만들지 않는다")
    void actRefusesBeforeReading() throws Exception {
        assertThat(text(call("browser_page_act", act("TAB1", "e1", "type", "홍길동")))).contains("no_browser").doesNotContain("홍길동");
        turnOn(dad);

        assertThat(call("browser_page_act", act("TAB1", "e1", "click", "글")).has("error")).isTrue();
        assertThat(call("browser_page_act", act("TAB1", "x1", "click", null)).has("error")).isTrue();
        assertThat(call("browser_page_act", tabId("TAB1")).has("error")).isTrue();
        assertThat(text(call("browser_page_act", act("NOPE", "e1", "click", null)))).contains("unknown_tab");
        assertThat(actions.findAll()).isEmpty();
    }


    @Test
    @DisplayName("화면 조작 카드를 승인하면 글자를 넣고 사람 몫 단추 앞에서 멈춰, 넘기기 카드와 알림을 내고 그 탭을 지키며 「다 했어요」 로 이어 가고 알림을 읽음으로 바꾼다")
    void approvedActTypesAndHandsOff() throws Exception {
        turnOn(dad);
        cdp.pageRead = """
            {"result":{"value":{"url":"https://mail.example.com/inbox","title":"메일 쓰기","text":"본문","elements":[
            {"ref":"e1","kind":"input","label":"제목","input_type":"text"},
            {"ref":"e2","kind":"button","label":"보내기","human_only":true,"reason":"publish"}]}}}""";
        ObjectNode arguments = act("TAB1", "e1", "type", "안녕하세요");
        ((ArrayNode)arguments.get("steps")).addObject().put("ref", "e2").put("action", "click");

        JsonNode requested = call("browser_page_act", arguments);

        assertThat(isError(requested)).as(text(requested)).isFalse();
        assertThat(cdp.inserted).isEmpty();
        var view = actionService.listForConversation(current(dad), conversation.id()).getFirst();
        assertThat(view.title()).isEqualTo("브라우저 화면 조작");
        assertThat(view.argsJson()).contains("「제목」 에 「안녕하세요」 넣기", "「보내기」").doesNotContain("\"plan\"", "\"screen\"");
        ConnectorAction card = actions.findAll().getFirst();

        var approved = actionService.approve(current(dad), card.publicId(), null, false);

        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(cdp.inserted).containsExactly("안녕하세요");
        assertThat(notices()).last().asString().contains("1개").doesNotContain("안녕하세요");
        assertThat(handoffs.open(current(dad), conversation.id())).singleElement().satisfies(open -> {
            assertThat(open.need()).isEqualTo(HandoffNeed.HUMAN_STEP);
            assertThat(open.connectorTitle()).isEqualTo(ControlPlaneActions.TITLE);
            assertThat(open.tab()).isEqualTo("TAB1");
        });
        String unread = "SELECT COUNT(*) FROM notification WHERE kind = 'HANDOFF_REQUESTED' AND source_public_id = ? AND read_at IS NULL";
        assertThat(jdbc.queryForObject(unread, Integer.class, card.publicId())).isEqualTo(1);
        assertThat(text(call("browser_tabs", json.createObjectNode()))).doesNotContain("TAB1").contains("TAB2");

        cdp.pages.removeIf(page -> page.id().equals("TAB1"));
        assertThat(buttons.close(current(dad), conversation.id(), card.publicId(), HandoffCloseOutcome.DONE))
            .isEqualTo(HandoffCloseResult.CONTINUE);
        assertThat(jdbc.queryForObject(unread, Integer.class, card.publicId())).isZero();
    }


    @Test
    @DisplayName("구매 단추 하나만 눌러 달라고 하면 카드는 누를 단계 없이 멈출 곳만 보이고, 승인하면 그 단추를 누르지 않고 넘기기 카드를 띄운다")
    void purchaseButtonEndsInHandoffCard() throws Exception {
        turnOn(dad);
        cdp.pageRead = PRODUCT;

        JsonNode requested = call("browser_page_act", act("TAB1", "e3", "click", null));

        assertThat(isError(requested)).as(text(requested)).isFalse();
        var view = actionService.listForConversation(current(dad), conversation.id()).getFirst();
        assertThat(view.argsJson()).contains("「구매하기」 는 누르지 않고 멈춰서").doesNotContain("누르기");
        ConnectorAction card = actions.findAll().getFirst();

        var approved = actionService.approve(current(dad), card.publicId(), null, false);

        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(cdp.commands).isEmpty();
        assertThat(handoffs.open(current(dad), conversation.id())).singleElement().satisfies(open -> {
            assertThat(open.need()).isEqualTo(HandoffNeed.HUMAN_STEP);
            assertThat(open.tab()).isEqualTo("TAB1");
        });
    }


    @Test
    @DisplayName("일반 단추를 눌러 달라고 하면 승인 뒤 그 단추를 누르고 넘기기 카드는 띄우지 않는다")
    void plainButtonIsClicked() throws Exception {
        turnOn(dad);
        cdp.pageRead = PRODUCT;

        JsonNode requested = call("browser_page_act", act("TAB1", "e2", "click", null));

        assertThat(isError(requested)).as(text(requested)).isFalse();
        ConnectorAction card = actions.findAll().getFirst();
        var approved = actionService.approve(current(dad), card.publicId(), null, false);

        assertThat(approved.status()).isEqualTo(ActionStatus.SUCCEEDED);
        assertThat(cdp.commands).singleElement().asString().contains("\"ref\":\"e2\"", "\"op\":\"click\"", "\"label\":\"장바구니\"");
        assertThat(handoffs.open(current(dad), conversation.id())).isEmpty();
    }


    @Test
    @DisplayName("읽기와 화면 조작의 도구 설명은 사람 몫 단추를 글 안내 대신 그 단추 앞에서 멈추는 카드로 넘기라고 이끈다")
    void descriptionsLeadHumanStepToCard() throws Exception {
        turnOn(dad);
        cdp.pageRead = PRODUCT;

        assertThat(text(call("browser_page_read", tabId("TAB1")))).contains("직접 눌러 달라는 글로만", "browser_page_act", "\"human_only\":true");
        assertThat(browserTools.definitions()).filteredOn(tool -> McpBrowserTabTools.ACT.equals(tool.get("name"))).singleElement()
            .satisfies(tool -> assertThat(String.valueOf(tool.get("description"))).contains("그 단추 하나만이어도 된다", "직접 눌러 달라는 글로만"));
    }


    private ObjectNode act(String tab, String ref, String action, String value) {
        ObjectNode arguments = json.createObjectNode().put("tab_id", tab);
        ObjectNode step = arguments.putArray("steps").addObject().put("ref", ref).put("action", action);
        if (value != null) {
            step.put("text", value);
        }
        return arguments;
    }


    private ObjectNode tabId(String value) {
        return json.createObjectNode().put("tab_id", value);
    }


    private void turnOn(AppUser user) {
        browsers.create(user.id());
        browsers.start(user.id());
        control.setUser(current(user), true);
    }


    private ObjectNode tabIds(String... ids) {
        ObjectNode arguments = json.createObjectNode();
        var array = arguments.putArray("tab_ids");
        for (String id : ids) {
            array.add(id == null ? "T" + array.size() : id);
        }
        return arguments;
    }


    private ObjectNode url(String value) {
        return json.createObjectNode().put("url", value);
    }


    private List<String> notices() {
        return messages.findByConversationIdOrderByIdAsc(conversation.id()).stream()
            .filter(message -> message.role() == MessageRole.SYSTEM)
            .map(message -> message.content())
            .toList();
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
}

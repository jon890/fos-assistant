package com.bifos.assistant.connector.accountcard;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountInput;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.accountcard.application.service.AccountCardSweep;
import com.bifos.assistant.connector.accountcard.presentation.AccountCardController;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.notification.domain.type.NotificationTargetType;
import com.bifos.assistant.notification.infra.repository.NotificationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.mcp.McpCallSigner;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 저장한 계좌의 카드를 실제 도구, DB, 데이터 key, API 로 확인한다. 이름과 번호는 모두 지어낸 것이다. */
@BackendIntegrationTest
class AccountCardsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-20T00:00:00Z");
    private static final String NUMBER = "110000004821";
    private static final String DASHED = "110-000-004821";
    private static final String OTHER = "333000009731";
    private static final String OTHER_DASHED = "333-000-009731";
    private static final String LABELS = "\"owner\":\"FAMILY\",\"holder\":\"가짜이름\",\"bank\":\"가짜은행\",\"nickname\":\"생활비\"";

    @Autowired
    McpToolRegistry tools;

    @Autowired
    AccountCardController controller;

    @Autowired
    AccountCardSweep sweep;

    @Autowired
    BankAccounts accounts;

    @Autowired
    NotificationRepository notifications;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TestClock clock;

    private Agent agent;
    private CurrentUser user;
    private Conversation conversation;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        agent = McpCallSigner.agentFor(agents, "account-cards-test");
        user = someone();
        conversation = conversations.save(Conversation.startedForRoom(user.id(), "계좌 카드", agent.id(), NOW));
        signIn(user);
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }


    private CurrentUser someone() {
        String email = "account-card-" + UUID.randomUUID() + "@example.com";
        return new CurrentUser(users.save(AppUser.of(email, email, 1L, UserRole.MEMBER)).id(), email, email, 1L, UserRole.MEMBER);
    }


    private static void signIn(CurrentUser who) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(who, null, List.of()));
    }


    /** 사용자가 그 글을 보내 시작한 실행이다. */
    private AgentExecution turn(String typed, ExecutionStatus status) {
        ChatMessage question = messages.save(ChatMessage.fromUser(conversation.id(), user.id(), typed, clock.instant()));
        AgentExecution.Builder builder = AgentExecution.builder().userId(user.id()).conversationId(conversation.id()).agentId(agent.id())
            .profileName("account-cards-test").costMode(CostMode.SUBSCRIPTION).status(status);
        AgentExecution saved = executions
            .save(status == ExecutionStatus.RUNNING ? builder.startedAt(clock.instant()).build() : builder.timing(clock.instant(), clock.instant()).build());
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", question.id(), saved.id());
        return executions.findById(saved.id()).orElseThrow();
    }


    private McpToolResult call(McpToolName tool, AgentExecution origin, String arguments) {
        return tools.call(tool, new McpCaller(user, origin, mock(McpCallContext.class)), JSON.readTree(arguments));
    }


    /** 사용자가 저장하거나 고쳐 달라고 한 때다. */
    private McpToolResult save(String typed, String arguments) {
        return call(McpToolName.ACCOUNT_SAVE, turn(typed, ExecutionStatus.SUCCEEDED), ((ObjectNode)JSON.readTree(arguments)).put("asked", true).toString());
    }


    private void card(String id, String action) {
        McpToolResult result = call(McpToolName.ACCOUNT_CARD, turn("그 계좌를 처리해 줘", ExecutionStatus.SUCCEEDED),
            "{\"account_id\":\"" + id + "\",\"action\":\"" + action + "\"}");
        assertThat(status(result)).isEqualTo("card_opened");
    }


    private static String status(McpToolResult result) {
        // 이름표가 든 결과는 바깥 글로 감싸 와서 앞뒤 글을 뗀다
        return result.text().replaceAll("(?s).*\"status\":\"([a-z_]+)\".*", "$1");
    }


    private BankAccountView add(String nickname, String number) {
        return accounts.add(user.id(), BankAccountInput.read(("{\"owner\":\"FAMILY\",\"holder\":\"가짜이름\",\"bank\":\"가짜은행\",\"nickname\":\"" + nickname
            + "\",\"number\":\"" + number + "\"}").getBytes(StandardCharsets.UTF_8)));
    }


    private List<BankAccountView> saved() {
        return accounts.list(user.id()).accounts();
    }


    private String numberOf(String id) {
        return new String(accounts.reveal(user.id(), id), StandardCharsets.US_ASCII);
    }


    private MockHttpServletResponse send(MockHttpServletRequestBuilder request) {
        try {
            return MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new GlobalExceptionHandler()).build().perform(request)
                .andExpect(matchesContract("chat")).andReturn().getResponse();
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }


    private String path() {
        return "/api/v1/chat/conversations/" + conversation.publicId() + "/account-cards";
    }


    private List<JsonNode> cards() {
        return JSON.readTree(text(send(get(path())))).valueStream().toList();
    }


    private static String text(MockHttpServletResponse response) {
        return new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
    }


    private JsonNode only() {
        List<JsonNode> found = cards();
        assertThat(found).hasSize(1);
        return found.getFirst();
    }


    private MockHttpServletResponse answer(JsonNode card, String action, String body) {
        MockHttpServletRequestBuilder request = post(path() + "/" + card.path("cardId").asString() + "/" + action);
        return send(body == null ? request : request.contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8)));
    }


    private static void assertAnswered(MockHttpServletResponse response, String state) {
        assertThat(response.getStatus()).as(text(response)).isEqualTo(200);
        assertThat(JSON.readTree(text(response)).path("state").asString()).isEqualTo(state);
    }


    private static void assertRefused(MockHttpServletResponse response, String code) {
        assertThat(response.getStatus()).isGreaterThanOrEqualTo(400);
        assertThat(JSON.readTree(text(response)).path("code").asString()).isEqualTo(code);
    }


    private long waitingNumbers() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM connector_action WHERE user_id = ? AND args_json IS NOT NULL", Long.class, user.id());
    }


    private long unreadNotices() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id = ? AND read_at IS NULL", Long.class, user.id());
    }


    @Test
    @DisplayName("도구가 번호 바꾸기와 지우기를 불러도 계좌는 그대로이고, 사람이 카드를 눌러야만 바뀌고 지워진다")
    void onlyPersonChangesNumber() {
        String id = add("생활비", NUMBER).id();

        McpToolResult change = save(OTHER_DASHED + " 로 바꿔 줘", "{\"account_id\":\"" + id + "\",\"number_tail\":\"9731\"}");
        card(id, "DELETE");

        assertThat(status(change)).isEqualTo("card_opened");
        assertThat(numberOf(id)).isEqualTo(NUMBER);
        List<JsonNode> open = cards();
        assertThat(open).extracting(card -> card.path("kind").asString()).containsExactly("CHANGE_NUMBER", "DELETE");
        assertThat(notifications.findAll()).filteredOn(notice -> notice.userId().equals(user.id())).allSatisfy(notice -> {
            assertThat(notice.targetType()).isEqualTo(NotificationTargetType.ACCOUNT_CARD);
            assertThat(notice.title() + notice.body()).as("은행, 별명, 번호를 넣지 않는다").isEqualTo("계좌를 확인해 주세요");
        }).extracting(notice -> notice.targetPublicId().toString()).as("알림마다 자기 카드를 가리킨다")
            .containsExactlyInAnyOrderElementsOf(open.stream().map(card -> card.path("cardId").asString()).toList());
        assertThat(open.getFirst().path("last4").asString()).isEqualTo("4821");
        assertThat(open.getFirst().path("newLast4").asString()).isEqualTo("9731");
        assertThat(unreadNotices()).isEqualTo(2);
        MockHttpServletResponse whole = answer(open.getFirst(), "number", null);
        assertThat(text(whole)).isEqualTo("{\"number\":\"" + OTHER + "\"}");
        assertThat(whole.getHeader("Cache-Control")).isEqualTo("no-store");

        assertAnswered(answer(open.getFirst(), "confirm", null), "DONE");
        assertThat(numberOf(id)).isEqualTo(OTHER);
        assertThat(waitingNumbers()).isZero();
        assertRefused(answer(open.getFirst(), "number", null), "CONNECTOR_ACTION_NOT_PENDING");
        assertThat(unreadNotices()).isEqualTo(1);
    }


    @Test
    @DisplayName("지우기 카드를 누르면 계좌를 지우고, 같은 카드를 다시 누르거나 닫을 수 없다")
    void answersOnce() {
        String id = add("생활비", NUMBER).id();
        add("월세", OTHER);
        card(id, "DELETE");
        JsonNode shown = only();

        assertAnswered(answer(shown, "confirm", null), "DONE");

        assertThat(saved()).extracting(BankAccountView::nickname).containsExactly("월세");
        assertRefused(answer(shown, "confirm", null), "CONNECTOR_ACTION_NOT_PENDING");
        assertRefused(answer(shown, "close", null), "CONNECTOR_ACTION_NOT_PENDING");
        assertThat(saved()).hasSize(1);
        assertThat(only().path("state").asString()).isEqualTo("DONE");
    }


    @Test
    @DisplayName("같은 카드를 동시에 두 번 눌러도 한 번만 한다")
    void answersOnceTogether() throws Exception {
        save("계좌 저장해 줘", "{" + LABELS + "}");
        JsonNode shown = only();
        Callable<Integer> press = () -> {
            signIn(user);
            try {
                return answer(shown, "confirm", "{\"number\":\"" + DASHED + "\"}").getStatus();
            } finally {
                SecurityContextHolder.clearContext();
            }
        };
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(press);
            var second = pool.submit(press);
            assertThat(List.of(first.get(), second.get())).containsExactlyInAnyOrder(200, 409);
        }
        assertThat(saved()).hasSize(1);
        assertThat(only().path("state").asString()).isEqualTo("DONE");
    }


    @Test
    @DisplayName("다른 사용자의 카드와 다른 대화의 카드는 없는 카드와 같고, 만료된 카드의 답은 거절한다")
    void refusesOthersAndExpired() {
        String id = add("생활비", NUMBER).id();
        card(id, "DELETE");
        JsonNode shown = only();
        CurrentUser owner = user;
        Conversation theirs = conversation;

        user = someone();
        signIn(user);
        assertThat(answer(shown, "confirm", null).getStatus()).isEqualTo(404);
        conversation = conversations.save(Conversation.startedForRoom(user.id(), "다른 사람의 대화", agent.id(), NOW));
        for (String action : List.of("confirm", "close", "number")) {
            assertRefused(answer(shown, action, null), "CONNECTOR_ACTION_NOT_FOUND");
        }
        user = owner;
        signIn(user);
        conversation = conversations.save(Conversation.startedForRoom(user.id(), "내 다른 대화", agent.id(), NOW));
        assertRefused(answer(shown, "confirm", null), "CONNECTOR_ACTION_NOT_FOUND");

        conversation = theirs;
        clock.advance(Duration.ofHours(24));
        assertThat(only().path("state").asString()).isEqualTo("EXPIRED");
        assertRefused(answer(shown, "confirm", null), "CONNECTOR_ACTION_NOT_PENDING");
        sweep.sweep();
        assertThat(only().path("state").asString()).isEqualTo("EXPIRED");
        assertRefused(answer(shown, "close", null), "CONNECTOR_ACTION_NOT_PENDING");
        assertThat(saved()).hasSize(1);
        assertThat(unreadNotices()).isZero();
    }


    @Test
    @DisplayName("카드를 띄운 뒤 설정 화면에서 계좌를 고치거나 지웠으면 아무것도 바꾸지 않고 그사이 바뀌었다고 답한다")
    void leavesChangedAccount() {
        String id = add("생활비", NUMBER).id();
        String gone = add("월세", OTHER).id();
        card(id, "DELETE");
        card(gone, "DELETE");
        accounts.edit(user.id(), id, BankAccountInput.read("{\"nickname\":\"고친 별명\"}".getBytes(StandardCharsets.UTF_8)));
        accounts.delete(user.id(), gone);

        for (JsonNode shown : cards()) {
            assertAnswered(answer(shown, "confirm", null), "CHANGED");
        }

        assertThat(saved()).extracting(BankAccountView::nickname).containsExactly("고친 별명");
    }


    @Test
    @DisplayName("번호 없이 저장해 달라고 하면 카드에 넣은 번호로 저장하고, 거절된 답은 고쳐서 다시 보낼 수 있다")
    void savesNumberTypedInCard() {
        add("생활비", OTHER);
        McpToolResult opened = save("엄마 계좌 저장해 줘", "{\"owner\":\"FAMILY\"}");
        JsonNode shown = only();

        assertThat(status(opened)).isEqualTo("card_opened");
        assertThat(shown.path("kind").asString()).isEqualTo("ENTER_NUMBER");
        assertRefused(answer(shown, "confirm", null), "VALIDATION_FAILED");
        assertRefused(answer(shown, "confirm", "{\"bank\":\"가짜은행\",\"nickname\":\"생활비\",\"number\":\"" + DASHED + "\"}"), "SAVED_ACCOUNT_NICKNAME_TAKEN");
        assertThat(only().path("state").asString()).isEqualTo("OPEN");

        assertAnswered(answer(shown, "confirm", "{\"bank\":\"가짜은행\",\"nickname\":\"엄마\",\"number\":\"" + DASHED + "\"}"), "DONE");
        BankAccountView added = saved().getLast();
        assertThat(added.nickname()).isEqualTo("엄마");
        assertThat(numberOf(added.id())).isEqualTo(NUMBER);
        assertThat(only().path("accountId").asString()).isEqualTo(added.id());
    }


    @Test
    @DisplayName("이미 저장한 번호를 새 계좌 카드에 넣으면 더하지 않고, 했다고 하지 않으며 있던 계좌를 보인다")
    void tellsAlreadySaved() {
        String id = add("생활비", NUMBER).id();
        save("엄마 계좌 저장해 줘", "{}");

        assertAnswered(answer(only(), "confirm", "{\"owner\":\"FAMILY\",\"bank\":\"가짜은행\",\"nickname\":\"엄마\",\"number\":\"" + DASHED + "\"}"), "ALREADY_SAVED");

        assertThat(only().path("accountId").asString()).isEqualTo(id);
        assertThat(only().path("nickname").asString()).isEqualTo("생활비");
        assertThat(saved()).extracting(BankAccountView::nickname).containsExactly("생활비");
    }


    @Test
    @DisplayName("번호를 적지 않고 바꾸거나 다시 보여 달라고 하면 번호 넣기 카드와 번호 보기 카드를 띄우고 번호는 그대로다")
    void opensNumberCards() {
        String id = add("생활비", NUMBER).id();
        assertThat(status(save("번호를 바꾸고 싶어", "{\"account_id\":\"" + id + "\"}"))).isEqualTo("card_opened");
        card(id, "SHOW");
        List<JsonNode> open = cards();

        assertThat(open).extracting(card -> card.path("kind").asString()).containsExactly("ENTER_NUMBER", "SHOW");
        assertRefused(answer(open.getLast(), "confirm", null), "CONNECTOR_ACTION_NOT_PENDING");
        assertRefused(answer(open.getFirst(), "confirm", "{\"nickname\":\"딴 별명\",\"number\":\"" + OTHER + "\"}"), "VALIDATION_FAILED");
        assertThat(numberOf(id)).isEqualTo(NUMBER);
        assertAnswered(answer(open.getFirst(), "confirm", "{\"number\":\"" + OTHER + "\"}"), "DONE");
        assertThat(numberOf(id)).isEqualTo(OTHER);
        assertAnswered(answer(open.getLast(), "close", null), "CLOSED");
    }


    @Test
    @DisplayName("같은 계좌에 같은 카드를 다시 띄우면 앞 카드를 없애고, 처리하다 끊긴 카드는 모른다고 닫는다")
    void replacesAndClosesStuck() {
        String id = add("생활비", NUMBER).id();
        card(id, "DELETE");
        JsonNode old = only();
        card(id, "DELETE");
        assertThat(only().path("cardId")).isNotEqualTo(old.path("cardId"));
        assertRefused(answer(old, "confirm", null), "CONNECTOR_ACTION_NOT_PENDING");

        jdbc.update("UPDATE connector_action SET decided_at = created_at WHERE user_id = ? AND decided_at IS NULL", user.id());
        assertThat(only().path("state").asString()).isEqualTo("WORKING");
        clock.advance(Duration.ofMinutes(6));
        sweep.sweep();
        assertThat(only().path("state").asString()).isEqualTo("UNKNOWN");
        assertThat(saved()).hasSize(1);
    }


    @Test
    @DisplayName("답 없이 만료하거나 닫은 번호 바꾸기 카드는 봉인한 새 번호를 지우고 계좌를 그대로 둔다")
    void dropsUnansweredNumber() {
        String id = add("생활비", NUMBER).id();
        String change = "{\"account_id\":\"" + id + "\",\"number_tail\":\"9731\"}";
        save(OTHER_DASHED + " 로 바꿔 줘", change);
        assertThat(waitingNumbers()).isEqualTo(1);
        assertAnswered(answer(only(), "close", null), "CLOSED");
        assertThat(waitingNumbers()).isZero();

        save(OTHER_DASHED + " 로 바꿔 줘", change);
        clock.advance(Duration.ofHours(24));
        sweep.sweep();
        assertThat(waitingNumbers()).isZero();
        assertThat(cards()).extracting(card -> card.path("state").asString()).containsExactly("CLOSED", "EXPIRED");
        assertThat(numberOf(id)).isEqualTo(NUMBER);
    }


    @Test
    @DisplayName("대화에서 바로 저장하거나 이름표를 고치면 답을 기다리지 않는 줄을 남기고 알리지 않는다")
    void leavesSavedLine() {
        assertThat(status(save(DASHED + " 저장해 줘", "{\"number_tail\":\"4821\"," + LABELS + "}"))).isEqualTo("saved");
        save("별명을 월세로", "{\"account_id\":\"" + saved().getFirst().id() + "\",\"nickname\":\"월세\"}");

        assertThat(cards()).extracting(card -> card.path("kind").asString()).containsExactly("SAVED", "SAVED");
        assertThat(cards()).extracting(card -> card.path("nickname").asString()).containsExactly("생활비", "월세");
        assertRefused(answer(cards().getFirst(), "confirm", null), "CONNECTOR_ACTION_NOT_PENDING");
        assertThat(unreadNotices()).isZero();
    }


    @Test
    @DisplayName("카드에 넣은 번호는 도구 결과, 카드와 오류 응답, 로그, 모든 테이블의 글 칸에 없고 새 실행도 만들지 않는다")
    void keepsWholeNumberOut() {
        Logger root = (Logger)LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
        List<String> seen = new ArrayList<>();
        long before;
        try {
            seen.add(save("계좌 저장해 줘", "{" + LABELS + "}").text());
            before = executions.count();
            JsonNode shown = only();
            seen.add(text(answer(shown, "confirm", "{\"nickname\":\"" + DASHED + "\",\"number\":\"" + DASHED + "\"}")));
            seen.add(text(answer(shown, "confirm", "{\"number\":\"" + DASHED + "00000000\"}")));
            seen.add(text(answer(shown, "confirm", "{\"number\":\"" + DASHED + "\", 깨진 본문")));
            assertThat(saved()).isEmpty();
            seen.add(text(answer(shown, "confirm", "{\"number\":\"" + DASHED + "\"}")));
            seen.add(text(answer(shown, "confirm", "{\"number\":\"" + DASHED + "\"}")));
            seen.add(cards().toString());
            assertThat(saved()).hasSize(1);
            assertThat(executions.count()).isEqualTo(before);
        } finally {
            root.detachAppender(logs);
        }

        assertThat(seen).allSatisfy(text -> assertThat(text).doesNotContain(NUMBER, DASHED));
        assertThat(new ArrayList<>(logs.list)).flatExtracting(event -> Stream.of(event.getFormattedMessage(), String.valueOf(event.getThrowableProxy())).toList())
            .allSatisfy(line -> assertThat(line).doesNotContain(NUMBER, DASHED, "생활비"));
        for (String secret : List.of(NUMBER, DASHED, "가짜이름")) {
            assertThat(columnsContaining(secret, "")).as(secret).isEmpty();
        }
    }


    @Test
    @DisplayName("답을 기다리는 새 번호는 봉인해 두고, 사용자가 적은 메시지 밖의 어느 글 칸과 도구 결과, 로그에도 없다")
    void sealsWaitingNumber() {
        String id = add("생활비", OTHER).id();
        Logger root = (Logger)LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
        List<String> seen = new ArrayList<>();
        try {
            seen.add(save(DASHED + " 로 바꿔 줘", "{\"account_id\":\"" + id + "\",\"number_tail\":\"4821\"}").text());
            sweep.sweep();
            seen.add(cards().toString());
        } finally {
            root.detachAppender(logs);
        }

        assertThat(cards()).hasSize(1);
        assertThat(waitingNumbers()).isEqualTo(1);
        assertThat(seen).allSatisfy(text -> assertThat(text).doesNotContain(NUMBER, DASHED));
        assertThat(new ArrayList<>(logs.list)).extracting(ILoggingEvent::getFormattedMessage).allSatisfy(line -> assertThat(line).doesNotContain(NUMBER, DASHED));
        assertThat(columnsContaining(NUMBER, "CHAT_MESSAGE")).isEmpty();
        assertThat(columnsContaining(DASHED, "CHAT_MESSAGE")).isEmpty();
        assertThat(jdbc.queryForList("SELECT summary FROM work_log WHERE user_id = ?", String.class, user.id())).allSatisfy(line -> assertThat(line).doesNotContain("4821"));
    }


    /** 모든 테이블의 글 칸에서 그 글이 든 칸을 찾는다. */
    private List<String> columnsContaining(String text, String exceptTable) {
        return jdbc.queryForList("SELECT c.table_name, c.column_name FROM information_schema.columns c JOIN information_schema.tables t"
            + " ON t.table_schema = c.table_schema AND t.table_name = c.table_name"
            + " WHERE c.table_schema = SCHEMA() AND t.table_type = 'BASE TABLE' AND c.data_type LIKE 'CHARACTER%'").stream()
            .filter(column -> !exceptTable.equals(column.get("TABLE_NAME")))
            .filter(column -> jdbc.queryForObject("SELECT COUNT(*) FROM \"" + column.get("TABLE_NAME") + "\" WHERE \"" + column.get("COLUMN_NAME") + "\" LIKE ?", Long.class,
                "%" + text + "%") > 0)
            .map(column -> column.get("TABLE_NAME") + "." + column.get("COLUMN_NAME")).toList();
    }
}

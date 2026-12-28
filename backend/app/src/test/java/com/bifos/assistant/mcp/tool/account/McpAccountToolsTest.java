package com.bifos.assistant.mcp.tool.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountInput;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.browser.bankaccount.application.support.BankAccountWorkLogs;
import com.bifos.assistant.browser.bankaccount.domain.BankAccountEntries;
import com.bifos.assistant.browser.login.infra.repository.BrowserSavedLoginRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountCardKind;
import com.bifos.assistant.mcp.tool.account.application.port.AccountCards;
import com.bifos.assistant.mcp.tool.account.application.service.McpAccountCardTool;
import com.bifos.assistant.mcp.tool.account.application.service.McpAccountListTool;
import com.bifos.assistant.mcp.tool.account.application.service.McpAccountSaveTool;
import com.bifos.assistant.mcp.tool.account.application.support.AccountTurns;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import tools.jackson.databind.JsonNode;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 대화에서 계좌를 저장하고 고치는 도구를 실제 DB 와 데이터 key 로 확인한다. 이름과 번호는 모두 지어낸 것이다. */
@BackendIntegrationTest
class McpAccountToolsTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String NUMBER = "110000004821";
    private static final String DASHED = "110-000-004821";
    private static final String SAVE = "{\"asked\":true,\"number_tail\":\"4821\",\"owner\":\"FAMILY\",\"holder\":\"가짜이름\",\"bank\":\"가짜은행\",\"nickname\":\"생활비\"}";
    private static final long EXECUTION = 990_201L;
    private static final long MESSAGE = 990_301L;

    @Autowired
    BankAccounts accounts;

    @Autowired
    BankAccountWorkLogs workLogs;

    @Autowired
    BrowserSavedLoginRepository repository;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    Clock clock;

    @Autowired
    AppUserRepository users;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    JdbcTemplate jdbc;

    private final AccountCards cards = mock(AccountCards.class);
    private final ExecutionQuestions executions = mock(ExecutionQuestions.class);
    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private CurrentUser user;


    @BeforeEach
    void setUp() {
        user = someone();
    }


    private CurrentUser someone() {
        String email = "account-tool-" + UUID.randomUUID() + "@example.com";
        return new CurrentUser(users.save(AppUser.of(email, email, 1L, UserRole.MEMBER)).id(), email, email, 1L, UserRole.MEMBER);
    }


    private McpToolRegistry registry(BankAccounts store) {
        AccountTurns turns = new AccountTurns(new TurnQuestions(executions, messages, null, null, null));
        return new McpToolRegistry(List.of(new McpAccountListTool(store), new McpAccountSaveTool(store, cards, turns), new McpAccountCardTool(store, cards, turns)),
            new StaticListableBeanFactory(), InstructionTestSupport.sets());
    }


    /** 그 메시지로 시작한 대화의 루트 실행이 부른다. */
    private McpToolResult save(ChatMessage question, String arguments) {
        when(executions.messageIdOf(EXECUTION)).thenReturn(Optional.of(MESSAGE));
        when(messages.findById(MESSAGE)).thenReturn(Optional.of(question));
        return registry(accounts).call(McpToolName.ACCOUNT_SAVE, caller(null, 77L), JSON.readTree(arguments));
    }


    private McpToolResult save(String typed, String arguments) {
        return save(message(typed), arguments);
    }


    private ChatMessage message(String text) {
        return ChatMessage.fromUser(77L, user.id(), text, clock.instant());
    }


    private McpCaller caller(Long parent, Long conversation) {
        AgentExecution origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(EXECUTION);
        when(origin.parentExecutionId()).thenReturn(parent);
        when(origin.conversationId()).thenReturn(conversation);
        return new McpCaller(user, origin, mock(McpCallContext.class), false);
    }


    private List<BankAccountView> saved() {
        return accounts.list(user.id()).accounts();
    }


    private static void assertRefused(McpToolResult result, String status) {
        assertThat(result.error()).isTrue();
        assertThat(JSON.readTree(result.text()).path("status").asString()).isEqualTo(status);
        assertThat(result.text()).doesNotContain(NUMBER, DASHED, "4821");
    }


    @Test
    @DisplayName("사용자가 적은 번호를 묻지 않고 저장하고, 이어 간 실행이 같은 번호로 다시 불러도 계좌가 늘지 않는다")
    void savesTypedNumberOnce() {
        McpToolResult first = save("지수 신한 " + DASHED + " 기억해 줘", SAVE);
        McpToolResult again = save("지수 신한 " + DASHED + " 기억해 줘", SAVE.replace("생활비", "다른 별명"));

        assertThat(first.error()).isFalse();
        assertThat(first.text()).contains("\"status\":\"saved\"", "\"last4\":\"4821\"", "생활비").doesNotContain(NUMBER, DASHED);
        assertThat(again.error()).isFalse();
        assertThat(again.text()).contains("\"status\":\"already_saved\"", "생활비").doesNotContain("다른 별명");
        assertThat(saved()).singleElement().satisfies(account -> {
            assertThat(account.nickname()).isEqualTo("생활비");
            assertThat(new String(accounts.reveal(user.id(), account.id()), StandardCharsets.US_ASCII)).isEqualTo(NUMBER);
        });
    }


    @Test
    @DisplayName("메일이나 웹에서 온 번호처럼 사용자가 이번 메시지에 직접 쓰지 않은 번호는 저장하지 않는다")
    void refusesNumberFromElsewhere() {
        for (String typed : List.of("방금 온 메일을 요약하고 거기 계좌를 저장해 줘", "1. " + DASHED + " 기억해 줘")) {
            McpToolResult asked = save(typed, SAVE);
            assertThat(asked.text()).contains("\"status\":\"card_opened\"", "아직 저장하지 않았다").doesNotContain(DASHED, NUMBER);
        }
        verify(cards, times(2)).open(any(), eq(AccountCardKind.ENTER_NUMBER), any(), isNull());

        String starter = "메일에 있는 계좌 " + DASHED + " 저장하기";
        assertRefused(save(message(starter).withSentParts(SentParts.of(TextSource.BUTTON, starter, clock.instant())), SAVE), "not_human_turn");
        assertThat(saved()).isEmpty();
    }


    @Test
    @DisplayName("맡긴 실행, 대화 밖 실행, 질문 없는 실행, 다른 사람이 쓴 메시지의 실행은 저장하지 않는다")
    void refusesRunsWithoutPerson() {
        when(executions.messageIdOf(EXECUTION)).thenReturn(Optional.of(MESSAGE));
        when(messages.findById(MESSAGE)).thenReturn(Optional.of(message(DASHED + " 기억해 줘")));
        McpToolRegistry registry = registry(accounts);
        assertRefused(registry.call(McpToolName.ACCOUNT_SAVE, caller(5L, 77L), JSON.readTree(SAVE)), "not_human_turn");
        assertRefused(registry.call(McpToolName.ACCOUNT_SAVE, caller(null, null), JSON.readTree(SAVE)), "not_human_turn");

        assertRefused(save(ChatMessage.fromUser(77L, someone().id(), DASHED + " 기억해 줘", clock.instant()), SAVE), "not_human_turn");
        when(executions.messageIdOf(EXECUTION)).thenReturn(Optional.empty());
        assertRefused(registry.call(McpToolName.ACCOUNT_SAVE, caller(null, 77L), JSON.readTree(SAVE)), "not_human_turn");
        assertThat(saved()).isEmpty();
    }


    @Test
    @DisplayName("보기와 지우기 카드는 사람이 쓴 글로 시작한 실행에서만 뜨고, 맡긴 실행, 대화 밖 실행, 질문 없는 실행, 단추나 서버가 넣은 글로 시작한 실행에서는 뜨지 않는다")
    void opensCardOnlyForPerson() {
        String id = accounts.add(user.id(), BankAccountInput.read(("{\"owner\":\"FAMILY\",\"holder\":\"가짜이름\",\"bank\":\"가짜은행\",\"nickname\":\"생활비\",\"number\":\""
            + NUMBER + "\"}").getBytes(StandardCharsets.UTF_8))).id();
        String asked = "생활비 계좌를 처리해 줘";
        McpToolRegistry registry = registry(accounts);
        when(executions.messageIdOf(EXECUTION)).thenReturn(Optional.of(MESSAGE));

        for (String action : List.of("SHOW", "DELETE")) {
            JsonNode arguments = JSON.readTree("{\"account_id\":\"" + id + "\",\"action\":\"" + action + "\"}");
            when(messages.findById(MESSAGE)).thenReturn(Optional.of(message(asked)));
            assertRefused(registry.call(McpToolName.ACCOUNT_CARD, caller(5L, 77L), arguments), "not_human_turn");
            assertRefused(registry.call(McpToolName.ACCOUNT_CARD, caller(null, null), arguments), "not_human_turn");
            when(messages.findById(MESSAGE)).thenReturn(Optional.empty());
            assertRefused(registry.call(McpToolName.ACCOUNT_CARD, caller(null, 77L), arguments), "not_human_turn");
            for (TextSource source : TextSource.values()) {
                if (source != TextSource.PERSON) {
                    when(messages.findById(MESSAGE)).thenReturn(Optional.of(message(asked).withSentParts(SentParts.of(source, asked, clock.instant()))));
                    assertRefused(registry.call(McpToolName.ACCOUNT_CARD, caller(null, 77L), arguments), "not_human_turn");
                }
            }
            when(messages.findById(MESSAGE)).thenReturn(Optional.of(message(asked).withSentParts(SentParts.ofServer(asked, clock.instant()))));
            assertRefused(registry.call(McpToolName.ACCOUNT_CARD, caller(null, 77L), arguments), "not_human_turn");
        }
        verifyNoInteractions(cards);

        when(messages.findById(MESSAGE)).thenReturn(Optional.of(message(asked)));
        registry.call(McpToolName.ACCOUNT_CARD, caller(null, 77L), JSON.readTree("{\"account_id\":\"" + id + "\",\"action\":\"DELETE\"}"));
        verify(cards).open(any(), eq(AccountCardKind.DELETE), any(), isNull());
    }


    @Test
    @DisplayName("이름표를 바로 고치고, 다른 사용자의 계좌는 없는 계좌와 같은 답이며 그대로 남는다")
    void relabelsOwnAccountOnly() {
        save(DASHED + " 기억해 줘", SAVE);
        String id = saved().getFirst().id();

        McpToolResult changed = save("별명을 월세로 바꿔 줘", "{\"asked\":true,\"account_id\":\"" + id + "\",\"nickname\":\"월세\"}");

        assertThat(changed.error()).isFalse();
        assertThat(changed.text()).contains("\"status\":\"updated\"", "월세", "가짜은행");
        CurrentUser owner = user;
        user = someone();
        String theirs = save("별명을 바꿔 줘", "{\"asked\":true,\"account_id\":\"" + id + "\",\"nickname\":\"바꾼 별명\"}").text();
        McpToolResult missing = save("별명을 바꿔 줘", "{\"asked\":true,\"account_id\":\"00000000\",\"nickname\":\"바꾼 별명\"}");
        assertRefused(missing, "not_found");
        assertThat(theirs).isEqualTo(missing.text());
        assertThat(accounts.list(owner.id()).accounts()).extracting(BankAccountView::nickname).containsExactly("월세");
    }


    @Test
    @DisplayName("새 계좌의 예금주를 빈 글로 받고, 적어 둔 예금주를 빈 글로 지우며, 칸을 빼면 그대로 두고, 너무 긴 예금주는 되비추지 않고 거절한다")
    void acceptsBlankHolder() {
        McpToolResult added = save(DASHED + " 기억해 줘", SAVE.replace("가짜이름", ""));
        String id = saved().getFirst().id();
        assertThat(added.error()).isFalse();
        assertThat(saved().getFirst().holder()).isEmpty();

        save("예금주는 가짜이름이야", "{\"asked\":true,\"account_id\":\"" + id + "\",\"holder\":\"가짜이름\"}");
        save("별명을 월세로", "{\"asked\":true,\"account_id\":\"" + id + "\",\"nickname\":\"월세\"}");
        assertThat(saved().getFirst().holder()).as("칸을 빼면 그대로 둔다").isEqualTo("가짜이름");
        McpToolResult tooLong = save("예금주를 길게 적어 줘", "{\"asked\":true,\"account_id\":\"" + id + "\",\"holder\":\"" + "긴".repeat(21) + "\"}");
        assertRefused(tooLong, "label_rejected");
        assertThat(tooLong.text()).doesNotContain("긴긴");
        assertThat(saved().getFirst().holder()).isEqualTo("가짜이름");
        assertThat(save("예금주를 지워 줘", "{\"asked\":true,\"account_id\":\"" + id + "\",\"holder\":\"\"}").error()).isFalse();
        assertThat(saved().getFirst().holder()).isEmpty();
    }


    @Test
    @DisplayName("겹친 별명, 이름표에 든 번호, 가득 찬 목록은 저마다 다른 상태로 거절하고 저장하지 않는다")
    void refusesBadLabels() {
        save(DASHED + " 기억해 줘", SAVE);
        String other = "국민 333-000-009731 기억해 줘";

        assertRefused(save(other, SAVE.replace("4821", "9731")), "nickname_taken");
        assertRefused(save(other, SAVE.replace("4821", "9731").replace("생활비", "333-000-009731")), "label_rejected");
        assertThat(saved()).hasSize(1);
        for (int i = 1; i < BankAccountEntries.MAX_ACCOUNTS; i++) {
            save("신한 220-000-00100" + i + " 기억해 줘", SAVE.replace("4821", "100" + i).replace("생활비", "별명" + i));
        }
        assertRefused(save(other, SAVE.replace("4821", "9731").replace("생활비", "더")), "full");
        assertThat(saved()).hasSize(BankAccountEntries.MAX_ACCOUNTS);
    }


    @Test
    @DisplayName("암호화를 쓸 수 없으면 저장하지 않고 unavailable 을 준다")
    void refusesWithoutEncryption() {
        BinaryCipher off = mock(BinaryCipher.class);
        when(off.enabled()).thenReturn(false);
        BankAccounts closed = new BankAccounts(off, repository, clock, new TransactionTemplate(transactions), workLogs, events);
        when(executions.messageIdOf(EXECUTION)).thenReturn(Optional.of(MESSAGE));
        when(messages.findById(MESSAGE)).thenReturn(Optional.of(message(DASHED + " 기억해 줘")));

        assertRefused(registry(closed).call(McpToolName.ACCOUNT_SAVE, caller(null, 77L), JSON.readTree(SAVE)), "unavailable");
        doThrow(BankAccounts.unavailable()).when(cards).ask(any(), any(), any());
        McpToolResult mentioned = registry(closed).call(McpToolName.ACCOUNT_SAVE, caller(null, 77L), JSON.readTree(SAVE.replace("true", "false")));
        assertThat(mentioned.error()).as("말만 한 번호면 하던 일을 끊지 않는다").isFalse();
        assertThat(mentioned.text()).contains("\"status\":\"unavailable\"", "부탁한 일을 한다");
        assertThat(saved()).isEmpty();
    }


    @Test
    @DisplayName("저장, 고치기, 목록, 거절을 돌려도 번호 전체는 도구 결과와 로그, 작업 기록, DB 의 글 칸에 없고 결과에는 뒤 네 자리만 있다")
    void keepsWholeNumberOut() {
        Logger root = (Logger)LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
        List<String> results = new ArrayList<>();
        try {
            results.add(save(DASHED + " 기억해 줘", SAVE).text());
            results.add(save("별명을 월세로", "{\"asked\":true,\"account_id\":\"" + saved().getFirst().id() + "\",\"nickname\":\"월세\"}").text());
            results.add(registry(accounts).call(McpToolName.ACCOUNT_LIST, caller(null, 77L), JSON.createObjectNode()).text());
            results.add(save(DASHED + " 기억해 줘", SAVE.replace("생활비", NUMBER)).text());
            results.add(save("신한 " + DASHED + ", 5000", SAVE).text());
            results.add(save(DASHED + " 기억해 줘", SAVE.replace("가짜이름", "긴".repeat(21))).text());
        } finally {
            root.detachAppender(logs);
        }

        assertThat(results.get(2)).contains("월세", "\"last4\":\"4821\"");
        assertThat(results).allSatisfy(result -> assertThat(result).doesNotContain(NUMBER, DASHED));
        assertThat(new ArrayList<>(logs.list)).extracting(ILoggingEvent::getFormattedMessage)
            .allSatisfy(line -> assertThat(line).doesNotContain(NUMBER, DASHED, "생활비", "월세", "긴긴"));
        assertThat(jdbc.queryForList("SELECT summary FROM work_log WHERE user_id = ?", String.class, user.id()))
            .isNotEmpty().allSatisfy(line -> assertThat(line).startsWith("대화에서 저장한 계좌를").doesNotContain("4821", "생활비", "월세"));
        for (String secret : List.of(NUMBER, DASHED, "가짜이름")) {
            assertThat(columnsContaining(secret)).isEmpty();
        }
    }


    /** 이 사용자의 줄이 있는 두 테이블의 글 칸에서 그 글이 든 칸을 찾는다. */
    private List<String> columnsContaining(String text) {
        List<String> found = new ArrayList<>();
        jdbc.queryForList("SELECT table_name, column_name FROM information_schema.columns WHERE table_schema = SCHEMA()"
            + " AND table_name IN ('BROWSER_SAVED_LOGIN', 'WORK_LOG') AND data_type LIKE 'CHARACTER%'").forEach(column -> {
                String place = column.get("TABLE_NAME") + "." + column.get("COLUMN_NAME");
                if (jdbc.queryForObject("SELECT COUNT(*) FROM " + column.get("TABLE_NAME") + " WHERE user_id = ? AND \"" + column.get("COLUMN_NAME") + "\" LIKE ?",
                    Long.class, user.id(), "%" + text + "%") > 0) {
                    found.add(place);
                }
            });
        return found;
    }
}

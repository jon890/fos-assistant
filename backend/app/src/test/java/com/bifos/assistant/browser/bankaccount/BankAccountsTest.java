package com.bifos.assistant.browser.bankaccount;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.browser.bankaccount.application.support.BankAccountWorkLogs;
import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountInput;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.presentation.BankAccountController;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import com.bifos.assistant.browser.login.domain.type.SavedLoginKind;
import com.bifos.assistant.browser.login.infra.repository.BrowserSavedLoginRepository;
import com.bifos.assistant.browser.simpleauth.application.SavedIdentities;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 저장한 계좌를 실제 DB 와 데이터 key 로 저장하고 API 로 다룬다. 이름과 번호는 모두 지어낸 것이다. */
@BackendIntegrationTest
class BankAccountsTest {

    private static final String PATH = "/api/v1/me/accounts";
    private static final String NUMBER = "110000004821";
    private static final String DASHED = "110-000-004821";
    private static final String OTHER_NUMBER = "33300000097315";

    @Autowired
    BankAccounts accounts;

    @Autowired
    BankAccountWorkLogs workLogs;

    @Autowired
    SavedLogins savedLogins;

    @Autowired
    SavedIdentities identities;

    @Autowired
    BrowserSavedLoginRepository repository;

    @Autowired
    BinaryCipher cipher;

    @Autowired
    Clock clock;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    AppUserRepository users;

    @Autowired
    ApplicationEventPublisher events;

    @Autowired
    JdbcTemplate jdbc;

    private Long owner;


    @BeforeEach
    void setUp() {
        owner = user();
        signIn(owner);
    }


    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }


    private Long user() {
        String email = "account-" + UUID.randomUUID() + "@example.com";
        return users.save(AppUser.of(email, email, 1L, UserRole.MEMBER)).id();
    }


    private static void signIn(Long userId) {
        CurrentUser user = new CurrentUser(userId, "someone@example.com", "someone", 1L, UserRole.MEMBER);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }


    private MockMvc mvc() {
        return MockMvcBuilders.standaloneSetup(new BankAccountController(accounts, new CurrentUserProvider())).setControllerAdvice(new GlobalExceptionHandler()).build();
    }


    private BankAccounts accounts(BinaryCipher withCipher, BankAccountWorkLogs withLogs) {
        return new BankAccounts(withCipher, repository, clock, new TransactionTemplate(transactions), withLogs, events);
    }


    private static String body(String nickname, String number) {
        return "{\"owner\":\"FAMILY\",\"holder\":\"가짜이름\",\"bank\":\"가짜은행\",\"nickname\":\"" + nickname + "\",\"number\":\"" + number + "\"}";
    }


    private static BankAccountInput input(String json) {
        return BankAccountInput.read(json.getBytes(StandardCharsets.UTF_8));
    }


    private BankAccountView add(String nickname, String number) {
        return accounts.add(owner, input(body(nickname, number)));
    }


    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body.getBytes(StandardCharsets.UTF_8));
    }


    private String number(String id) {
        return new String(accounts.reveal(owner, id), StandardCharsets.US_ASCII);
    }


    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT identity_sealed, content_key_id, history FROM browser_saved_login WHERE user_id = ? AND kind = 'BANK_ACCOUNT'", owner);
    }


    private List<String> summaries() {
        return jdbc.queryForList("SELECT summary FROM work_log WHERE user_id = ? ORDER BY id", String.class, owner);
    }


    private static void assertCode(ErrorCode code, Runnable work) {
        assertThatThrownBy(work::run).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }


    /** 모든 테이블의 글 칸에서 그 글이 든 칸을 찾는다. */
    private List<String> columnsContaining(String text) {
        List<String> found = new ArrayList<>();
        jdbc.queryForList("SELECT c.table_name, c.column_name FROM information_schema.columns c JOIN information_schema.tables t"
            + " ON t.table_schema = c.table_schema AND t.table_name = c.table_name"
            + " WHERE c.table_schema = SCHEMA() AND t.table_type = 'BASE TABLE' AND c.data_type LIKE 'CHARACTER%'").forEach(column -> {
                String table = column.get("TABLE_NAME").toString();
                String name = column.get("COLUMN_NAME").toString();
                if (jdbc.queryForObject("SELECT COUNT(*) FROM \"" + table + "\" WHERE \"" + name + "\" LIKE ?", Long.class, "%" + text + "%") > 0) {
                    found.add(table + "." + name);
                }
            });
        return found;
    }


    @Test
    @DisplayName("저장, 목록, 고치기, 보기, 지우기를 돌려도 번호는 보기 응답에만 있고 DB 의 모든 글 칸과 로그, 다른 응답, 오류에는 없다")
    void keepsNumberOutOfEverythingElse() throws Exception {
        Logger root = (Logger)LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
        List<String> bodies = new ArrayList<>();
        try {
            MockMvc mvc = mvc();
            bodies.add(mvc.perform(json(post(PATH), body("생활비", DASHED))).andExpect(status().isOk()).andExpect(jsonPath("$.last4").value("4821"))
                .andExpect(matchesContract("platform")).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
            String id = accounts.list(owner).accounts().getFirst().id();
            bodies.add(mvc.perform(get(PATH)).andExpect(status().isOk()).andExpect(jsonPath("$.accounts[0].owner").value("FAMILY"))
                .andExpect(jsonPath("$.accounts[0].nickname").value("생활비")).andExpect(matchesContract("platform"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
            mvc.perform(post(PATH + "/" + id + "/number")).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.number").value(NUMBER)).andExpect(matchesContract("platform"));
            bodies.add(mvc.perform(json(patch(PATH + "/" + id), "{\"number\":\"" + OTHER_NUMBER + "\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.last4").value("7315")).andExpect(jsonPath("$.nickname").value("생활비")).andExpect(matchesContract("platform"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
            bodies.add(mvc.perform(json(post(PATH), body("생 활비", NUMBER))).andExpect(status().isConflict())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));
            bodies.add(mvc.perform(json(post(PATH), body("카드", "1100000048211234"))).andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8));

            assertThat(columnsContaining("저장한 계좌번호를")).as("찾는 방법이 평문을 실제로 찾는다").isNotEmpty();
            for (String secret : List.of(NUMBER, DASHED, OTHER_NUMBER)) {
                assertThat(columnsContaining(secret)).isEmpty();
            }
            assertThat(columnsContaining("생활비")).as("이름표도 평문으로 두지 않는다").isEmpty();
            assertThat(row().get("IDENTITY_SEALED")).asString().isNotBlank();

            mvc.perform(delete(PATH + "/" + id)).andExpect(status().isNoContent());
            assertThat(accounts.list(owner).accounts()).isEmpty();
            assertThat(row().get("IDENTITY_SEALED")).isNull();
            assertThat(row().get("HISTORY")).asString().doesNotContain("v1");
        } finally {
            root.detachAppender(logs);
        }
        assertThat(bodies).allSatisfy(body -> assertThat(body).doesNotContain(NUMBER, DASHED, OTHER_NUMBER, "110000004"));
        assertThat(new ArrayList<>(logs.list)).extracting(ILoggingEvent::getFormattedMessage)
            .allSatisfy(line -> assertThat(line).doesNotContain(NUMBER, DASHED, OTHER_NUMBER, "1100000048211234"));
        assertThat(summaries()).isNotEmpty().allSatisfy(line -> assertThat(line).doesNotContain("4821", "7315", "생활비", "가짜은행", "가짜이름"));
    }


    @Test
    @DisplayName("다른 사용자의 계좌는 목록에 없고, 보기와 고치기, 지우기가 없는 계좌와 똑같이 답하며, 주인의 계좌는 그대로다")
    void hidesOtherUsersAccounts() throws Exception {
        String id = add("생활비", NUMBER).id();
        Long stranger = user();
        signIn(stranger);
        accounts.add(stranger, input(body("남의 것", OTHER_NUMBER)));
        MockMvc mvc = mvc();

        assertThat(accounts.list(stranger).accounts()).extracting(BankAccountView::nickname).containsExactly("남의 것");
        for (String target : List.of(id, "00000000")) {
            for (MockHttpServletRequestBuilder request : List.of(post(PATH + "/" + target + "/number"), json(patch(PATH + "/" + target), "{\"bank\":\"바꾼은행\"}"),
                delete(PATH + "/" + target))) {
                mvc.perform(request).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SAVED_ACCOUNT_NOT_FOUND"))
                    .andExpect(jsonPath("$.message").value("저장한 계좌를 찾지 못했어요. 화면을 다시 열어 주세요."));
            }
        }
        mvc.perform(delete(PATH)).andExpect(status().isNoContent());

        assertThat(accounts.list(stranger).accounts()).isEmpty();
        assertThat(accounts.list(owner).accounts()).singleElement().satisfies(account -> assertThat(account.bank()).isEqualTo("가짜은행"));
        assertThat(number(id)).isEqualTo(NUMBER);
    }


    @Test
    @DisplayName("온 칸만 고치고, 같은 계좌의 별명은 다시 적을 수 있으며, 빈 본문과 겹치는 별명은 아무것도 바꾸지 않는다")
    void editsGivenFieldsOnly() throws Exception {
        String id = add("생활비", NUMBER).id();
        add("지수 신한", OTHER_NUMBER);
        MockMvc mvc = mvc();

        mvc.perform(json(patch(PATH + "/" + id), "{\"nickname\":\"생활 비\",\"holder\":\"\",\"owner\":\"SELF\"}")).andExpect(status().isOk())
            .andExpect(jsonPath("$.nickname").value("생활 비")).andExpect(jsonPath("$.holder").value("")).andExpect(jsonPath("$.bank").value("가짜은행"));
        mvc.perform(json(patch(PATH + "/" + id), "{\"bank\":\"바꾼은행\",\"nickname\":\"지수신한\"}")).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("SAVED_ACCOUNT_NICKNAME_TAKEN"));
        mvc.perform(json(patch(PATH + "/" + id), "{}")).andExpect(status().isBadRequest());
        mvc.perform(json(post(PATH), "{\"owner\":\"SELF\",\"bank\":\"가짜은행\",\"nickname\":\"번호 없음\"}")).andExpect(status().isBadRequest());

        assertThat(accounts.list(owner).accounts()).extracting(BankAccountView::bank).containsOnly("가짜은행");
        assertThat(number(id)).isEqualTo(NUMBER);
    }


    @ParameterizedTest
    @ValueSource(strings = {"holder", "bank", "nickname"})
    @DisplayName("예금주, 은행, 별명의 어느 칸이든 계좌번호를 적으면 더하기와 고치기를 거절하고, 받은 값은 안내에 없으며, 날짜와 짧은 숫자는 그대로 저장한다")
    void rejectsNumberInLabels(String field) {
        String id = add("생활비", "7654321").id();
        for (String held : List.of("110-000-004821", "신한 110.000.004821", "１１０／０００／００４８２１", "110\u200b000\u3164004821", "٣٣٣٠٠٠٠٠٠", "월세 765-4321 통장")) {
            assertThatThrownBy(() -> accounts.edit(owner, id, input("{\"" + field + "\":\"" + held + "\"}"))).hasMessageContaining("목록에 그대로 보여서")
                .hasMessageNotContaining(held).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
            assertCode(ErrorCode.VALIDATION_FAILED, () -> accounts.add(owner, input(labeled(field, held, "7654321"))));
        }
        assertThat(accounts.list(owner).accounts()).extracting(BankAccountView::nickname).containsExactly("생활비");

        for (String fine : List.of("2026-12-27", "１호 통장 12345678")) {
            BankAccountView added = accounts.add(owner, input(labeled(field, fine, NUMBER)));
            assertThat(List.of(added.holder(), added.bank(), added.nickname())).as("저장하는 값은 바꾸지 않는다").contains(fine);
            accounts.delete(owner, added.id());
            accounts.edit(owner, id, input("{\"" + field + "\":\"" + fine + "\"}"));
        }
        assertCode(ErrorCode.VALIDATION_FAILED, () -> accounts.edit(owner, id, input("{\"number\":\"12345678\"}")));
        assertThat(number(id)).as("이름표에 있는 번호로는 바꾸지 못한다").isEqualTo("7654321");
    }


    private static String labeled(String field, String label, String number) {
        Map<String, String> labels = new HashMap<>(Map.of("holder", "가짜이름", "bank", "가짜은행", "nickname", "새 계좌"));
        labels.put(field, label);
        return "{\"owner\":\"SELF\",\"holder\":\"" + labels.get("holder") + "\",\"bank\":\"" + labels.get("bank") + "\",\"nickname\":\"" + labels.get("nickname")
            + "\",\"number\":\"" + number + "\"}";
    }


    @Test
    @DisplayName("저장이 두 번 이어서 다른 저장과 부딪치면 409 로 다시 해 달라고 알리고 아무것도 바꾸지 않는다")
    void reportsRepeatedConflict() throws Exception {
        String id = add("생활비", NUMBER).id();
        BinaryCipher racing = mock(BinaryCipher.class, delegatesTo(cipher));
        AtomicInteger seals = new AtomicInteger();
        doAnswer(call -> {
            seals.incrementAndGet();
            jdbc.update("UPDATE browser_saved_login SET version = version + 1 WHERE user_id = ?", owner);
            return cipher.sealBytes(call.getArgument(0), call.getArgument(1), call.getArgument(2));
        }).when(racing).sealBytes(any(), any(), any());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new BankAccountController(accounts(racing, workLogs), new CurrentUserProvider()))
            .setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(json(patch(PATH + "/" + id), "{\"bank\":\"바꾼은행\"}")).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("SAVED_ACCOUNT_CONFLICT"));

        assertThat(seals).as("한 번 더 하고 멈춘다").hasValue(4);
        assertThat(accounts.list(owner).accounts()).singleElement().satisfies(account -> assertThat(account.bank()).isEqualTo("가짜은행"));
    }


    @Test
    @DisplayName("모든 칸이 가장 긴 열 개까지 저장하고, 열한 번째는 하나를 지우라고 알린다")
    void storesTenLongestAccounts() {
        for (int i = 0; i < 10; i++) {
            String longest = "힣".repeat(20);
            accounts.add(owner, input("{\"owner\":\"FAMILY\",\"holder\":\"" + longest + "\",\"bank\":\"" + longest + "\",\"nickname\":\"" + "힣".repeat(19) + i
                + "\",\"number\":\"1234567890123" + i + "\"}"));
        }

        assertThat(row().get("IDENTITY_SEALED").toString().length()).isBetween(3000, 4096);
        assertThatThrownBy(() -> add("열한 번째", NUMBER)).hasMessageContaining("하나를 지운 뒤").isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.SAVED_ACCOUNT_LIMIT));
        assertThat(accounts.list(owner).accounts()).hasSize(10);
    }


    @Test
    @DisplayName("이모지로 채운 이름표 열 개도 암호문이 칸에 들어간다")
    void storesTenEmojiAccounts() {
        for (int i = 0; i < 10; i++) {
            String longest = "🏦".repeat(10);
            accounts.add(owner, input("{\"owner\":\"FAMILY\",\"holder\":\"" + longest + "\",\"bank\":\"" + longest + "\",\"nickname\":\"" + "🏦".repeat(9) + i
                + "\",\"number\":\"1234567890123" + i + "\"}"));
        }

        assertThat(accounts.list(owner).accounts()).hasSize(10).allSatisfy(account -> assertThat(account.bank()).isEqualTo("🏦".repeat(10)));
    }


    @Test
    @DisplayName("번호를 풀 때마다 값 없는 작업 기록을 남기고, 목록과 첫 저장, 없는 계좌는 번호를 풀지 않아 남기지 않는다")
    void logsEveryOpening() {
        String id = add("생활비", NUMBER).id();
        accounts.list(owner);
        assertCode(ErrorCode.SAVED_ACCOUNT_NOT_FOUND, () -> accounts.reveal(owner, "00000000"));
        assertThat(summaries()).isEmpty();

        number(id);
        accounts.edit(owner, id, input("{\"bank\":\"바꾼은행\"}"));

        assertThat(summaries()).containsExactly("저장한 계좌번호를 사용자에게 보이려고 꺼냈다", "내 프로필에서 저장한 계좌를 바꾸려고 꺼냈다");
        assertThat(jdbc.queryForList("SELECT kind, result, raw_sealed FROM work_log WHERE user_id = ?", owner)).allSatisfy(line -> {
            assertThat(line.get("KIND")).isEqualTo("SECRET");
            assertThat(line.get("RESULT")).isEqualTo("DONE");
            assertThat(line.get("RAW_SEALED")).isNull();
        });
    }


    @Test
    @DisplayName("작업 기록을 남기지 못하면 번호의 암호문을 푸는 호출 없이 보기와 고치기, 지우기를 거절하고, 저장한 계좌는 그대로다")
    void doesNotOpenWithoutWorkLog() {
        String id = add("생활비", NUMBER).id();
        BankAccountWorkLogs broken = mock(BankAccountWorkLogs.class);
        when(broken.revealing(any())).thenThrow(new IllegalStateException("db"));
        when(broken.editing(any())).thenThrow(new IllegalStateException("db"));
        BinaryCipher watched = mock(BinaryCipher.class, delegatesTo(cipher));
        BankAccounts withoutLog = accounts(watched, broken);
        String numbers = SavedLogins.aad(repository.findByUserIdAndKindAndSite(owner, SavedLoginKind.BANK_ACCOUNT, BrowserSavedLogin.EVERY_SITE).orElseThrow(),
            "identity_sealed");

        assertCode(ErrorCode.SAVED_ACCOUNT_UNAVAILABLE, () -> withoutLog.reveal(owner, id));
        assertCode(ErrorCode.SAVED_ACCOUNT_UNAVAILABLE, () -> withoutLog.edit(owner, id, input("{\"bank\":\"바꾼은행\"}")));
        assertCode(ErrorCode.SAVED_ACCOUNT_UNAVAILABLE, () -> withoutLog.delete(owner, id));
        verify(watched, never()).openBytes(any(), any(), eq(numbers), any());
        accounts(watched, workLogs).reveal(owner, id);
        verify(watched).openBytes(any(), any(), eq(numbers), any());

        assertThat(accounts.list(owner).accounts()).singleElement().satisfies(account -> assertThat(account.bank()).isEqualTo("가짜은행"));
    }


    @Test
    @DisplayName("암호화를 쓸 수 없으면 줄을 만들지 않고 저장을 거절하며, 이미 저장한 계좌는 모두 지울 수 있다")
    void rejectsWithoutEncryption() {
        BankAccounts off = accounts(mock(BinaryCipher.class), workLogs);

        assertCode(ErrorCode.SAVED_ACCOUNT_UNAVAILABLE, () -> off.add(owner, input(body("생활비", NUMBER))));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM browser_saved_login WHERE user_id = ?", Long.class, owner)).isZero();
        assertThat(off.list(owner).available()).isFalse();

        add("생활비", NUMBER);
        assertThat(off.list(owner)).as("key 를 잠시 쓸 수 없을 때는 둘 다 거짓이라 지우기를 안내하지 않는다").satisfies(list -> {
            assertThat(list.available()).isFalse();
            assertThat(list.readable()).isFalse();
        });
        assertThat(accounts.list(owner).accounts()).hasSize(1);
        off.deleteAll(owner);
        assertThat(row().get("IDENTITY_SEALED")).isNull();
    }


    @Test
    @DisplayName("KEK 는 있는데 그 사용자의 데이터 key 만 풀리지 않으면 지우라고 안내하지 않고 쓸 수 없다고 알리며, key 를 되돌리면 계좌가 그대로 있다")
    void doesNotAdviseDeletingWhenKeyIsLocked() {
        String id = add("생활비", NUMBER).id();
        BinaryCipher locked = mock(BinaryCipher.class);
        when(locked.enabled()).thenReturn(true);
        when(locked.sealBytes(any(), any(), any())).thenThrow(new IllegalStateException("key encryption key is missing"));
        when(locked.openBytes(any(), any(), any(), any())).thenReturn(Optional.empty());
        BankAccounts withoutKey = accounts(locked, workLogs);

        assertThat(withoutKey.list(owner)).satisfies(list -> {
            assertThat(list.available()).isFalse();
            assertThat(list.readable()).isFalse();
        });
        assertCode(ErrorCode.SAVED_ACCOUNT_UNAVAILABLE, () -> withoutKey.reveal(owner, id));
        assertCode(ErrorCode.SAVED_ACCOUNT_UNAVAILABLE, () -> withoutKey.add(owner, input(body("새 계좌", OTHER_NUMBER))));
        assertCode(ErrorCode.SAVED_ACCOUNT_UNAVAILABLE, () -> withoutKey.delete(owner, id));

        assertThat(number(id)).isEqualTo(NUMBER);
    }


    @Test
    @DisplayName("저장한 값을 풀지 못하면 덮어쓰지 않고 거절하며, 모두 지운 뒤에는 다시 저장된다")
    void doesNotOverwriteUnreadable() {
        String id = add("생활비", NUMBER).id();
        jdbc.update("UPDATE browser_saved_login SET identity_sealed = 'v1.broken' WHERE user_id = ?", owner);

        assertCode(ErrorCode.SAVED_ACCOUNT_UNREADABLE, () -> add("새 계좌", OTHER_NUMBER));
        assertCode(ErrorCode.SAVED_ACCOUNT_UNREADABLE, () -> accounts.reveal(owner, id));
        assertThat(row().get("IDENTITY_SEALED")).isEqualTo("v1.broken");
        jdbc.update("UPDATE browser_saved_login SET history = '{}' WHERE user_id = ?", owner);
        assertThat(accounts.list(owner)).as("값만 깨졌으면 지우기를 안내한다").satisfies(list -> {
            assertThat(list.available()).isTrue();
            assertThat(list.readable()).isFalse();
        });
        assertCode(ErrorCode.SAVED_ACCOUNT_UNREADABLE, () -> accounts.delete(owner, id));

        accounts.deleteAll(owner);
        assertThat(number(add("새 계좌", OTHER_NUMBER).id())).isEqualTo(OTHER_NUMBER);
    }


    @Test
    @DisplayName("저장한 로그인의 주기 정리는 계좌 줄을 지우거나 바꾸지 않고, 로그인 목록과 본인 정보에 계좌가 섞이지 않는다")
    void survivesSavedLoginSweep() {
        String id = add("생활비", NUMBER).id();
        Map<String, Object> before = row();
        savedLogins.sweep();
        assertThat(row()).isEqualTo(before);
        assertThat(number(id)).isEqualTo(NUMBER);
        assertThat(savedLogins.list(owner)).satisfies(list -> {
            assertThat(list.items()).isEmpty();
            assertThat(list.deleted()).isEmpty();
        });
        assertThat(identities.view(owner).saved()).isEmpty();

        identities.delete(owner);
        assertThat(accounts.list(owner).accounts()).hasSize(1);
        accounts.deleteAll(owner);
        savedLogins.sweep();
        assertThat(row().get("IDENTITY_SEALED")).as("값이 없는 계좌 줄도 정리가 지우지 않는다").isNull();
    }


    @Test
    @DisplayName("저장하지 않기로 한 번호는 최근 스무 개의 뒤 네 자리만 암호화해 기억하고, 이름표만 고치거나 다른 번호를 저장해도 남는다")
    void remembersRecentDeclined() {
        for (int i = 0; i < 21; i++) {
            accounts.decline(owner, "10" + (10 + i));
        }
        accounts.decline(owner, "1011");
        accounts.decline(owner, "2222");

        assertThat(accounts.wasDeclined(owner, "1010")).isFalse();
        assertThat(accounts.wasDeclined(owner, "1012")).isFalse();
        assertThat(accounts.wasDeclined(owner, "1011")).as("다시 거절한 번호는 최근 것이다").isTrue();
        assertThat(accounts.wasDeclined(owner, "2222")).isTrue();
        assertThat(String.valueOf(row().get("HISTORY"))).doesNotContain("2222", "1011");
        assertThat(accounts.list(owner).accounts()).isEmpty();

        String id = add("생활비", NUMBER).id();
        accounts.edit(owner, id, BankAccountInput.read("{\"nickname\":\"월세\"}".getBytes(StandardCharsets.UTF_8)));
        assertThat(accounts.wasDeclined(owner, "2222")).isTrue();
        assertThat(number(id)).isEqualTo(NUMBER);
        accounts.decline(owner, "3333");
        assertThat(number(id)).as("계좌가 있는 줄에 적어도 계좌는 그대로다").isEqualTo(NUMBER);
        assertThat(accounts.list(owner).accounts()).hasSize(1);
    }


    @Test
    @DisplayName("두 요청이 함께 저장해도 계좌를 잃지 않는다. 첫 저장끼리와 이미 있는 줄에서 모두 그렇다")
    void keepsBothConcurrentAdds() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            for (int round = 0; round < 3; round++) {
                CountDownLatch start = new CountDownLatch(1);
                List<Future<BankAccountView>> added = new ArrayList<>();
                for (String side : List.of("가", "나")) {
                    String nickname = side + round;
                    added.add(pool.submit(() -> {
                        start.await();
                        return add(nickname, NUMBER);
                    }));
                }
                start.countDown();
                for (Future<BankAccountView> each : added) {
                    each.get();
                }
            }
        }

        assertThat(accounts.list(owner).accounts()).extracting(BankAccountView::nickname).containsExactlyInAnyOrder("가0", "나0", "가1", "나1", "가2", "나2");
        assertThat(accounts.list(owner).accounts()).extracting(BankAccountView::id).doesNotHaveDuplicates();
    }
}

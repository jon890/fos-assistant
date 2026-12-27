package com.bifos.assistant.connector.accountcard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountInput;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.service.BankAccounts;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.connector.accountcard.application.dto.AccountCardView;
import com.bifos.assistant.connector.accountcard.application.service.AccountCardAnswers;
import com.bifos.assistant.connector.accountcard.application.service.AccountCardSweep;
import com.bifos.assistant.connector.accountcard.domain.type.AccountCardState;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.account.application.dto.AccountCardKind;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.json.JsonMapper;

/** 말만 한 번호를 저장할지 묻는 카드를 실제 도구, DB, 데이터 key 로 확인한다. 이름과 번호는 모두 지어낸 것이다. */
@BackendIntegrationTest
class AccountCardAsksTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-20T00:00:00Z");
    private static final String NUMBER = "110000004821";
    private static final String DASHED = "110-000-004821";
    private static final String SAID = "환불은 " + DASHED + " 로 받을게. 신청서 찾아 줘";
    private static final String SAME_TAIL = "333-000-004821";

    @Autowired
    McpToolRegistry tools;

    @Autowired
    AccountCardAnswers answers;

    @Autowired
    AccountCardSweep sweep;

    @Autowired
    BankAccounts accounts;

    @Autowired
    SavedLogins savedLogins;

    @Autowired
    TurnCancellation turns;

    @Autowired
    DelegatedSubtaskRepository subtasks;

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

    private FinishedWorkFixture fixture;
    private Agent agent;
    private CurrentUser user;
    private Conversation room;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        user = fixture.user();
        agent = fixture.agent(user, "비서");
        room = fixture.room(user, agent, NOW);
    }


    private AgentExecution turn(String typed) {
        return run(fixture.said(room, user, typed, clock.instant()));
    }


    /** 그 질문에 답하는 도는 실행이다. */
    private AgentExecution run(ChatMessage question) {
        AgentExecution saved = fixture.root(user, agent, room, clock.instant(), null, ExecutionStatus.RUNNING);
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", question.id(), saved.id());
        return executions.findById(saved.id()).orElseThrow();
    }


    private void end(AgentExecution run, ExecutionStatus status) {
        jdbc.update("UPDATE agent_execution SET status = ?, finished_at = ? WHERE id = ?", status.name(), Timestamp.from(clock.instant()), run.id());
        fixture.answer(room, run, "답", clock.instant());
    }


    private McpToolResult call(AgentExecution run, boolean asked, String tail, String nickname) {
        return tools.call(McpToolName.ACCOUNT_SAVE, new McpCaller(user, run, mock(McpCallContext.class)), JSON.readTree("{\"asked\":" + asked + ",\"number_tail\":\"" + tail
            + "\",\"owner\":\"SELF\",\"holder\":\"가짜이름\",\"bank\":\"가짜은행\",\"nickname\":\"" + nickname + "\"}"));
    }


    /** 저장해 달라는 말 없이 번호만 말했을 때의 결과다. */
    private String mention(AgentExecution run) {
        McpToolResult result = call(run, false, "4821", "생활비");
        assertThat(result.error()).isFalse();
        return status(result);
    }


    private static String status(McpToolResult result) {
        return result.text().replaceAll("(?s).*\"status\":\"([a-z_]+)\".*", "$1");
    }


    /** 말만 한 번호를 묻는 카드가 보인 때다. */
    private AccountCardView asked() {
        AgentExecution run = turn(SAID);
        assertThat(mention(run)).isEqualTo("card_waiting");
        end(run, ExecutionStatus.SUCCEEDED);
        sweep.sweep();
        return cards().getLast();
    }


    private List<AccountCardView> cards() {
        return answers.list(user, room.id());
    }


    private List<BankAccountView> saved() {
        return accounts.list(user.id()).accounts();
    }


    private void add(String nickname, String number) {
        accounts.add(user.id(), BankAccountInput.read(("{\"owner\":\"SELF\",\"bank\":\"가짜은행\",\"nickname\":\"" + nickname + "\",\"number\":\"" + number + "\"}")
            .getBytes(StandardCharsets.UTF_8)));
    }


    private long count(String table, String condition) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE user_id = ? AND " + condition, Long.class, user.id());
    }


    private long waitingNumbers() {
        return count("connector_action", "args_json IS NOT NULL");
    }


    private static void assertCode(ErrorCode code, Runnable work) {
        assertThatThrownBy(work::run).isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(code));
    }


    @Test
    @DisplayName("일하는 동안에는 카드를 숨기고 알리지 않으며, 끝난 뒤 한 번만 보이고, 그때부터 만료를 세며, 사람이 눌러야 저장한다")
    void showsOnceAfterWork() {
        AgentExecution run = turn(SAID);
        assertThat(mention(run)).isEqualTo("card_waiting");
        assertThat(mention(run)).as("같은 실행이 다시 불러도 카드는 하나다").isEqualTo("card_waiting");
        clock.advance(Duration.ofHours(30));
        sweep.sweep();

        assertThat(cards()).isEmpty();
        assertThat(count("notification", "read_at IS NULL")).isZero();
        assertThat(waitingNumbers()).isEqualTo(1);
        UUID hidden = jdbc.queryForObject("SELECT public_id FROM connector_action WHERE user_id = ?", (row, n) -> row.getObject(1, UUID.class), user.id());
        assertCode(ErrorCode.CONNECTOR_ACTION_NOT_FOUND, () -> answers.confirm(user, room.id(), hidden, null));

        end(run, ExecutionStatus.SUCCEEDED);
        sweep.sweep();
        sweep.sweep();
        assertThat(cards()).singleElement().satisfies(card -> {
            assertThat(card.kind()).isEqualTo(AccountCardKind.ASK_SAVE);
            assertThat(card.state()).isEqualTo(AccountCardState.OPEN);
            assertThat(card.newLast4()).isEqualTo("4821");
            assertThat(card.last4()).isNull();
            assertThat(card.answerExecutionId()).isEqualTo(run.id());
            assertThat(card.expiresAt()).isAfter(clock.instant());
        });
        assertThat(count("notification", "read_at IS NULL")).isEqualTo(1);
        assertThat(saved()).isEmpty();

        UUID card = cards().getFirst().cardId();
        assertThat(new String(answers.number(user, room.id(), card), StandardCharsets.US_ASCII)).isEqualTo(NUMBER);
        assertThat(answers.confirm(user, room.id(), card, null).state()).isEqualTo(AccountCardState.DONE);
        assertThat(saved()).singleElement().satisfies(account -> {
            assertThat(account.nickname()).isEqualTo("생활비");
            assertThat(new String(accounts.reveal(user.id(), account.id()), StandardCharsets.US_ASCII)).isEqualTo(NUMBER);
        });
        assertThat(waitingNumbers()).isZero();
        assertCode(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, () -> answers.confirm(user, room.id(), card, null));
        assertThat(mention(turn(SAID))).isEqualTo("already_saved");
        assertThat(cards()).hasSize(1);
    }


    @Test
    @DisplayName("저장할지 묻는 카드에서 누구 것인지, 예금주, 은행, 별명을 고쳐 저장하고, 번호는 사용자가 말한 것 그대로다")
    void savesCorrectedLabels() {
        AccountCardView done = answers.confirm(user, room.id(), asked().cardId(),
            input("{\"owner\":\"FAMILY\",\"holder\":\"\",\"bank\":\"다른은행\",\"nickname\":\"여행\"}"));

        assertThat(done.state()).isEqualTo(AccountCardState.DONE);
        assertThat(saved()).singleElement().satisfies(account -> {
            assertThat(account.owner().name()).isEqualTo("FAMILY");
            assertThat(account.holder()).isEmpty();
            assertThat(account.bank()).isEqualTo("다른은행");
            assertThat(account.nickname()).isEqualTo("여행");
            assertThat(new String(accounts.reveal(user.id(), account.id()), StandardCharsets.US_ASCII)).isEqualTo(NUMBER);
        });
        assertThat(waitingNumbers()).isZero();
    }


    @Test
    @DisplayName("저장할지 묻는 카드에 번호를 보내면 거절하고, 별명이 겹치거나 이름표에 번호가 있어도 카드와 번호가 남아 고쳐 다시 저장할 수 있다")
    void keepsCardWhenLabelsRefused() {
        UUID card = asked().cardId();
        add("생활비", "333000009731");

        assertCode(ErrorCode.VALIDATION_FAILED, () -> answers.confirm(user, room.id(), card, input("{\"nickname\":\"여행\",\"number\":\"333000009999\"}")));
        assertCode(ErrorCode.SAVED_ACCOUNT_NICKNAME_TAKEN, () -> answers.confirm(user, room.id(), card, null));
        assertThatThrownBy(() -> answers.confirm(user, room.id(), card, input("{\"nickname\":\"" + DASHED + "\"}"))).isInstanceOf(ApiException.class)
            .hasMessageNotContaining(DASHED);
        assertThat(cards().getLast().state()).isEqualTo(AccountCardState.OPEN);
        assertThat(waitingNumbers()).isEqualTo(1);
        assertThat(saved()).hasSize(1);

        assertThat(answers.confirm(user, room.id(), card, input("{\"nickname\":\"여행\"}")).state()).isEqualTo(AccountCardState.DONE);
        assertThat(saved()).extracting(BankAccountView::nickname).containsExactlyInAnyOrder("생활비", "여행");
        assertThat(saved()).filteredOn(account -> account.nickname().equals("여행")).singleElement()
            .satisfies(account -> assertThat(account.bank()).as("보내지 않은 칸은 카드에 보인 값이다").isEqualTo("가짜은행"));
    }


    private static BankAccountInput input(String json) {
        return BankAccountInput.read(json.getBytes(StandardCharsets.UTF_8));
    }


    @Test
    @DisplayName("로그인 카드로 멈췄다 이어 간 일은 이어 간 실행까지 끝난 뒤 그 답 아래에 한 장만 보인다")
    void waitsForResumedLogin() {
        ChatMessage question = fixture.said(room, user, SAID, clock.instant());
        AgentExecution first = run(question);
        mention(first);
        UUID login = fixture.handoff(first, clock.instant(), null, null);
        end(first, ExecutionStatus.SUCCEEDED);
        sweep.sweep();
        assertThat(cards()).as("로그인 카드가 열려 있다").isEmpty();

        clock.advance(Duration.ofMinutes(3));
        jdbc.update("UPDATE connector_action SET handoff_closed_at = ?, handoff_outcome = 'DONE' WHERE public_id = ?", Timestamp.from(clock.instant()),
            FinishedWorkFixture.bytes(login));
        AgentExecution resumed = run(question);
        assertThat(mention(resumed)).isEqualTo("card_waiting");
        sweep.sweep();
        assertThat(cards()).as("이어 간 실행이 돈다").isEmpty();

        end(resumed, ExecutionStatus.SUCCEEDED);
        sweep.sweep();
        assertThat(cards()).singleElement().satisfies(card -> assertThat(card.answerExecutionId()).isEqualTo(resumed.id()));
    }


    @Test
    @DisplayName("맡긴 하위 작업이 실패해도 그 결과를 전한 뒤에는 카드를 보인다")
    void showsAfterFailedSubtask() {
        AgentExecution run = turn(SAID);
        mention(run);
        DelegatedSubtask line = subtasks.save(DelegatedSubtask.waiting(null, 0, "ask-" + UUID.randomUUID(), user.id(), room.id(), run.id(), null, agent.id(), "신청서 찾기",
            "신청서를 찾는다", List.of(), "fos-" + UUID.randomUUID(), null, clock.instant()));
        Timestamp now = Timestamp.from(clock.instant());
        jdbc.update("UPDATE delegated_subtask SET work_id = id, created_at = ?, status = 'RUNNING' WHERE id = ?", now, line.id());
        end(run, ExecutionStatus.SUCCEEDED);
        sweep.sweep();
        assertThat(cards()).as("하위 작업이 돈다").isEmpty();

        jdbc.update("UPDATE delegated_subtask SET status = 'FAILED', ended_at = ?, work_finished_at = ?, start_failure_pending = TRUE WHERE id = ?", now, now, line.id());
        sweep.sweep();
        assertThat(cards()).as("실패를 아직 전하지 않았다").isEmpty();

        AgentExecution told = fixture.root(user, agent, room, clock.instant(), clock.instant(), ExecutionStatus.SUCCEEDED);
        fixture.answer(room, told, "찾지 못했어요", clock.instant());
        jdbc.update("INSERT INTO result_delivery (conversation_id, status, attempt_count, updated_at, items_json, last_attempt_status, last_attempt_execution_id,"
            + " last_attempt_started_at, last_attempt_finished_at, work_id, created_at) VALUES (?, 'DELIVERED', 1, ?, '{\"version\":1,\"items\":[]}', 'SUCCEEDED', ?, ?, ?, ?, ?)",
            room.id(), now, told.id(), now, now, line.id(), now);
        sweep.sweep();
        assertThat(cards()).singleElement().satisfies(card -> assertThat(card.answerExecutionId()).isEqualTo(told.id()));
    }


    @Test
    @DisplayName("사용자가 멈춘 일은 turn 이 닫히자마자 정리를 기다리지 않고 카드를 보인다")
    void showsWhenStopped() throws InterruptedException {
        TurnHandle handle = turns.open(user.id(), room.id());
        AgentExecution run = turn(SAID);
        mention(run);
        jdbc.update("UPDATE agent_execution SET status = 'CANCELLED', finished_at = ? WHERE id = ?", Timestamp.from(clock.instant()), run.id());
        sweep.sweep();
        assertThat(cards()).as("turn 이 아직 열려 있다").isEmpty();

        turns.close(handle);

        for (int tries = 0; cards().isEmpty() && tries < 100; tries++) {
            Thread.sleep(50);
        }
        assertThat(cards()).singleElement().satisfies(card -> assertThat(card.answerExecutionId()).isEqualTo(run.id()));
    }


    @Test
    @DisplayName("서버가 다시 떠 turn 이 닫힌 신호가 없어도 끊긴 실행을 실패로 닫은 뒤 정리가 카드를 보인다")
    void showsAfterRestart() {
        AgentExecution run = turn(SAID);
        mention(run);
        sweep.sweep();
        assertThat(cards()).isEmpty();

        fixture.failWith(run, "INTERRUPTED");
        sweep.sweep();

        assertThat(cards()).singleElement().satisfies(card -> assertThat(card.state()).isEqualTo(AccountCardState.OPEN));
    }


    @Test
    @DisplayName("대화를 지웠으면 카드를 보이지 않고 봉인한 번호를 지운다")
    void dropsWithConversation() {
        AgentExecution run = turn(SAID);
        mention(run);
        end(run, ExecutionStatus.SUCCEEDED);
        fixture.delete(room, clock.instant());
        sweep.sweep();

        assertThat(waitingNumbers()).isZero();
        assertThat(count("notification", "read_at IS NULL")).isZero();
    }


    @ParameterizedTest
    @EnumSource(value = AccountCardState.class, names = {"CLOSED", "EXPIRED"})
    @DisplayName("닫거나 답 없이 만료하면 번호를 지우고 새 대화에서도 묻지 않으며, 저장해 달라고 하면 저장하고 목록에서 뺀다")
    void remembersDeclined(AccountCardState end) {
        AccountCardView card = asked();
        if (end == AccountCardState.CLOSED) {
            answers.close(user, room.id(), card.cardId());
        } else {
            clock.advance(Duration.ofDays(2));
            assertCode(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, () -> answers.confirm(user, room.id(), card.cardId(), null));
            sweep.sweep();
        }
        assertThat(cards()).singleElement().satisfies(shown -> assertThat(shown.state()).isEqualTo(end));
        assertThat(waitingNumbers()).isZero();
        assertThat(saved()).isEmpty();
        assertThat(jdbc.queryForObject("SELECT history FROM browser_saved_login WHERE user_id = ?", String.class, user.id())).contains("declined").doesNotContain("4821");
        savedLogins.sweep();
        accounts.deleteAll(user.id());

        room = fixture.room(user, agent, clock.instant());
        assertThat(mention(turn(SAID))).isEqualTo("declined_before");
        assertThat(waitingNumbers()).isZero();
        assertThat(cards()).isEmpty();

        assertThat(status(call(turn(DASHED + " 저장해 줘"), true, "4821", "생활비"))).isEqualTo("saved");
        assertThat(accounts.wasDeclined(user.id(), "4821")).isFalse();
        accounts.deleteAll(user.id());
        assertThat(mention(turn(SAID))).isEqualTo("card_waiting");
    }


    @Test
    @DisplayName("번호를 하나로 정하지 못했거나 이미 저장한 번호면 카드를 만들지 않고, 뒤 네 자리만 같은 다른 번호는 묻는다")
    void asksOnlyNewNumber() {
        assertThat(mention(turn("신한 " + DASHED + ", 5000"))).isEqualTo("no_number");
        assertThat(mention(turn("계좌로 환불받을게"))).isEqualTo("no_number");
        add("월세", NUMBER);
        assertThat(mention(turn(SAID))).isEqualTo("already_saved");
        assertThat(waitingNumbers()).isZero();

        assertThat(status(call(turn(SAME_TAIL + " 로 받을게"), false, "4821", "여행"))).isEqualTo("card_waiting");
        assertThat(waitingNumbers()).isEqualTo(1);
        assertThat(saved()).hasSize(1);
    }


    @Test
    @DisplayName("끝자리가 같은 계좌가 이미 있어도, 거절한 번호를 저장하면 목록에서 빼고 지운 뒤 다시 묻는다")
    void forgetsDeclinedWithSameTail() {
        add("여행", "333000004821");
        answers.close(user, room.id(), asked().cardId());
        assertThat(accounts.wasDeclined(user.id(), "4821")).isTrue();
        accounts.edit(user.id(), saved().getFirst().id(), BankAccountInput.read("{\"nickname\":\"월세\"}".getBytes(StandardCharsets.UTF_8)));
        assertThat(accounts.wasDeclined(user.id(), "4821")).as("이름표만 고쳤다").isTrue();

        call(turn(DASHED + " 저장해 줘"), true, "4821", "생활비");

        assertThat(accounts.wasDeclined(user.id(), "4821")).isFalse();
        accounts.delete(user.id(), saved().getLast().id());
        assertThat(mention(turn(SAID))).isEqualTo("card_waiting");
    }


    @Test
    @DisplayName("끝자리가 같은 계좌가 이미 있어도, 다른 계좌의 번호를 거절한 번호로 바꾸면 목록에서 뺀다")
    void forgetsDeclinedWhenNumberChanged() {
        add("여행", "333000004821");
        add("월세", "220000009731");
        answers.close(user, room.id(), asked().cardId());

        accounts.edit(user.id(), saved().getLast().id(), BankAccountInput.read(("{\"number\":\"" + NUMBER + "\"}").getBytes(StandardCharsets.UTF_8)));

        assertThat(accounts.wasDeclined(user.id(), "4821")).isFalse();
        assertThat(mention(turn(SAID))).isEqualTo("already_saved");
    }


    @Test
    @DisplayName("자리가 차서 묻지 못하면 실패로 알리지 않고 부탁한 일을 하라고 하며, 저장해 달라고 했으면 실패로 알린다")
    void keepsWorkingWhenFull() {
        for (int i = 0; i < 10; i++) {
            add("별명" + (char)('가' + i), "22000000100" + i);
        }
        AgentExecution run = turn(SAID);

        assertThat(mention(run)).isEqualTo("full");
        assertThat(call(run, false, "4821", "생활비").text()).contains("부탁한 일을 한다");
        assertThat(waitingNumbers()).isZero();
        assertThat(call(run, true, "4821", "생활비").error()).isTrue();
    }


    @Test
    @DisplayName("뒤 네 자리가 같은 두 번호는 저마다 묻고, 같은 번호는 다른 대화에서 말해도 한 장이다")
    void asksEachNumberOnce() {
        mention(turn(SAID));
        call(turn(SAME_TAIL + " 로 받을게"), false, "4821", "여행");
        assertThat(waitingNumbers()).isEqualTo(2);

        room = fixture.room(user, agent, NOW);
        assertThat(mention(turn(SAID))).isEqualTo("card_waiting");
        assertThat(waitingNumbers()).isEqualTo(2);
    }


    @Test
    @DisplayName("답하기 전에 설정 화면이나 대화에서 같은 번호를 저장하면 숨긴 카드와 보인 카드를 모두 없애고, 다른 번호를 저장하면 그대로 둔다")
    void dropsWhenSavedElsewhere() {
        AgentExecution run = turn(SAID);
        mention(run);
        add("여행", "333000004821");
        assertThat(waitingNumbers()).isEqualTo(1);
        assertThat(status(call(turn(DASHED + " 저장해 줘"), true, "4821", "생활비"))).isEqualTo("saved");
        assertThat(waitingNumbers()).isZero();
        accounts.deleteAll(user.id());

        AccountCardView shown = asked();
        add("생활비", NUMBER);
        assertThat(cards()).extracting(AccountCardView::kind).doesNotContain(AccountCardKind.ASK_SAVE);
        assertCode(ErrorCode.CONNECTOR_ACTION_NOT_PENDING, () -> answers.confirm(user, room.id(), shown.cardId(), null));
        assertThat(count("notification", "read_at IS NULL")).isZero();
        assertThat(saved()).hasSize(1);
        assertThat(accounts.wasDeclined(user.id(), "4821")).as("없앤 카드는 거절이 아니다").isFalse();
    }


    @Test
    @DisplayName("다른 사용자는 카드를 보거나 답하지 못하고, 거절도 그 사용자의 목록에만 남는다")
    void keepsToOwner() {
        AccountCardView card = asked();
        CurrentUser other = fixture.user();

        for (Runnable work : List.<Runnable>of(() -> answers.list(other, room.id()), () -> answers.confirm(other, room.id(), card.cardId(), null),
            () -> answers.close(other, room.id(), card.cardId()), () -> answers.number(other, room.id(), card.cardId()))) {
            assertThatThrownBy(work::run).isInstanceOf(ApiException.class);
        }
        assertThat(accounts.list(other.id()).accounts()).isEmpty();
        assertThat(cards().getFirst().state()).isEqualTo(AccountCardState.OPEN);
        answers.close(user, room.id(), card.cardId());
        assertThat(accounts.wasDeclined(user.id(), "4821")).isTrue();
        assertThat(accounts.wasDeclined(other.id(), "4821")).isFalse();
    }


    @Test
    @DisplayName("카드의 답과 설정 화면의 저장이 함께 와도 같은 계좌가 둘이 되지 않는다")
    void savesOnceTogether() throws Exception {
        for (int round = 0; round < 3; round++) {
            AccountCardView card = asked();
            Callable<Boolean> answer = () -> {
                try {
                    answers.confirm(user, room.id(), card.cardId(), null);
                    return true;
                } catch (ApiException ex) {
                    return false;
                }
            };
            Callable<Boolean> typed = () -> {
                AgentExecution run = turn(DASHED + " 저장해 줘");
                return !call(run, true, "4821", "월세").error();
            };
            try (var pool = Executors.newFixedThreadPool(2)) {
                var one = pool.submit(answer);
                var two = pool.submit(typed);
                assertThat(one.get() || two.get()).isTrue();
            }
            assertThat(saved()).hasSize(1);
            accounts.deleteAll(user.id());
        }
    }


    @Test
    @DisplayName("같은 메시지에서 도구를 함께 불러도 카드는 한 장이다")
    void asksOnceTogether() throws Exception {
        AgentExecution run = turn(SAID);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var one = pool.submit(() -> mention(run));
            var two = pool.submit(() -> mention(run));
            assertThat(List.of(one.get(), two.get())).containsOnly("card_waiting");
        }
        assertThat(waitingNumbers()).isEqualTo(1);
    }


    @Test
    @DisplayName("숨긴 때부터 닫을 때까지 번호는 사용자가 적은 메시지 밖의 어느 글 칸, 도구 결과, 카드, 로그, 오류에도 없다")
    void keepsWholeNumberOut() {
        Logger root = (Logger)LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
        List<String> seen = new ArrayList<>();
        try {
            AgentExecution run = turn(SAID);
            seen.add(call(run, false, "4821", "생활비").text());
            seen.add(call(run, false, "4821", DASHED).text());
            assertNumberOnlyInMessage();
            end(run, ExecutionStatus.SUCCEEDED);
            sweep.sweep();
            assertNumberOnlyInMessage();
            seen.add(cards().toString());
            UUID card = cards().getFirst().cardId();
            seen.add(answers.close(user, room.id(), card).toString());
            assertThatThrownBy(() -> answers.confirm(user, room.id(), card, null)).satisfies(ex -> seen.add(ex.toString()));
            seen.add(call(turn(SAID), false, "4821", "생활비").text());
        } finally {
            root.detachAppender(logs);
        }

        assertNumberOnlyInMessage();
        assertThat(seen).hasSize(6).allSatisfy(text -> assertThat(text).doesNotContain(NUMBER, DASHED));
        assertThat(new ArrayList<>(logs.list)).flatExtracting(event -> Stream.of(event.getFormattedMessage(), String.valueOf(event.getThrowableProxy())).toList())
            .allSatisfy(line -> assertThat(line).doesNotContain(NUMBER, DASHED, "가짜이름"));
        assertThat(jdbc.queryForList("SELECT summary FROM work_log WHERE user_id = ?", String.class, user.id())).allSatisfy(line -> assertThat(line).doesNotContain("4821"));
    }


    private void assertNumberOnlyInMessage() {
        List<String> found = jdbc.queryForList("SELECT c.table_name, c.column_name FROM information_schema.columns c JOIN information_schema.tables t"
            + " ON t.table_schema = c.table_schema AND t.table_name = c.table_name"
            + " WHERE c.table_schema = SCHEMA() AND t.table_type = 'BASE TABLE' AND c.data_type LIKE 'CHARACTER%'").stream()
            .filter(column -> !"CHAT_MESSAGE".equals(column.get("TABLE_NAME")))
            .filter(column -> Stream.of(NUMBER, DASHED).anyMatch(secret -> jdbc.queryForObject("SELECT COUNT(*) FROM \"" + column.get("TABLE_NAME") + "\" WHERE \""
                + column.get("COLUMN_NAME") + "\" LIKE ?", Long.class, "%" + secret + "%") > 0))
            .map(column -> column.get("TABLE_NAME") + "." + column.get("COLUMN_NAME")).toList();
        assertThat(found).isEmpty();
    }
}

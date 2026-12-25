package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunResult;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.orchestration.work.application.SkillDelegations;
import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import com.bifos.assistant.runtime.domain.TokenUsage;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.ScheduleInput;
import com.bifos.assistant.task.application.dto.TaskInput;
import com.bifos.assistant.task.domain.type.ConversationMode;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.taskcatalog.application.SuggestionCards;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * 되풀이한 부탁의 예약 제안(docs/features/proactive/repeat-schedule/spec.md 의 REQ1, REQ3, REQ4, REQ5, REQ10, REQ11)의 서버 규칙을 대역 Hermes 로
 * 돌린다. 같은 부탁인지와 예약할 일인지는 모델이 정해 여기서 보지 않는다. 기준 시각은 2026-11-02 월요일 09:00(서울)이고 모든 값은 합성이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
@OverrideProperties("assistant.task-catalog.suggestions.enabled=true")
@ExtendWith(OutputCaptureExtension.class)
class RepeatScheduleSuggestTest extends ProactiveTestSupport {

    private static final String TITLE = "매주 월요일 아침 8시에 할 일을 정리해 둘까요?";
    private static final String GOAL = "매주 월요일 아침 8시에 이번 주 할 일을 정리하는 예약 작업을 만들어 줘";
    private static final String OTHER = "연말정산 서류 정리해 드릴게요";

    @Autowired
    SuggestionCards cards;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    TaskService tasks;

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    ChatService chat;

    @Autowired
    SkillDelegations skills;

    private CurrentUser user;
    private Agent primary;
    private Long conversationId;


    @BeforeEach
    void prepareAsks() {
        when(connector.readToolGuard(anyString())).thenReturn(true);
        user = newUser();
        primary = primaries.make(user, newAgent(user));
        conversationId = conversation(user, primary);
        answers();
    }


    @Test
    @DisplayName("사람이 보내 답을 연 본인의 글만 부탁이다. 예약에서 나온 실행의 글과 출처가 빈 실행의 글, 답을 열지 않은 글, 다른 사용자의 글, 지운 대화와 30일 전 글은 빠지고 다시 받은 답은 한 번이다")
    void picksOnlyOwnAsks() throws Exception {
        Instant now = clock.instant();
        ask("이번 주 할 일 정리해 줘", now.minus(Duration.ofDays(14)));
        Long again = ask("월요일이니까\n할 일 정리 부탁해", now.minus(Duration.ofDays(7)));
        run(user, primary, conversationId, again, now.minus(Duration.ofDays(7)), false);
        ask("이번 주 일정이랑 할 일 좀 정리해 줘", now.minus(Duration.ofHours(1)));

        ask("30일이 지난 글", now.minus(Duration.ofDays(30)).minusSeconds(1));
        messages.save(ChatMessage.fromUser(conversationId, user.id(), "답을 열지 않은 글", now.minusSeconds(60)));
        run(user, primary, conversationId, say(conversationId, user, "예약 지시를 다시 시도한 글", now.minusSeconds(50)), now.minusSeconds(50), true);
        run(user, primary, conversationId, say(conversationId, user, "출처를 적기 전의 글", now.minusSeconds(40)), now.minusSeconds(40), null);
        Long deleted = conversation(user, primary);
        run(user, primary, deleted, say(deleted, user, "지운 대화의 글", now.minusSeconds(30)), now.minusSeconds(30), false);
        jdbc.update("UPDATE conversation SET deleted_at = ? WHERE id = ?", Timestamp.from(now), deleted);
        CurrentUser stranger = newUser();
        Agent theirs = primaries.make(stranger, newAgent(stranger));
        Long elsewhere = conversation(stranger, theirs);
        run(stranger, theirs, elsewhere, say(elsewhere, stranger, "다른 사용자의 글", now.minusSeconds(20)), now.minusSeconds(20), false);

        String input = open();

        assertThat(section(input, "지난 부탁").lines()).containsExactly(
            "a1 2026-11-02 월 08:00 이번 주 일정이랑 할 일 좀 정리해 줘",
            "a2 2026-10-26 월 09:00 월요일이니까 할 일 정리 부탁해",
            "a3 2026-10-19 월 09:00 이번 주 할 일 정리해 줘");
        assertThat(input).contains("반복 예약 작업\n없음", "쉬는 예약 제안\n없음");
        assertThat(stub().received().getLast().instructions()).contains("예약 카드를 하나까지");
    }


    @Test
    @DisplayName("예약 작업의 지시를 사용자가 다시 시도한 실행과 예약 작업이 / 스킬로 맡긴 실행은 질문 번호를 가져도 부탁으로 세지 않는다")
    void scheduledOriginsAreNotAsks() throws Exception {
        asks(3);
        newAgent(user);
        String retried = "예약 지시를 정리해 줘";
        String delegated = "/커리어 · proactive-check 이번 주 공고";
        stub().willAnswer(command -> HermesRunResult.of("run-failed", null, "failed", null, "model", "provider", TokenUsage.empty()));
        assertThatThrownBy(() -> chat.runScheduledTurn(user, conversationId, null, "예약 작업", retried, null, event -> {
        })).isInstanceOf(ApiException.class);
        stub().willAnswer(command -> answer("다시 쓴 답"));
        chat.retryQuestion(user, conversationId, event -> {
        });
        skills.runScheduled(user, conversationId, "예약 작업", delegated, null, false);
        awaitIdle();

        assertThat(linkedOrigins(retried)).as("다시 시도한 실행").containsExactly(true);
        assertThat(linkedOrigins(delegated)).as("/ 스킬로 맡긴 실행").containsExactly(true);
        answers();
        assertThat(section(open(), "지난 부탁").lines()).hasSize(3).allSatisfy(line -> assertThat(line).contains("부탁 "));
    }


    @Test
    @DisplayName("켜진 아침 브리핑은 반복 예약 작업 구역에 나오고, 끄면 나오지 않는다")
    void showsActiveBriefing() throws Exception {
        asks(3);
        briefings.update(user, true, "07:30");
        assertThat(section(open(), "반복 예약 작업")).isEqualTo("- 아침 브리핑 (cron 30 7 * * *)");

        briefings.update(user, false, "07:30");
        nextDay();
        assertThat(open()).contains("반복 예약 작업\n없음");
    }


    @Test
    @DisplayName("부탁이 두 개면 지난 부탁은 있고 예약 카드의 두 구역과 지시만 없다. 하나 더 하면 다음 날 생긴다")
    void needsThreeAsks() throws Exception {
        asks(2);

        String input = open();
        assertThat(section(input, "지난 부탁").lines()).hasSize(2);
        assertThat(input).doesNotContain("반복 예약 작업", "쉬는 예약 제안");
        assertThat(stub().received().getLast().instructions()).doesNotContain("예약 카드를 하나까지");

        ask("할 일 정리해 줘", clock.instant());
        nextDay();
        assertThat(open()).contains("지난 부탁", "반복 예약 작업", "쉬는 예약 제안");
    }


    @Test
    @DisplayName("반복 예약 작업 구역에는 켜진 것과 멈춘 것이 나오고 한 번 도는 예약은 없다. 작업이 상한에 닿으면 예약 카드의 두 구역만 없고 지난 부탁은 남는다")
    void showsRepeatingTasksUntilLimit() throws Exception {
        asks(3);
        schedule("아침 날씨", new ScheduleInput(TriggerType.CRON, "0 7 * * *", null, null));
        UUID paused = schedule("주간 정리", new ScheduleInput(TriggerType.CRON, "0 8 * * 1", null, null));
        tasks.pause(user, paused);
        schedule("한 번 알림", new ScheduleInput(TriggerType.ONCE, null, LocalDateTime.parse("2026-12-01T09:00:00"), null));

        assertThat(section(open(), "반복 예약 작업").lines()).containsExactlyInAnyOrder("- 아침 날씨 (cron 0 7 * * *)", "- 주간 정리 (cron 0 8 * * 1, 멈춤)");

        for (int i = 3; i < 10; i++) {
            schedule("작업 " + i, new ScheduleInput(TriggerType.CRON, "0 9 * * 1", null, null));
        }
        nextDay();
        String full = open();
        assertThat(full).doesNotContain("반복 예약 작업", "쉬는 예약 제안");
        assertThat(section(full, "지난 부탁").lines()).hasSize(3);
    }


    @Test
    @DisplayName("서로 다른 부탁 셋을 댄 예약 카드만 남는다. 없는 번호와 같은 번호는 세지 않고, 둘째 예약 카드와 틀린 카드만 빠지며 다른 제안은 그대로다")
    void keepsOneValidRepeatCard(CapturedOutput output) throws Exception {
        List<Long> asked = asks(4);
        answers(repeat("없는 번호 카드", "a1", "a2", "a99"), repeat("같은 번호 카드", "a1", "a1", "a2"), repeat(TITLE, "a3", "a1", "a2", "a1"),
            repeat("둘째 예약 카드", "a1", "a2", "a4"), other());

        open();

        List<SuggestedCard> shown = cards.state(user).cards();
        assertThat(shown).extracting(SuggestedCard::title).containsExactly(TITLE, OTHER);
        SuggestedCard card = shown.getFirst();
        assertThat(card.asks()).as("오래된 부탁부터 메시지 번호로 남는다").containsExactly(asked.get(1), asked.get(2), asked.get(3));
        assertThat(card.basis()).isEqualTo("repeat:" + asked.get(1));
        assertThat(output.getAll().lines().filter(line -> line.contains("비서 제안을 받았다")).toList().getLast())
            .contains("ASKS", "REPEAT_EXTRA").doesNotContain("할 일", TITLE);
    }


    @Test
    @DisplayName("누르기 전에는 예약 작업이 늘지 않고, 시작하면 예약을 부탁하는 글을 돌려준다. 시작한 카드의 부탁을 다시 댄 카드는 버리고 쉬는 제안에는 넣지 않는다")
    void startReturnsScheduleRequest() throws Exception {
        asks(3);
        answers(repeat(TITLE, "a1", "a2", "a3"));
        open();
        assertThat(tasks.list(user)).as("카드만으로는 예약하지 않는다").isEmpty();

        assertThat(cards.start(user, cards.state(user).cards().getFirst().id()).goal()).isEqualTo(GOAL);
        assertThat(tasks.list(user)).as("예약은 글을 받은 비서가 만든다").isEmpty();

        ask("또 정리해 줘", clock.instant());
        ask("다시 정리해 줘", clock.instant());
        nextDay();
        answers(repeat(TITLE, "a1", "a2", "a3"));
        assertThat(open()).contains("쉬는 예약 제안\n없음");
        assertThat(cards.state(user).cards()).isEmpty();
    }


    @Test
    @DisplayName("숨겼다 되돌린 카드의 부탁은 다음 날 다시 받고, 숨긴 카드의 부탁은 하나만 겹쳐도 버린다. 예약 카드는 지난 제안 구역에 넣지 않는다")
    void hiddenCardBlocksOverlap(CapturedOutput output) throws Exception {
        asks(3);
        answers(repeat(TITLE, "a1", "a2", "a3"));
        open();
        String id = cards.state(user).cards().getFirst().id();
        cards.hide(user, id, "req-1");
        cards.restore(user, id);

        nextDay();
        assertThat(open()).contains("쉬는 예약 제안\n없음").doesNotContain(TITLE);
        assertThat(cards.state(user).cards()).extracting(SuggestedCard::id).containsExactly(id);
        cards.hide(user, id, "req-2");

        ask("또 정리해 줘", clock.instant());
        ask("다시 정리해 줘", clock.instant());
        nextDay();
        String input = open();
        assertThat(section(input, "쉬는 예약 제안")).isEqualTo("- " + TITLE + " (2026-12-03 까지)");
        assertThat(input.split(Pattern.quote(TITLE), -1)).as("쉬는 구역에만 한 번 나온다").hasSize(2);
        assertThat(cards.state(user).cards()).isEmpty();
        assertThat(output.getAll()).contains("ASKS_CLOSED");
    }


    @Test
    @DisplayName("빼 달라고 한 예약 카드는 쉬지 않고 지난 제안에 번호 없이 나오며, 다음 날 같은 부탁을 댄 카드를 다시 받는다")
    void excludedRepeatCardIsNotBlocked() throws Exception {
        asks(3);
        answers(repeat(TITLE, "a1", "a2", "a3"));
        open();
        String id = cards.state(user).cards().getFirst().id();
        LocalDate excluded = LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul"));
        cards.exclude(user, id);
        assertThat(cards.state(user).cards()).isEmpty();

        nextDay();
        String input = open();
        assertThat(input).contains("쉬는 예약 제안\n없음");
        assertThat(section(input, "지난 제안")).isEqualTo("- " + TITLE + " (근거 지난 부탁, 사용자가 " + excluded + "에 빼 달라고 말함)");
        assertThat(cards.state(user).cards()).extracting(SuggestedCard::id).containsExactly(id);
    }


    @Test
    @DisplayName("카드가 나온 다음 날 새벽 직전에 숨겨도 30일이 되기 직전까지 쉬고, 30일이 되면 쉬지 않으며 새 부탁의 카드를 다른 번호로 받는다")
    void restsThirtyDaysFromHiding() throws Exception {
        asks(3);
        answers(repeat(TITLE, "a1", "a2", "a3"));
        open();
        String id = cards.state(user).cards().getFirst().id();
        Instant hidden = Instant.parse("2026-11-02T18:59:00Z");
        clock.set(hidden);
        cards.hide(user, id, "req-1");
        for (int i = 1; i <= 3; i++) {
            ask("숨긴 뒤의 부탁 " + i, hidden.plus(Duration.ofDays(7L * i)));
        }

        answers();
        clock.set(hidden.plus(Duration.ofDays(30)).minusSeconds(1));
        assertThat(section(open(), "쉬는 예약 제안")).isEqualTo("- " + TITLE + " (2026-12-03 까지)");

        answers(repeat(TITLE, "a1", "a2", "a3"));
        clock.set(hidden.plus(Duration.ofDays(30)).plusSeconds(60));
        assertThat(open()).contains("쉬는 예약 제안\n없음");
        assertThat(cards.state(user).cards()).singleElement().satisfies(card -> assertThat(card.id()).isNotEqualTo(id));
    }


    @Test
    @DisplayName("지난 제안의 카드를 풀지 못한 날에는 지난 제안이 읽지 못함이고 예약 카드의 두 구역이 함께 빠지며, 지난 부탁과 다른 제안은 그대로 나온다. 로그에는 구역 이름과 사용자 번호만 남는다")
    void unreadablePastDropsOnlyRepeat(CapturedOutput output) throws Exception {
        asks(3);
        answers(repeat(TITLE, "a1", "a2", "a3"));
        open();
        jdbc.update("UPDATE proactive_check SET result_text = ? WHERE user_id = ?", "{\"version\":9,\"cards\":[]}", user.id());

        nextDay();
        answers(other(), repeat(TITLE, "a1", "a2", "a3"));
        assertThat(open()).contains("지난 제안\n읽지 못함", "a3 ").doesNotContain("반복 예약 작업", "쉬는 예약 제안");
        assertThat(cards.state(user).cards()).extracting(SuggestedCard::title).containsExactly(OTHER);
        assertThat(output.getAll().lines().filter(line -> line.contains("예약 제안의")).toList()).singleElement()
            .satisfies(line -> assertThat(line).contains("쉬는 예약 제안", "userId=" + user.id()).doesNotContain("부탁 1"));
    }


    /** 그날 제안 실행을 열고 모델에 준 입력을 돌려준다. */
    private String open() throws InterruptedException {
        int before = stub().received().size();
        cards.prepare(user);
        awaitIdle();
        assertThat(stub().received()).as("제안 실행을 하나 연다").hasSize(before + 1);
        return stub().received().getLast().input();
    }


    private void nextDay() {
        clock.set(clock.instant().plus(Duration.ofDays(1)));
    }


    /** 오래된 것부터 사흘 간격의 부탁이다. 메시지 번호를 그 순서로 돌려준다. */
    private List<Long> asks(int count) {
        return IntStream.rangeClosed(1, count)
            .mapToObj(i -> ask("부탁 " + i, clock.instant().minus(Duration.ofDays(3L * (count + 1 - i))))).toList();
    }


    /** 사람이 보내 답을 연 글이다. */
    private Long ask(String text, Instant at) {
        Long id = say(conversationId, user, text, at);
        run(user, primary, conversationId, id, at, false);
        return id;
    }


    private Long say(Long conversation, CurrentUser sender, String text, Instant at) {
        return messages.save(ChatMessage.fromUser(conversation, sender.id(), text, at)).id();
    }


    private AgentExecution run(CurrentUser owner, Agent agent, Long conversation, Long questionId, Instant at, Boolean fromUnattendedWork) {
        AgentExecution saved = executions.save(AgentExecution.builder().userId(owner.id()).agentId(agent.id()).conversationId(conversation)
            .profileName(agent.hermesProfile()).status(ExecutionStatus.SUCCEEDED).costMode(agent.costMode()).startedAt(at)
            .fromUnattendedWork(fromUnattendedWork).build());
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", questionId, saved.id());
        return saved;
    }


    /** 그 글을 질문으로 가진 실행마다 사람이 시작하지 않은 일에서 나왔다고 적혔는지다. */
    private List<Boolean> linkedOrigins(String text) {
        Long question = messages.findByConversationIdOrderByIdAsc(conversationId).stream()
            .filter(message -> text.equals(message.content())).findFirst().orElseThrow().id();
        return jdbc.queryForList("SELECT from_unattended_work FROM agent_execution WHERE question_message_id = ?", Boolean.class, question);
    }


    private Long conversation(CurrentUser owner, Agent agent) {
        return conversations.save(Conversation.startedBy(owner.id(), "가상 대화", agent.id(), clock.instant())).id();
    }


    private UUID schedule(String title, ScheduleInput schedule) {
        return tasks.create(user, new TaskInput(title, title + " 을 정리해 알린다", schedule, ConversationMode.NEW_PER_RUN, null, null, null)).task().publicId();
    }


    /** 입력에서 그 구역이 감싼 줄이다. */
    private static String section(String input, String title) {
        String body = input.substring(input.indexOf("\n\n" + title + "\n") + title.length() + 3);
        String wrapped = body.substring(body.indexOf("<external-data>\n") + "<external-data>\n".length());
        return wrapped.substring(0, wrapped.indexOf("</external-data>")).strip();
    }


    private void answers(String... shown) {
        String output = "<task-suggestions>{\"cards\": [" + String.join(",", shown) + "], \"skipped\": []}</task-suggestions>";
        stub().willAnswer(command -> answer(output));
    }


    private static String repeat(String title, String... asks) {
        return "{\"title\": \"" + title + "\", \"evidence\": \"최근 월요일마다 부탁하셨어요\", \"why\": \"매번 부탁하지 않아도 돼요\","
            + " \"offer\": \"예약 작업을 만들고 다음 시각을 알려 드릴게요\", \"goal\": \"" + GOAL + "\", \"steps\": [\"예약 작업 만들기\", \"다음 시각 알리기\"],"
            + " \"category\": \"life\", \"basis\": \"\", \"asks\": [\"" + String.join("\", \"", asks) + "\"], \"readIds\": [], \"readFrom\": \"지난 부탁\"}";
    }


    private static String other() {
        return "{\"title\": \"" + OTHER + "\", \"evidence\": \"마감이 다음 달이에요\", \"why\": \"서류를 모아야 해요\", \"offer\": \"목록을 정리할게요\","
            + " \"goal\": \"연말정산 서류를 정리해 줘\", \"steps\": [\"확인\", \"정리\"], \"category\": \"life\", \"basis\": \"knowledge:year-end-tax\"}";
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}

package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.tool.suggestion.application.dto.TaskSuggestionCheckArguments;
import com.bifos.assistant.mcp.tool.suggestion.application.service.McpTaskSuggestionCheckTool;
import com.bifos.assistant.orchestration.delegation.application.ChildExecutionRunner;
import com.bifos.assistant.proactive.check.application.dto.SuggestedCard;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.type.CheckSkippedReason;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.taskcatalog.application.SuggestionCards;
import com.bifos.assistant.taskcatalog.application.SuggestionMorningRunner;
import com.bifos.assistant.taskcatalog.application.dto.SuggestionStart;
import com.bifos.assistant.taskcatalog.application.dto.SuggestionsView;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 할 일 화면 추천 탭의 비서 제안(docs/features/agent/task-catalog/design.md 의 「제안의 하루와 상태(PR3)」, 「제안 실행(PR3)」, 「제안 결과 받기(PR3)」, 「숨기기와 시작
 * 기록(PR3)」, 「근거를 보이는 제안(PR5, PR6)」, 스펙 REQ9, REQ10, REQ11, REQ14, REQ15, REQ17, REQ20, REQ23)을 대역 Hermes 로 돌린다. 테스트 시각의 기준은 2026-11-02 09:00(서울)이다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
@OverrideProperties("assistant.task-catalog.suggestions.enabled=true")
@ExtendWith(OutputCaptureExtension.class)
class TaskSuggestRunTest extends ProactiveTestSupport {

    private static final String TAX = "연말정산 서류 정리해 드릴게요";
    private static final String CAR = "자동차 보험 갱신 비교해 드릴게요";
    private static final String INK = "프린터 잉크 다시 찾아 드릴게요";

    @Autowired
    DailyQuotaService quotas;

    @Autowired
    SuggestionCards cards;

    @Autowired
    SuggestionMorningRunner runner;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    RoomConversations rooms;

    @Autowired
    TextCipher cipher;

    @Autowired
    ChildExecutionRunner childRunner;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    McpTaskSuggestionCheckTool draftCheck;

    private CurrentUser user;
    private Agent primary;


    @BeforeEach
    void prepareSuggest() {
        when(connector.readToolGuard(anyString())).thenReturn(true);
        user = newUser();
        primary = primaries.make(user, newAgent(user));
    }


    @Test
    @DisplayName("주인의 하루 한도가 다했으면 비서 제안은 건너뛴 까닭만 남기고, 한도가 채워지면 같은 날에도 다시 연다")
    void leavesSkipWhenSharedQuotaIsExhausted() throws Exception {
        quotas.changeLimit(user.id(), 0L);

        cards.prepare(user);
        awaitIdle();

        assertThat(onlyRow().skippedReason()).isEqualTo(CheckSkippedReason.SHARED_QUOTA_EXHAUSTED);
        assertThat(cards.state(user)).isEqualTo(SuggestionsView.NONE);
        assertThat(stub().received()).isEmpty();

        quotas.changeLimit(user.id(), null);
        answers(suggestions());
        cards.prepare(user);
        awaitIdle();
        assertThat(suggestRows()).hasSize(2).last().satisfies(check -> assertThat(check.outcome()).isEqualTo(CheckOutcome.NOTHING_NEW));
    }


    @Test
    @DisplayName("준비 요청은 점검 자리에서 읽기 경계로 제안 실행을 열고, 카드는 봉인 칸에만 남는다. 대화, 알림, 할 일에 줄이 없고 다시 보내도 새로 열지 않는다")
    void prepareRunsReadOnlyAndSealsCards() throws Exception {
        answers(suggestions(card(TAX, "life", "knowledge:year-end-tax@2027-01-15"), card(CAR, "money", "mail:m-17")));

        assertThat(cards.state(user)).as("상태 읽기는 실행을 열지 않는다").isEqualTo(SuggestionsView.NONE);
        assertThat(suggestRows()).isEmpty();
        assertThat(cards.prepare(user).state()).isEqualTo(SuggestionsView.State.PREPARING);
        awaitIdle();

        SuggestionsView view = cards.state(user);
        assertThat(view.state()).isEqualTo(SuggestionsView.State.READY);
        assertThat(view.cards()).extracting(SuggestedCard::title).containsExactly(TAX, CAR);
        assertThat(view.cards()).allSatisfy(card -> assertThat(card.id()).matches("[0-9a-f]{32}"));
        ProactiveCheck check = onlyRow();
        assertThat(check.writesAllowed()).as("비서 제안은 읽기 경계다").isFalse();
        assertThat(check.status()).isEqualTo(CheckStatus.SUCCEEDED);
        assertThat(check.outcome()).isEqualTo(CheckOutcome.FINDINGS);
        assertThat(check.hasReport()).isFalse();
        assertThat(check.resultText()).isNotNull();
        if (check.resultKeyId() != null) {
            assertThat(check.resultText()).as("봉인한 칸에는 카드 글이 평문으로 없다").doesNotContain("연말정산");
        }
        assertThat(messages.findByConversationIdOrderByIdAsc(check.conversationId())).as("답, 보고, 무소식 줄이 없다").isEmpty();
        assertThat(rooms.find(user.id()).map(room -> messages.findByConversationIdOrderByIdAsc(room.id())).orElse(List.of())).isEmpty();
        assertThat(notificationCount(user)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM follow_up WHERE user_id = ?", Long.class, user.id())).isZero();
        HermesRunCommand sent = stub().received().getLast();
        assertThat(sent.instructions()).contains("맡길 일 제안 고르기", "<task-suggestions>", "금액, 계좌와 카드 번호");
        assertThat(sent.input()).contains("오늘: 2026-11-02 월요일", "life: 생활과 서류", "이미 맡긴 일: 진행 중인 일\n없음", "지난 부탁\n없음");

        assertThat(cards.prepare(user).state()).isEqualTo(SuggestionsView.State.READY);
        awaitIdle();
        assertThat(suggestRows()).as("결과를 낸 날은 다시 열지 않는다").hasSize(1);
    }


    @Test
    @DisplayName("블록이 없으면 끝남과 INVALID_RESULT 라 상태가 NONE 이고 준비 요청이 다시 연다. 빈 배열은 NOTHING_NEW 라 그날 다시 열지 않는다")
    void invalidThenEmpty() throws Exception {
        answers("고를 것을 찾지 못했다");
        cards.prepare(user);
        awaitIdle();

        ProactiveCheck invalid = onlyRow();
        assertThat(invalid.status()).isEqualTo(CheckStatus.SUCCEEDED);
        assertThat(invalid.outcome()).isEqualTo(CheckOutcome.INVALID_RESULT);
        assertThat(invalid.invalidReason()).isEqualTo(CheckInvalidReason.NO_BLOCK);
        assertThat(messages.findByConversationIdOrderByIdAsc(invalid.conversationId())).as("실패 알림 줄도 없다").isEmpty();
        assertThat(cards.state(user)).isEqualTo(SuggestionsView.NONE);

        answers(suggestions());
        assertThat(cards.prepare(user).state()).isEqualTo(SuggestionsView.State.PREPARING);
        awaitIdle();
        assertThat(suggestRows()).extracting(ProactiveCheck::outcome).containsExactly(CheckOutcome.INVALID_RESULT, CheckOutcome.NOTHING_NEW);
        assertThat(cards.state(user)).isEqualTo(SuggestionsView.NONE);

        assertThat(cards.prepare(user)).isEqualTo(SuggestionsView.NONE);
        awaitIdle();
        assertThat(suggestRows()).hasSize(2);
    }


    @Test
    @DisplayName("긴 제목, 긴 번호, 연락처가 든 초안은 칸과 까닭이 도구의 답으로 돌아오고, 같은 실행에서 고친 제안이 카드가 된다. 긴 번호가 든 카드는 나가지 않는다")
    void fixesDraftWithinRun(CapturedOutput output) throws Exception {
        String longTitle = card("가".repeat(41), "life", "knowledge:a");
        String number = card("주문 7654321 확인해 드릴게요", "money", "mail:m-1");
        String contact = card(CAR, "money", "mail:m-17").replace("알려 주면 정리할게요", "010-1234-5678 로 물어볼게요");
        AtomicReference<McpToolResult> drafted = new AtomicReference<>();
        AtomicReference<McpToolResult> fixed = new AtomicReference<>();
        answers(suggestions(card(TAX, "life", "knowledge:a"), card(CAR, "money", "mail:m-17"), number));
        stub().beforeAwait(() -> {
            drafted.set(checkDraft("[" + String.join(",", longTitle, number, contact) + "]"));
            fixed.set(checkDraft("[" + card(TAX, "life", "knowledge:a") + "," + card(CAR, "money", "mail:m-17") + "]"));
        });

        cards.prepare(user);
        awaitIdle();

        assertThat(drafted.get().error()).isFalse();
        JsonNode results = JsonMapper.builder().build().readTree(drafted.get().text()).path("cards");
        assertThat(results).hasSize(3).allSatisfy(result -> assertThat(result.path("accepted").asBoolean()).isFalse());
        assertThat(results.get(0).path("problems").toString()).contains("\"field\":\"title\"", "40자");
        assertThat(results.get(1).path("problems").toString()).contains("\"field\":\"title\"", "이어진 숫자").doesNotContain("7654321");
        assertThat(results.get(2).path("problems").toString()).contains("\"field\":\"offer\"", "전화번호").doesNotContain("1234");
        assertThat(fixed.get().text()).contains("\"accepted\":true").doesNotContain("\"accepted\":false");
        assertThat(suggestRows()).as("초안을 다시 보내도 실행은 하나다").hasSize(1);
        assertThat(onlyRow().outcome()).isEqualTo(CheckOutcome.FINDINGS);
        assertThat(cards.state(user).cards()).extracting(SuggestedCard::title).containsExactly(TAX, CAR);
        assertThat(output.getAll()).contains("dropped=SENSITIVE=2,TITLE=1", "kept=2 dropped=SENSITIVE=1").doesNotContain("7654321");
        assertThat(checkDraft("[]").error()).as("끝난 제안 실행은 초안을 받지 않는다").isTrue();
    }


    @Test
    @DisplayName("끝내 하나도 받지 못하면 새 소식 없음이 아니라 제안을 만들지 못한 까닭이 실행 기록에 남고, 카드와 알림은 없으며 그날 다시 열지 않는다")
    void recordsWhenEveryCardIsDropped() throws Exception {
        answers(suggestions(card("주문 7654321 확인해 드릴게요", "money", "mail:m-1")));
        cards.prepare(user);
        awaitIdle();

        ProactiveCheck dropped = onlyRow();
        assertThat(dropped.status()).isEqualTo(CheckStatus.SUCCEEDED);
        assertThat(dropped.outcome()).isEqualTo(CheckOutcome.INVALID_RESULT);
        assertThat(dropped.invalidReason()).isEqualTo(CheckInvalidReason.ALL_DROPPED);
        assertThat(dropped.resultText()).isNull();
        assertThat(messages.findByConversationIdOrderByIdAsc(dropped.conversationId())).isEmpty();
        assertThat(notificationCount(user)).isZero();

        assertThat(cards.prepare(user)).isEqualTo(SuggestionsView.NONE);
        assertThat(cards.open(user)).as("여는 자리도 그날 줄로 본다").isFalse();
        awaitIdle();
        assertThat(suggestRows()).hasSize(1);
    }


    @Test
    @DisplayName("이미 숨긴 제안만 다시 내면 받지 못한 것이 아니라 새 소식 없음이다")
    void closedCardsAreNothingNew() throws Exception {
        answers(suggestions(card(TAX, "life", "knowledge:a")));
        cards.prepare(user);
        awaitIdle();
        cards.hide(user, cards.state(user).cards().getFirst().id(), null);

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        cards.prepare(user);
        awaitIdle();

        assertThat(suggestRows()).extracting(ProactiveCheck::outcome).containsExactly(CheckOutcome.FINDINGS, CheckOutcome.NOTHING_NEW);
    }


    @Test
    @DisplayName("숨기면 빠지고 되돌리면 돌아온다. 시작하면 목표 글과 단계를 주고 빠지며, 다음 날 같은 근거는 다시 나오지 않는다. 사건 줄에는 근거 글이 없다")
    void hideRestoreAndStart() throws Exception {
        String twice = suggestions(card(TAX, "life", "knowledge:year-end-tax@2027-01-15"), card(CAR, "money", "mail:m-17"));
        answers(twice);
        cards.prepare(user);
        awaitIdle();
        List<SuggestedCard> shown = cards.state(user).cards();
        String tax = shown.get(0).id();
        String car = shown.get(1).id();

        cards.hide(user, tax, "req-1");
        cards.hide(user, tax, "req-1");
        assertThat(cards.state(user).cards()).extracting(SuggestedCard::id).containsExactly(car);
        cards.restore(user, tax);
        assertThat(cards.state(user).cards()).extracting(SuggestedCard::id).containsExactly(tax, car);
        SuggestionStart started = cards.start(user, car);
        assertThat(started.goal()).isEqualTo("메일로 온 안내를 보고 서류를 정리해 줘");
        assertThat(started.steps()).containsExactly("조건 정하기", "비교하기");
        assertThat(started.evidence()).isEqualTo("안내 메일의 마감이 이번 주예요");
        assertThat(cards.state(user).cards()).extracting(SuggestedCard::id).containsExactly(tax);
        assertThatThrownBy(() -> cards.start(user, "0".repeat(32)))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.TASK_SUGGESTION_NOT_FOUND));
        List<String> keys = jdbc.queryForList("SELECT subject_key FROM decision_feedback_event WHERE user_id = ?", String.class, user.id());
        assertThat(keys).hasSize(3).allSatisfy(key -> assertThat(key).startsWith("task_catalog_basis:").doesNotContain("year-end", "m-17"));

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        answers(twice);
        assertThat(cards.prepare(user).state()).isEqualTo(SuggestionsView.State.PREPARING);
        awaitIdle();
        assertThat(cards.state(user).cards()).as("시작한 근거는 받을 때 빠진다").extracting(SuggestedCard::id).containsExactly(tax);
        assertThat(stub().received().getLast().input()).contains("자동차 보험 갱신", "사용자가 시작함");
    }


    @Test
    @DisplayName("본 기록은 카드와 제안 하루마다 번호와 시각만 한 줄 남고, 다음 날 입력의 지난 제안이 보았지만 누르지 않음, 보지 않음, 사용자가 숨김을 나눈다")
    void seenCardsReachNextInput() throws Exception {
        String three = suggestions(card(TAX, "life", "knowledge:year-end-tax@2027-01-15"), card(CAR, "money", "mail:m-17"),
            card(INK, "shopping", "order:ink-1"));
        answers(three);
        cards.prepare(user);
        awaitIdle();
        List<String> ids = cards.state(user).cards().stream().map(SuggestedCard::id).toList();

        cards.seen(user, List.of(ids.get(0), ids.get(0), ids.get(2), "0".repeat(32)));
        clock.set(clock.instant().plus(Duration.ofHours(1)));
        cards.seen(user, List.of(ids.get(0)));
        cards.hide(user, ids.get(2), null);

        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT * FROM decision_feedback_event WHERE user_id = ? AND event_type = 'SHOWN' ORDER BY id", user.id());
        assertThat(rows).extracting(row -> row.get("subject_key"))
            .containsExactly("task_catalog_basis:" + ids.get(0), "task_catalog_basis:" + ids.get(2));
        assertThat(rows).allSatisfy(row -> {
            assertThat(row.get("event_key")).isEqualTo("task_catalog_shown:" + row.get("subject_key").toString().substring(19) + ":2026-11-02");
            assertThat(row.get("occurred_at")).isNotNull();
            assertThat(row.get("card_key")).isNull();
            assertThat(row.get("reason_code")).isNull();
            assertThat(row.get("subject_version")).isNull();
            assertThat(row.toString()).doesNotContain("연말정산", "프린터", "year-end", "ink-1", "메일");
        });
        assertThat(cards.state(user).cards()).as("본 카드는 그대로 보이고 숨김만 빠진다").extracting(SuggestedCard::id)
            .containsExactly(ids.get(0), ids.get(1));

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        answers(three);
        cards.prepare(user);
        awaitIdle();
        assertThat(stub().received().getLast().input()).contains(
            TAX + " (근거 knowledge:year-end-tax@2027-01-15, 보았지만 누르지 않음)",
            CAR + " (근거 mail:m-17, 보지 않음)",
            INK + " (근거 order:ink-1, 사용자가 숨김)");
        cards.seen(user, List.of(ids.get(0)));
        assertThat(shownCount(user)).as("다음 제안 하루에 보면 새 줄이다").isEqualTo(3);
    }


    @Test
    @DisplayName("빼 달라고 한 제안은 그날만 빠지고, 다음 날 지난 제안에 빼 달라고 말한 날과 함께 넘어가며 모델이 같은 근거를 다시 고르면 보인다. 그 뒤 숨기면 다음 날 막는다")
    void excludedCardComesBackWhenPickedAgain() throws Exception {
        String twice = suggestions(card(TAX, "life", "knowledge:year-end-tax@2027-01-15"), card(CAR, "money", "mail:m-17"));
        answers(twice);
        cards.prepare(user);
        awaitIdle();
        String tax = cards.state(user).cards().get(0).id();
        String car = cards.state(user).cards().get(1).id();

        LocalDate excluded = LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul"));
        cards.exclude(user, tax);
        cards.exclude(user, tax);
        cards.restore(user, tax);
        assertThat(cards.state(user).cards()).as("그날은 되돌리기로도 돌아오지 않는다").extracting(SuggestedCard::id).containsExactly(car);
        assertThat(jdbc.queryForList("SELECT reason_code FROM decision_feedback_event WHERE user_id = ?", String.class, user.id()))
            .as("다시 보내도 한 줄이다").containsExactly("TASK_CATALOG_EXCLUDE");

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        cards.prepare(user);
        awaitIdle();
        assertThat(stub().received().getLast().input()).contains(TAX + " (근거 knowledge:year-end-tax@2027-01-15, 사용자가 " + excluded + "에 빼 달라고 말함)");
        assertThat(cards.state(user).cards()).as("같은 근거의 카드가 남는다").extracting(SuggestedCard::id).containsExactly(tax, car);

        cards.exclude(user, tax);
        assertThat(cards.state(user).cards()).as("다시 나온 날에도 뺄 수 있다").extracting(SuggestedCard::id).containsExactly(car);

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        cards.prepare(user);
        awaitIdle();
        cards.hide(user, tax, null);
        clock.set(clock.instant().plus(Duration.ofDays(1)));
        cards.prepare(user);
        awaitIdle();
        assertThat(cards.state(user).cards()).as("숨긴 근거는 지금처럼 막는다").extracting(SuggestedCard::id).containsExactly(car);
    }


    @Test
    @DisplayName("숨겼다가 되돌린 제안은 본 기록이 없어도 다음 날 입력에서 보았지만 누르지 않음이다")
    void restoredCardCountsAsSeen() throws Exception {
        answers(suggestions(card(TAX, "life", "knowledge:year-end-tax@2027-01-15")));
        cards.prepare(user);
        awaitIdle();
        String id = cards.state(user).cards().getFirst().id();
        cards.hide(user, id, null);
        cards.restore(user, id);

        clock.set(clock.instant().plus(Duration.ofDays(1)));
        cards.prepare(user);
        awaitIdle();
        assertThat(stub().received().getLast().input()).contains(TAX + " (근거 knowledge:year-end-tax@2027-01-15, 보았지만 누르지 않음)");
    }


    @Test
    @DisplayName("봉인 칸을 풀면 버전 2 에 세 칸과 읽은 곳 기록이 있고, 로그 줄에는 카드 순번과 번호 꼴의 기록만 있으며 카드 글과 readFrom 과 글이 든 원소는 없다")
    void storesVersionTwoAndLogsOnlyNumbers(CapturedOutput output) throws Exception {
        String readCard = card(TAX, "life", "knowledge:year-end-tax@2027-01-15")
            .replace("\"readIds\": [\"memory:7\"]", "\"readIds\": [\"memory:7\", \"execution:41\", \"지식 문서 연말정산 준비\"]");
        answers("고른 제안이다.\n<task-suggestions>\n{\"cards\": [" + readCard + "," + card(CAR, "money", "mail:m-17")
            + "], \"skipped\": [\"execution:42\", \"로그인 필요한 쇼핑몰\"]}\n</task-suggestions>");
        cards.prepare(user);
        awaitIdle();

        ProactiveCheck check = onlyRow();
        JsonNode stored = JsonMapper.builder().build().readTree(plainResult(check));
        assertThat(stored.path("version").asInt()).isEqualTo(2);
        assertThat(stored.path("skipped").toString()).isEqualTo("[\"execution:42\",\"로그인 필요한 쇼핑몰\"]");
        JsonNode first = stored.path("cards").get(0);
        assertThat(first.path("evidence").asString()).isEqualTo("안내 메일의 마감이 이번 주예요");
        assertThat(first.path("why").asString()).isEqualTo("늦으면 다시 받아야 해요");
        assertThat(first.path("offer").asString()).isEqualTo("알려 주면 정리할게요");
        assertThat(first.path("description").asString()).isEqualTo("안내 메일의 마감이 이번 주예요. 늦으면 다시 받아야 해요. 알려 주면 정리할게요.");
        assertThat(first.path("readIds").toString()).isEqualTo("[\"memory:7\",\"execution:41\",\"지식 문서 연말정산 준비\"]");
        assertThat(first.path("readFrom").asString()).isEqualTo("메일함의 안내 메일");

        List<String> logged = output.getAll().lines().filter(line -> line.contains("비서 제안을 받았다") && line.contains("checkId=" + check.id() + " "))
            .toList();
        assertThat(logged).singleElement().satisfies(line -> {
            assertThat(line).contains("reads=0:[memory:7,execution:41,+1];1:[memory:7]", "skipped=[execution:42,+1]");
            assertThat(line).doesNotContain("연말정산", "자동차", "안내 메일", "메일함", "쇼핑몰");
        });
    }


    @Test
    @DisplayName("버전 1 로 저장한 줄을 읽으면 근거 칸 없이 지금처럼 보이고, 시작해도 근거 한 줄이 없다")
    void readsVersionOneRows() throws Exception {
        answers(suggestions(card(TAX, "life", "knowledge:year-end-tax@2027-01-15")));
        cards.prepare(user);
        awaitIdle();
        ProactiveCheck check = onlyRow();
        String id = cards.state(user).cards().getFirst().id();
        jdbc.update("UPDATE proactive_check SET result_text = ?, result_key_id = NULL WHERE id = ?",
            "{\"version\":1,\"cards\":[{\"id\":\"" + id + "\",\"title\":\"" + TAX + "\",\"description\":\"마감이 다가와 준비가 필요하다\","
                + "\"goal\":\"서류를 정리해 줘\",\"steps\":[\"확인\",\"정리\"],\"category\":\"life\",\"basis\":\"knowledge:year-end-tax@2027-01-15\"}]}",
            check.id());

        assertThat(cards.state(user).cards()).singleElement().satisfies(card -> {
            assertThat(card.description()).isEqualTo("마감이 다가와 준비가 필요하다");
            assertThat(card.evidence()).isNull();
            assertThat(card.readIds()).isEmpty();
        });
        assertThat(cards.start(user, id).evidence()).isNull();

        jdbc.update("UPDATE proactive_check SET result_text = ? WHERE id = ?", "{\"version\":9,\"cards\":[]}", check.id());
        assertThat(cards.state(user).cards()).as("모르는 버전은 빈 목록이다").isEmpty();
    }


    @Test
    @DisplayName("남의 제안 번호로 시작, 숨기기, 빼 달라고 하기, 되돌리기, 본 기록을 부르면 없는 번호와 같은 답이고 아무것도 바뀌지 않는다. 남의 탭에 내 카드가 없다")
    void othersCannotTouchSuggestions() throws Exception {
        answers(suggestions(card(TAX, "life", "knowledge:year-end-tax@2027-01-15")));
        cards.prepare(user);
        awaitIdle();
        String id = cards.state(user).cards().getFirst().id();
        CurrentUser stranger = newUser();
        primaries.make(stranger, newAgent(stranger));

        assertThat(cards.state(stranger)).isEqualTo(SuggestionsView.NONE);
        assertThatThrownBy(() -> cards.start(stranger, id))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.TASK_SUGGESTION_NOT_FOUND));
        cards.hide(stranger, id, null);
        cards.exclude(stranger, id);
        cards.restore(stranger, id);
        cards.seen(stranger, List.of(id));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM decision_feedback_event WHERE user_id IN (?, ?)", Long.class, user.id(), stranger.id()))
            .isZero();
        assertThat(cards.state(user).cards()).extracting(SuggestedCard::id).containsExactly(id);
    }


    @Test
    @DisplayName("04:00 작업은 04:00 전과 07:00 뒤에는 돌지 않고, 그날 줄이 없는 사용자만 한 명씩 연다. 평가 전용 사용자는 열지 않는다")
    void morningRunner() throws Exception {
        answers(suggestions(card(TAX, "life", "knowledge:year-end-tax@2027-01-15")));
        CurrentUser evaluation = newUser();
        primaries.make(evaluation, newAgent(evaluation));
        jdbc.update("UPDATE app_user SET evaluation = TRUE WHERE id = ?", evaluation.id());
        var candidates = users.findAllById(List.of(evaluation.id(), user.id()));
        // 04:00 작업은 어느 사용자든 제안 실행이 돌면 열지 않는다. 같은 DB 를 쓰는 다른 검사가 남긴 도는 줄을 멈춘 것으로 둔다
        jdbc.update("UPDATE proactive_check SET status = 'STOPPED' WHERE trigger_type = 'TASK_SUGGEST' AND status = 'RUNNING'");

        clock.set(Instant.parse("2026-11-02T18:59:00Z"));
        assertThat(runner.runFor(candidates)).as("서울 03:59").isFalse();
        clock.set(Instant.parse("2026-11-02T22:00:00Z"));
        assertThat(runner.runFor(candidates)).as("서울 07:00").isFalse();
        clock.set(Instant.parse("2026-11-02T19:01:00Z"));
        assertThat(runner.runFor(candidates)).as("서울 04:01").isTrue();
        awaitIdle();
        assertThat(runner.runFor(candidates)).as("그날 줄이 있는 사용자와 평가 전용 사용자만 남았다").isFalse();

        assertThat(suggestRows()).hasSize(1);
        assertThat(checks.findAll()).noneMatch(row -> row.userId().equals(evaluation.id()));
        assertThat(cards.state(user).state()).isEqualTo(SuggestionsView.State.READY);
    }


    @Test
    @DisplayName("두 곳에서 동시에 열어도 여는 자리의 잠금 안에서 그날 줄을 봐 실행은 하나다")
    void concurrentOpensRunOnce() throws Exception {
        answers(suggestions(card(TAX, "life", "knowledge:year-end-tax@2027-01-15")));
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Boolean> first = pool.submit(() -> {
                go.await();
                return cards.open(user);
            });
            Future<Boolean> second = pool.submit(() -> {
                go.await();
                return cards.open(user);
            });
            go.countDown();

            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS))).containsExactlyInAnyOrder(true, false);
        } finally {
            pool.shutdownNow();
        }
        awaitIdle();
        assertThat(suggestRows()).hasSize(1);
    }


    @Test
    @DisplayName("03:59 에 연 줄은 다음 날 04:01 에 그날 줄이 아니라 준비 요청이 다시 연다")
    void dayTurnsAtFour() throws Exception {
        answers(suggestions(card(TAX, "life", "knowledge:year-end-tax@2027-01-15")));
        clock.set(Instant.parse("2026-11-02T18:59:00Z"));
        cards.prepare(user);
        awaitIdle();
        assertThat(cards.state(user).state()).isEqualTo(SuggestionsView.State.READY);

        clock.set(Instant.parse("2026-11-02T19:01:00Z"));
        assertThat(cards.state(user)).isEqualTo(SuggestionsView.NONE);
        assertThat(cards.prepare(user).state()).isEqualTo(SuggestionsView.State.PREPARING);
        awaitIdle();
        assertThat(suggestRows()).hasSize(2);
    }


    @Test
    @DisplayName("제안 실행이 도는 동안 준비 요청은 새로 열지 않고 PREPARING 이며, 단추 살펴보기는 바쁨으로 거절되지 않고 제안 실행은 마지막 살펴보기로 읽히지 않는다")
    void runningSuggestDoesNotBlockOtherChecks() throws Exception {
        ProactiveCheck running = checks.save(ProactiveCheck.started(user.id(), primary.id(), rooms.findOrCreate(user).id(), CheckTrigger.TASK_SUGGEST,
            false, clock.instant()));

        assertThat(cards.prepare(user)).isEqualTo(SuggestionsView.PREPARING);
        awaitIdle();
        assertThat(suggestRows()).hasSize(1);

        startManual(user, primary, nothingNewOutput());

        ProactiveCheck last = checks.findFirstByUserIdAndAgentIdAndTriggerNotInOrderByIdDesc(user.id(), primary.id(), CheckTrigger.BACKGROUND_JOBS)
            .orElseThrow();
        assertThat(last.trigger()).isEqualTo(CheckTrigger.MANUAL);
        assertThat(last.status()).isEqualTo(CheckStatus.SUCCEEDED);
        assertThat(checks.findById(running.id()).orElseThrow().status()).isEqualTo(CheckStatus.RUNNING);
    }


    private long shownCount(CurrentUser owner) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM decision_feedback_event WHERE user_id = ? AND event_type = 'SHOWN'", Long.class, owner.id());
    }


    @Test
    @DisplayName("품질 평가가 연 비서 제안과 거기서 맡긴 실행은 평가로 적혀 하루 한도에서 빠진다")
    void evaluationSuggestionAndItsDelegationAreEvaluation() throws Exception {
        jdbc.update("UPDATE app_user SET evaluation = TRUE WHERE id = ?", user.id());
        AtomicReference<Long> child = delegatesOnce();

        assertThat(cards.openEvaluation(user)).isPresent();
        awaitIdle();

        assertThat(scopeOf(onlyRow().rootExecutionId())).as("제안 실행").isEqualTo(QuotaScope.EVALUATION);
        assertThat(scopeOf(child.get())).as("맡긴 실행").isEqualTo(QuotaScope.EVALUATION);
    }


    @Test
    @DisplayName("사람이 연 비서 제안과 거기서 맡긴 실행은 공용으로 적혀 하루 한도에 든다. 평가용 사용자가 화면에서 직접 열어도 같다")
    void openedSuggestionAndItsDelegationAreShared() throws Exception {
        jdbc.update("UPDATE app_user SET evaluation = TRUE WHERE id = ?", user.id());
        AtomicReference<Long> child = delegatesOnce();

        assertThat(cards.open(user)).isTrue();
        awaitIdle();

        assertThat(scopeOf(onlyRow().rootExecutionId())).as("제안 실행").isEqualTo(QuotaScope.SHARED);
        assertThat(scopeOf(child.get())).as("맡긴 실행").isEqualTo(QuotaScope.SHARED);
    }


    /** 제안 실행이 도는 동안 다른 에이전트에게 한 번 맡긴다. 맡긴 실행 번호를 담을 자리를 돌려준다. */
    private AtomicReference<Long> delegatesOnce() {
        Agent helper = newAgent(user);
        AtomicBoolean delegated = new AtomicBoolean();
        AtomicReference<Long> child = new AtomicReference<>();
        answers(suggestions());
        stub().beforeAwait(() -> {
            if (!delegated.compareAndSet(false, true)) {
                return;
            }
            ProactiveCheck check = onlyRow();
            AgentExecution origin = executions.findById(check.rootExecutionId()).orElseThrow();
            childRunner.delegate(user, conversations.findById(check.conversationId()).orElseThrow(), origin, helper, "안내 메일을 읽어 줘",
                DelegationKey.of(primary.hermesProfile(), origin.hermesSessionId(), origin.hermesSessionId(), "call_" + UUID.randomUUID()),
                started -> child.set(started.id()), (started, runId) -> {
                }, () -> false);
        });
        return child;
    }


    /** 그날 제안 실행의 비서가 초안을 검사 도구로 보낸다. */
    private McpToolResult checkDraft(String draft) {
        AgentExecution origin = executions.findById(onlyRow().rootExecutionId()).orElseThrow();
        return draftCheck.call(new McpCaller(user, origin, new McpCallContext("root", "root", "call_1")),
            new TaskSuggestionCheckArguments(JsonMapper.builder().build().readTree(draft)));
    }


    private QuotaScope scopeOf(Long executionId) {
        return executions.findById(executionId).orElseThrow().quotaScope();
    }


    private void answers(String output) {
        stub().willAnswer(command -> answer(output));
    }


    private List<ProactiveCheck> suggestRows() {
        return checks.findAll().stream()
            .filter(row -> row.userId().equals(user.id()) && row.trigger() == CheckTrigger.TASK_SUGGEST)
            .sorted((left, right) -> Long.compare(left.id(), right.id()))
            .toList();
    }


    private ProactiveCheck onlyRow() {
        List<ProactiveCheck> rows = suggestRows();
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }


    private static String suggestions(String... cards) {
        return "고른 제안이다.\n<task-suggestions>\n{\"cards\": [" + String.join(",", cards) + "], \"skipped\": []}\n</task-suggestions>";
    }


    private static String card(String title, String category, String basis) {
        return "{\"title\": \"" + title + "\", \"evidence\": \"안내 메일의 마감이 이번 주예요\", \"why\": \"늦으면 다시 받아야 해요\","
            + " \"offer\": \"알려 주면 정리할게요\", \"goal\": \"메일로 온 안내를 보고 서류를 정리해 줘\","
            + " \"steps\": [\"조건 정하기\", \"비교하기\"], \"category\": \"" + category + "\", \"basis\": \"" + basis + "\","
            + " \"readIds\": [\"memory:7\"], \"readFrom\": \"메일함의 안내 메일\"}";
    }


    /** 그 줄의 봉인 칸을 푼 글이다. KEK 가 없는 설치면 평문 그대로다. */
    private String plainResult(ProactiveCheck check) {
        return check.resultKeyId() == null
            ? check.resultText()
            : cipher.open(check.resultKeyId(), check.userId(), "proactive_check:" + check.id() + ":result:user:" + check.userId(), check.resultText())
                .orElseThrow();
    }


    private StubHermesRunsClient stub() {
        return (StubHermesRunsClient)hermes;
    }
}

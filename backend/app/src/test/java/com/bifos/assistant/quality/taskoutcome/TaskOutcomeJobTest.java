package com.bifos.assistant.quality.taskoutcome;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.quality.taskoutcome.domain.TaskOutcomeJudge;
import com.bifos.assistant.quality.taskoutcome.application.TaskOutcomeJob;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPlaybookData;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 구매 일 판정 작업이 실행 기록에서 일을 찾아 판정과 토큰을 첫 turn 루트 줄에 한 번 적는지 본다
 * (docs/features/memory/task-knowledge/spec.md 의 REQ9).
 */
@BackendIntegrationTest
class TaskOutcomeJobTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String URL = "https://shop.example.com/products/1";

    @Autowired
    TaskOutcomeJob job;

    @Autowired
    JdbcTemplate jdbc;

    TaskOutcomeFixture data;
    Instant t0;
    Instant now;


    @BeforeEach
    void setUp() {
        data = new TaskOutcomeFixture(jdbc);
        t0 = Instant.now().minus(Duration.ofDays(5));
        now = t0.plus(Duration.ofDays(3));
    }


    @Test
    @DisplayName("고른 카드의 일은 결제 넘기기에 닿으면 한 번에 끝남이고 토큰은 일의 turn, 맡긴 실행, 하위 작업, 자식 원장을 더하되 다른 주제 turn 은 뺀다")
    void sumsTaskTurnsOnly() {
        long user = data.user(false);
        long conversation = data.next();
        long shown = data.turn(user, conversation, t0, true, 100, 10);
        data.call(user, conversation, shown, t0.plusSeconds(10));
        data.turn(user, conversation, t0.plusSeconds(60), true, 1000, 100);
        long chosen = data.turn(user, conversation, t0.plusSeconds(120), true, 200, 20);
        data.call(user, conversation, chosen, t0.plusSeconds(130));
        long delegated = data.execution(user, conversation, chosen, t0.plusSeconds(140), false, false, 50, 5, null);
        data.childLedger(chosen, 7, 3);
        long resumed = data.turn(user, conversation, t0.plusSeconds(300), false, 30, 3);
        long subtask = data.subtaskExecution(user, conversation, resumed, t0.plusSeconds(310), 40, 4);
        long action = data.purchase(user, conversation, chosen, t0.plusSeconds(150), "SUCCEEDED");
        data.handoff(action, "PAYMENT", null, t0.plusSeconds(600), "DONE");
        data.card(user, conversation, shown, t0.plusSeconds(120), URL, action, "CHOSEN");
        long onlyShown = data.turn(user, data.next(), t0, true, 1, 1);
        data.card(user, data.next(), onlyShown, t0, null, null, "OPEN");

        job.judgeSettled(now);

        JsonNode outcome = read(shown);
        assertThat(outcome.path("outcome").stringValue()).isEqualTo("ONE_SHOT");
        assertThat(outcome.path("tokens").asLong()).isEqualTo(110 + 220 + 55 + 10 + 33 + 44);
        assertThat(outcome.path("executionCount").asInt()).as("첫 turn, 고른 turn, 맡긴 실행, 이어 간 turn, 하위 작업").isEqualTo(5);
        assertThat(outcome.path("toolBlocked").asBoolean()).isFalse();
        assertThat(outcome.path("connector").stringValue()).isEqualTo(TaskOutcomeFixture.CONNECTOR);
        assertThat(outcome.path("v").asInt()).isEqualTo(TaskOutcomeJudge.VERSION);
        assertThat(outcome.has("playbook")).isTrue();
        assertThat(data.outcome(onlyShown)).as("카드만 띄운 일").isNull();
        assertThat(data.outcome(delegated)).isNull();
        assertThat(data.outcome(subtask)).isNull();
    }


    @Test
    @DisplayName("구매 일에는 읽을 때의 배포본 해시나 DB 파일 버전을 남긴다")
    void keepsObservedPlaybookVersions() {
        TestPlaybookData.seed(jdbc);
        var file = jdbc.queryForMap("select id, content, revision from memory where document_key = 'naver-shopping--file--main'");
        long fileId = ((Number)file.get("id")).longValue();
        String original = (String)file.get("content");
        int revision = ((Number)file.get("revision")).intValue();
        long legacy = noCardTask(Duration.ofMinutes(31));
        long shared = noCardTask(Duration.ofMinutes(31));
        var insert = """
            insert into execution_context_source (execution_id, position, source, source_ref, body_mode, freshness, created_at)
            values (?, 0, 'TASK_KNOWLEDGE_READ', ?, 'INLINE', 'UNKNOWN', ?)
            """;
        jdbc.update(insert, legacy, "repo:naver-shopping#past-purchases@abcd1234", Timestamp.from(t0));
        jdbc.update(insert, shared, "file:" + fileId + "#past-purchases@r" + revision, Timestamp.from(t0));
        try {
            String edited = original.replace("connector: naver-shopping", "connector: " + TaskOutcomeFixture.CONNECTOR);
            jdbc.update("update memory set content = ?, revision = ? where id = ?", edited, revision + 1, fileId);
            job.judgeSettled(now);
            assertThat(read(legacy).path("playbook").asString()).isEqualTo("abcd1234");
            assertThat(read(shared).path("playbook").asString()).isEqualTo("file:" + fileId + "@r" + revision);
        } finally {
            jdbc.update("update memory set content = ?, revision = ? where id = ?", original, revision, fileId);
        }
    }


    @Test
    @DisplayName("끝 뒤 30분 안에 같은 대화의 질문이 같은 플러그인 도구를 다시 부르면 다시 맡김이고 30분이 지나면 아니다")
    void retriesWithinThirtyMinutes() {
        long retried = noCardTask(Duration.ofMinutes(29));
        long later = noCardTask(Duration.ofMinutes(31));

        job.judgeSettled(now);

        assertThat(read(retried).path("outcome").stringValue()).isEqualTo("RETRIED");
        assertThat(read(later).path("outcome").stringValue()).as("상품 주소를 읽지 못했어도 다른 대화의 일이 없으면 정한다")
            .isEqualTo("ONE_SHOT");
    }


    @Test
    @DisplayName("같은 사용자가 끝 뒤 24시간 안에 다른 대화에서 같은 상품을 다시 고르면 다시 맡김이고 24시간이 지나면 아니다")
    void retriesInNewConversationWithinDay() {
        long reordered = reorderedTask(Duration.ofHours(23), URL + "?utm_source=search", URL);
        long later = reorderedTask(Duration.ofHours(25), URL, URL);
        long otherProduct = reorderedTask(Duration.ofHours(1), "https://shop.example.com/products?id=2");
        long sameQuery = reorderedTask(Duration.ofHours(1), "https://shop.example.com/products?utm_medium=x&id=1", "https://shop.example.com/products?id=1");

        job.judgeSettled(now.plus(Duration.ofDays(1)));

        assertThat(read(reordered).path("outcome").stringValue()).isEqualTo("RETRIED");
        assertThat(read(later).path("outcome").stringValue()).isEqualTo("ONE_SHOT");
        assertThat(read(otherProduct).path("outcome").stringValue()).as("상품 번호 인자가 다르다").isEqualTo("ONE_SHOT");
        assertThat(read(sameQuery).path("outcome").stringValue()).as("추적 인자만 다르다").isEqualTo("RETRIED");
    }


    @Test
    @DisplayName("다른 대화에서 다시 부른 주문서 준비의 상품 주소를 읽지 못하면 같은 상품인지 몰라 판정하지 못한다")
    void leavesUndecidedWhenLaterUrlUnreadable() {
        long user = data.user(false);
        long conversation = data.next();
        long root = data.turn(user, conversation, t0, true, 1, 1);
        long action = data.purchase(user, conversation, root, t0.plusSeconds(60), "SUCCEEDED");
        data.handoff(action, "PAYMENT", null, t0.plusSeconds(600), "DONE");
        data.card(user, conversation, root, t0.plusSeconds(30), URL, action, "CHOSEN");
        long other = data.next();
        long otherRoot = data.turn(user, other, t0.plusSeconds(3600), true, 1, 1);
        data.purchase(user, other, otherRoot, t0.plusSeconds(3610), "PENDING");

        job.judgeSettled(now);

        assertThat(read(root).path("outcome").stringValue()).isEqualTo("UNDECIDED");
    }


    @Test
    @DisplayName("사람에게 넘긴 일, 사지 않기로 한 일, 막힌 도구와 실패를 결과대로 적는다")
    void judgesHandoffAbandonAndFailure() {
        long user = data.user(false);
        long stuckConversation = data.next();
        long stuck = data.turn(user, stuckConversation, t0, true, 1, 1);
        long stuckAction = data.purchase(user, stuckConversation, stuck, t0.plusSeconds(10), "WAITING");
        data.handoff(stuckAction, "UNEXPECTED_PAGE", "옵션 단추를 찾지 못했어요", t0.plusSeconds(600), "STOPPED");
        long stopConversation = data.next();
        long stopped = data.turn(user, stopConversation, t0, true, 1, 1);
        long stoppedAction = data.purchase(user, stopConversation, stopped, t0.plusSeconds(10), "SUCCEEDED");
        data.handoff(stoppedAction, "PAYMENT", null, t0.plusSeconds(600), "STOPPED");
        long failConversation = data.next();
        long failed = data.turn(user, failConversation, t0, true, 1, 1);
        data.call(user, failConversation, failed, t0.plusSeconds(5));
        data.failedTool(failed, TaskOutcomeFixture.PREPARE_TOOL);
        long failedAction = data.purchase(user, failConversation, failed, t0.plusSeconds(10), "FAILED");
        data.rejectedBySystem(failedAction, "purchase_amount_changed");

        job.judgeSettled(now);

        assertThat(read(stuck).path("outcome").stringValue()).isEqualTo("HANDED_OFF");
        assertThat(read(stopped).path("outcome").stringValue()).isEqualTo("ABANDONED");
        JsonNode failure = read(failed);
        assertThat(failure.path("outcome").stringValue()).isEqualTo("FAILED");
        assertThat(failure.path("toolBlocked").asBoolean()).isTrue();
        assertThat(failure.path("workaroundDone").asBoolean()).isFalse();
    }


    @Test
    @DisplayName("화면 조작으로 넘긴 주문서는 따로 만든 줄에 있어도 그 구매 일의 결제 넘기기로 센다. 도구가 실패한 뒤 넘긴 일도 닿은 것이고, 그만두면 그만둠이다")
    void countsSheetHandedOnScreen() {
        Instant closed = t0.plusSeconds(600);
        long paid = chosenWithoutApproval(true, closed, "DONE");
        long stopped = chosenWithoutApproval(true, closed, "STOPPED");
        long other = chosenWithoutApproval(false, closed, "DONE");
        long user = data.user(false);
        long conversation = data.next();
        long worked = data.turn(user, conversation, t0, true, 1, 1);
        long failed = data.purchase(user, conversation, worked, t0.plusSeconds(10), "FAILED");
        data.rejectedBySystem(failed, "purchase_amount_changed");
        data.screenHandoff(user, conversation, worked, t0.plusSeconds(120), true, closed, "DONE");

        job.judgeSettled(now);

        assertThat(read(paid).path("outcome").stringValue()).isEqualTo("ONE_SHOT");
        assertThat(read(paid).path("endedAt").stringValue()).as("끝은 넘기기의 닫기다").isEqualTo(read(stopped).path("endedAt").stringValue());
        assertThat(read(stopped).path("outcome").stringValue()).isEqualTo("ABANDONED");
        assertThat(read(other).path("outcome").stringValue()).as("결제 묶음이 없는 넘기기").isEqualTo("FAILED");
        assertThat(read(worked).path("outcome").stringValue()).isEqualTo("ONE_SHOT");
        assertThat(read(worked).path("workaroundDone").asBoolean()).as("막힌 뒤 화면에서 주문서까지 갔다").isTrue();
    }


    @Test
    @DisplayName("하위 작업 없이 바로 산 일이 승인 실패 뒤 이어진 답에서 주문서를 넘겨도 결제 넘기기로 세고, 다음 구매 일이 넘긴 주문서는 앞 일에 세지 않는다")
    void countsSheetHandedAfterFailure() {
        long user = data.user(false);
        long conversation = data.next();
        long bought = data.turn(user, conversation, t0, true, 1, 1);
        data.rejectedBySystem(data.purchase(user, conversation, bought, t0.plusSeconds(10), "FAILED"), "purchase_amount_changed");
        long resumed = data.turn(user, conversation, t0.plusSeconds(300), false, 1, 1);
        data.screenHandoff(user, conversation, resumed, t0.plusSeconds(320), true, t0.plusSeconds(600), "DONE");
        long shared = data.next();
        long first = data.turn(user, shared, t0, true, 1, 1);
        data.rejectedBySystem(data.purchase(user, shared, first, t0.plusSeconds(10), "FAILED"), "purchase_amount_changed");
        long second = data.turn(user, shared, t0.plusSeconds(300), true, 1, 1);
        data.rejectedBySystem(data.purchase(user, shared, second, t0.plusSeconds(310), "FAILED"), "purchase_amount_changed");
        data.screenHandoff(user, shared, second, t0.plusSeconds(400), true, t0.plusSeconds(600), "DONE");

        job.judgeSettled(now);

        assertThat(read(bought).path("outcome").stringValue()).isEqualTo("ONE_SHOT");
        assertThat(read(first).path("outcome").stringValue()).as("다음 일이 넘긴 주문서").isNotEqualTo("ONE_SHOT");
        assertThat(read(second).path("outcome").stringValue()).isEqualTo("ONE_SHOT");
    }


    @Test
    @DisplayName("한 답이 맡긴 다른 하위 작업이 넘긴 주문서와 상품을 고르기 전에 넘긴 주문서는 이 구매 일의 넘기기로 세지 않는다")
    void ignoresSheetOfOtherWork() {
        long user = data.user(false);
        long conversation = data.next();
        long root = data.turn(user, conversation, t0, true, 1, 1);
        long shopping = data.subtaskExecution(user, conversation, root, t0.plusSeconds(10), 1, 1);
        long bills = data.subtaskExecution(user, conversation, root, t0.plusSeconds(10), 1, 1);
        data.card(user, conversation, shopping, t0.plusSeconds(60), URL, null, "CHOSEN");
        data.screenHandoff(user, conversation, shopping, t0.plusSeconds(30), true, t0.plusSeconds(40), "DONE");
        data.screenHandoff(user, conversation, bills, t0.plusSeconds(120), true, t0.plusSeconds(600), "DONE");

        job.judgeSettled(now);

        assertThat(read(root).path("outcome").stringValue()).isEqualTo("FAILED");
    }


    /** 하위 작업이 상품을 고른 뒤 승인 줄 없이 화면을 넘겼다. 맡긴 turn 의 루트를 준다. */
    private long chosenWithoutApproval(boolean sheet, Instant closedAt, String outcome) {
        long user = data.user(false);
        long conversation = data.next();
        long root = data.turn(user, conversation, t0, true, 1, 1);
        long subtask = data.subtaskExecution(user, conversation, root, t0.plusSeconds(10), 1, 1);
        data.card(user, conversation, subtask, t0.plusSeconds(20), URL, null, "CHOSEN");
        data.screenHandoff(user, conversation, subtask, t0.plusSeconds(120), sheet, closedAt, outcome);
        return root;
    }


    @Test
    @DisplayName("판매처를 골랐지만 승인 줄이 없는 일은 실패이고, 하위 작업이 띄운 카드는 그 일을 맡긴 turn 의 루트에, 같은 루트의 두 일은 마지막 일로 적는다")
    void judgesCardWithoutApprovalAndSharedRoot() {
        long user = data.user(false);
        long conversation = data.next();
        long root = data.turn(user, conversation, t0, true, 1, 1);
        long subtask = data.subtaskExecution(user, conversation, root, t0.plusSeconds(10), 1, 1);
        data.card(user, conversation, subtask, t0.plusSeconds(20), URL, null, "CHOSEN");
        long twice = data.next();
        long shared = data.turn(user, twice, t0, true, 1, 1);
        long first = data.purchase(user, twice, shared, t0.plusSeconds(10), "FAILED");
        data.rejectedBySystem(first, "purchase_amount_changed");
        long last = data.purchase(user, twice, shared, t0.plusSeconds(60), "SUCCEEDED");
        data.handoff(last, "PAYMENT", null, t0.plusSeconds(600), "DONE");

        job.judgeSettled(now);

        assertThat(read(root).path("outcome").stringValue()).isEqualTo("FAILED");
        assertThat(data.outcome(subtask)).isNull();
        assertThat(read(shared).path("outcome").stringValue()).as("옵션을 고쳐 다시 준비한 마지막 일").isEqualTo("ONE_SHOT");
    }


    @Test
    @DisplayName("카드로 시작한 일의 승인 줄을 새 준비가 대신하면 대신한 줄이 같은 일을 이어받아 일 하나로 판정한다")
    void followsReplacedApproval() {
        long user = data.user(false);
        long conversation = data.next();
        long root = data.turn(user, conversation, t0, true, 1, 1);
        long chosen = data.turn(user, conversation, t0.plusSeconds(60), true, 1, 1);
        long first = data.purchase(user, conversation, chosen, t0.plusSeconds(70), "REJECTED");
        data.rejectedBySystem(first, "replaced");
        data.card(user, conversation, root, t0.plusSeconds(60), URL, first, "CHOSEN");
        long again = data.turn(user, conversation, t0.plusSeconds(120), true, 1, 1);
        long second = data.purchase(user, conversation, again, t0.plusSeconds(130), "SUCCEEDED");
        data.handoff(second, "PAYMENT", null, t0.plusSeconds(600), "DONE");

        job.judgeSettled(now);

        assertThat(read(root).path("outcome").stringValue()).isEqualTo("ONE_SHOT");
        assertThat(data.outcome(again)).as("대신한 줄이 따로 일이 되지 않는다").isNull();
    }


    @Test
    @DisplayName("카드 없는 일의 승인 줄을 새 준비가 대신하면 처음 turn 부터 마지막 줄의 결과까지 한 일로 판정하고 토큰을 모두 센다")
    void followsReplacedApprovalWithoutCard() {
        long user = data.user(false);
        long conversation = data.next();
        long root = data.turn(user, conversation, t0, true, 100, 10);
        long first = data.purchase(user, conversation, root, t0.plusSeconds(10), "REJECTED");
        data.rejectedBySystem(first, "replaced");
        long again = data.turn(user, conversation, t0.plusSeconds(120), true, 200, 20);
        data.call(user, conversation, again, t0.plusSeconds(125));
        long second = data.purchase(user, conversation, again, t0.plusSeconds(130), "SUCCEEDED");
        data.handoff(second, "PAYMENT", null, t0.plusSeconds(600), "DONE");

        job.judgeSettled(now);

        JsonNode outcome = read(root);
        assertThat(outcome.path("outcome").stringValue()).isEqualTo("ONE_SHOT");
        assertThat(outcome.path("tokens").asLong()).isEqualTo(110 + 220);
        assertThat(data.outcome(again)).isNull();
    }


    @Test
    @DisplayName("평가 전용 사용자와 사람이 없는 실행의 일, 끝난 지 하루가 안 된 일은 적지 않고 판정한 줄은 두 번 쓰지 않는다")
    void skipsAndWritesOnce() {
        long evaluation = data.user(true);
        long evaluationConversation = data.next();
        long evaluationRoot = data.turn(evaluation, evaluationConversation, t0, true, 1, 1);
        paid(evaluation, evaluationConversation, evaluationRoot, t0);
        long user = data.user(false);
        long quietConversation = data.next();
        long quietRoot = data.execution(user, quietConversation, null, t0, false, true, 1, 1, null);
        paid(user, quietConversation, quietRoot, t0);
        long freshConversation = data.next();
        long freshRoot = data.turn(user, freshConversation, now.minus(Duration.ofHours(2)), true, 1, 1);
        paid(user, freshConversation, freshRoot, now.minus(Duration.ofHours(2)));
        long doneConversation = data.next();
        long doneRoot = data.turn(user, doneConversation, t0, true, 1, 1);
        paid(user, doneConversation, doneRoot, t0);

        job.judgeSettled(now);
        String first = data.outcome(doneRoot);
        jdbc.update("update agent_execution set input_tokens = 999 where id = ?", doneRoot);
        job.judgeSettled(now);

        assertThat(data.outcome(evaluationRoot)).isNull();
        assertThat(data.outcome(quietRoot)).isNull();
        assertThat(data.outcome(freshRoot)).as("끝난 지 하루가 안 됐다").isNull();
        assertThat(first).isNotNull();
        assertThat(data.outcome(doneRoot)).isEqualTo(first);
    }


    /** 카드 없는 일 하나가 결제 넘기기에 닿아 끝난 뒤 {@code after} 에 같은 대화의 질문이 플러그인 도구를 부른다. */
    private long noCardTask(Duration after) {
        long user = data.user(false);
        long conversation = data.next();
        long root = data.turn(user, conversation, t0, true, 1, 1);
        Instant end = paid(user, conversation, root, t0);
        long again = data.turn(user, conversation, end.plus(after), true, 1, 1);
        data.call(user, conversation, again, end.plus(after).plusSeconds(5));
        return root;
    }


    /** 카드로 고른 일이 끝난 뒤 {@code after} 에 같은 사용자가 다른 대화에서 같은 상품(추적 인자만 다른 주소)의 주문서 준비를 다시 부른다. */
    private long reorderedTask(Duration after, String againUrl) {
        return reorderedTask(after, againUrl, "https://shop.example.com/products?id=1");
    }


    private long reorderedTask(Duration after, String againUrl, String firstUrl) {
        long user = data.user(false);
        long conversation = data.next();
        long root = data.turn(user, conversation, t0, true, 1, 1);
        long action = data.purchase(user, conversation, root, t0.plusSeconds(60), "SUCCEEDED");
        data.handoff(action, "PAYMENT", null, t0.plusSeconds(600), "DONE");
        data.card(user, conversation, root, t0.plusSeconds(30), firstUrl, action, "CHOSEN");
        long other = data.next();
        Instant again = t0.plusSeconds(600).plus(after);
        long otherRoot = data.turn(user, other, again, true, 1, 1);
        long prepared = data.purchase(user, other, otherRoot, again.plusSeconds(10), "PENDING");
        data.card(user, other, otherRoot, again, againUrl, prepared, "CHOSEN");
        return root;
    }


    /** 그 turn 에서 시작한 카드 없는 일이 결제 넘기기에 닿아 10분 뒤 닫힌다. 끝 시각을 돌려준다. */
    private Instant paid(long user, long conversation, long root, Instant at) {
        long action = data.purchase(user, conversation, root, at.plusSeconds(10), "SUCCEEDED");
        Instant end = at.plusSeconds(600);
        data.handoff(action, "PAYMENT", null, end, "DONE");
        return end;
    }


    private JsonNode read(long rootId) {
        String stored = data.outcome(rootId);
        assertThat(stored).as("판정 " + rootId).isNotNull();
        return JSON.readTree(stored);
    }
}

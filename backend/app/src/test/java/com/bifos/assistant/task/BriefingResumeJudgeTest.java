package com.bifos.assistant.task;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.BriefingResumeJudge;
import com.bifos.assistant.task.application.dto.ResumeFound;
import com.bifos.assistant.task.application.dto.ResumeOutcome;
import com.bifos.assistant.task.application.dto.ResumeVerdict;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 브리핑 답의 [이어 하기] 가 짚은 일을 찾고 그 일의 멈춤을 지금 상태로 다시 판정한다(resume-yesterday 스펙 REQ6, REQ8). 실행 줄, 판정 줄, 메시지는
 * {@link BriefingStopsTest} 처럼 각 경로가 남기는 모양으로 직접 넣는다. 사이트 넘기기의 플러그인은 연결하지 않았으므로 이어 갈 수 없는 넘기기다.
 */
@BackendIntegrationTest
class BriefingResumeJudgeTest {
    private static final Instant NOW = Instant.parse("2026-12-05T00:00:00Z");
    private static final String STORE = "가게를 골라 주세요.\n<ask>\n<question header=\"가게\">어디서 살까요?</question>\n"
        + "<option>마트</option>\n<option>시장</option>\n</ask>";

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    BriefingResumeJudge judge;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;
    private long second;


    @BeforeEach
    void setUp() {
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = fixture.agent(owner, "비서");
        room = fixture.room(owner, agent, NOW.minus(Duration.ofDays(30)));
        second = 0;
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM proactive_check WHERE user_id = ?", owner.id());
        fixture.cleanup();
    }


    @Test
    @DisplayName("만료 전 승인 하나의 일은 그 승인으로 가고 승인 상태는 바뀌지 않는다")
    void liveApproval() {
        AgentExecution turn = turn(room, "메일 보내 줘");
        UUID approval = pending(turn, NOW.plusSeconds(3600));

        ResumeVerdict verdict = judge(item(turn, "action:" + approval));

        assertThat(verdict.outcome()).isEqualTo(ResumeOutcome.LIVE);
        assertThat(verdict.target().kind()).isEqualTo("approval");
        assertThat(verdict.target().id()).isEqualTo(approval.toString());
        assertThat(verdict.target().defaultChat()).isTrue();
        assertThat(status(approval)).isEqualTo("PENDING");
    }


    @Test
    @DisplayName("다른 대화의 승인은 그 대화로 간다")
    void liveApprovalElsewhere() {
        Conversation archive = archive();
        AgentExecution turn = turn(archive, "메일 보내 줘");
        UUID approval = pending(turn, NOW.plusSeconds(3600));

        ResumeVerdict verdict = judge(item(turn, "action:" + approval));

        assertThat(verdict.outcome()).isEqualTo(ResumeOutcome.LIVE);
        assertThat(verdict.target().defaultChat()).isFalse();
        assertThat(verdict.target().conversationId()).isEqualTo(archive.id());
    }


    @Test
    @DisplayName("만료된 승인, 이어 갈 수 없는 로그인 넘기기, 하루가 지난 선택 카드는 대표 멈춤부터 다시 시킬 멈춤이다")
    void resendsStaleStops() {
        AgentExecution turn = turn(room, "두유 주문해 줘");
        fixture.action(turn, "gmail", "search_mail", "READ", "SUCCEEDED", turn.startedAt().plusSeconds(61), null);
        UUID expired = pending(turn, NOW.minusSeconds(60));
        UUID login = fixture.handoff(turn, turn.startedAt().plusSeconds(2), null, null);
        ChatMessage ask = assistant(room, turn, STORE);

        ResumeVerdict verdict = judge(item(turn, "action:" + login, "action:" + expired, "ask:" + ask.id()));

        assertThat(verdict.resends()).isTrue();
        assertThat(verdict.resend()).containsExactly("action:" + login, "action:" + expired, "ask:" + ask.id());
    }


    @Test
    @DisplayName("기본 대화의 하루가 안 된 선택 카드는 답하지 않은 카드 순번과 함께 그 카드로 간다")
    void liveAsk() {
        AgentExecution turn = turn(room, "장 볼 곳 골라 줘");
        fixture.action(turn, "gmail", "search_mail", "READ", "SUCCEEDED", turn.startedAt().plusSeconds(61), null);
        ChatMessage ask = assistant(room, turn, STORE);

        ResumeVerdict verdict = judge(find(item(turn, "ask:" + ask.id())), turn.startedAt().plusSeconds(3600));

        assertThat(verdict.outcome()).isEqualTo(ResumeOutcome.LIVE);
        assertThat(verdict.target().kind()).isEqualTo("ask");
        assertThat(verdict.target().messageId()).isEqualTo(ask.id());
        assertThat(verdict.target().askIndex()).isZero();
    }


    @Test
    @DisplayName("답 꼴로 답한 선택 카드와 입력창 답으로 같은 플러그인 일이 이어진 카드는 이미 이어 가는 중이다")
    void answeredAsksAreRunning() {
        AgentExecution answered = turn(room, "답한 카드");
        fixture.action(answered, "gmail", "search_mail", "READ", "SUCCEEDED", answered.startedAt().plusSeconds(61), null);
        ChatMessage answeredAsk = assistant(room, answered, STORE);
        messages.save(ChatMessage.fromUser(room.id(), owner.id(), "가게: 마트", at()));
        Conversation archive = archive();
        AgentExecution continued = turn(archive, "이어 간 카드");
        fixture.action(continued, "gmail", "search_mail", "READ", "SUCCEEDED", continued.startedAt().plusSeconds(61), null);
        ChatMessage continuedAsk = assistant(archive, continued, STORE);
        AgentExecution reply = turn(archive, "응 저장해 줘");
        fixture.action(reply, "gmail", "save_mail", "READ", "SUCCEEDED", reply.startedAt().plusSeconds(61), null);

        assertThat(judge(item(answered, "ask:" + answeredAsk.id())).outcome()).isEqualTo(ResumeOutcome.ALREADY_RUNNING);
        assertThat(judge(item(continued, "ask:" + continuedAsk.id())).outcome()).isEqualTo(ResumeOutcome.ALREADY_RUNNING);
    }


    @Test
    @DisplayName("마지막 실행이 실패한 일의 승인은 이미 끝난 일이다")
    void failedWorkIsFinished() {
        AgentExecution turn = turn(room, "실패한 일");
        UUID approval = pending(turn, NOW.plusSeconds(3600));
        fixture.failWith(turn, "HERMES_TIMEOUT");

        assertThat(judge(item(turn, "action:" + approval)).outcome()).isEqualTo(ResumeOutcome.FINISHED);
    }


    @Test
    @DisplayName("다 했어요로 닫은 넘기기는 이어 가는 중이고, 그만둔 넘기기와 지운 대화의 승인, 선택 카드, 질문과 거절한 승인은 그만둔 일이다")
    void releasedReasons() {
        // 다 했어요로 닫은 넘기기 뒤의 turn 은 그 카드에 묶이므로 일마다 대화를 나눈다
        AgentExecution done = turn(archive(), "로그인 마친 일");
        UUID doneLogin = fixture.handoff(done, done.startedAt(), done.startedAt().plusSeconds(30), "DONE");
        AgentExecution stopped = turn(archive(), "그만둔 일");
        UUID stoppedLogin = fixture.handoff(stopped, stopped.startedAt(), stopped.startedAt().plusSeconds(30), "STOPPED");
        Conversation deleted = archive();
        AgentExecution gone = turn(deleted, "지운 대화의 일");
        UUID goneApproval = pending(gone, NOW.plusSeconds(3600));
        AgentExecution goneAsks = turn(deleted, "지운 대화의 선택 카드");
        ChatMessage goneAsk = assistant(deleted, goneAsks, STORE);
        fixture.delete(deleted, NOW.minusSeconds(60));
        AgentExecution rejected = turn(archive(), "거절한 일");
        UUID rejectedApproval = fixture.action(rejected, "gmail", "send_mail", "WRITE", "REJECTED", rejected.startedAt().plusSeconds(60), null);

        assertThat(judge(item(done, "action:" + doneLogin)).outcome()).isEqualTo(ResumeOutcome.ALREADY_RUNNING);
        assertThat(judge(item(stopped, "action:" + stoppedLogin)).outcome()).isEqualTo(ResumeOutcome.STOPPED);
        assertThat(judge(item(gone, "action:" + goneApproval)).outcome()).isEqualTo(ResumeOutcome.STOPPED);
        assertThat(judge(item(rejected, "action:" + rejectedApproval)).outcome()).isEqualTo(ResumeOutcome.STOPPED);
        assertThat(judge(item(goneAsks, "ask:" + goneAsk.id(), "question:" + goneAsks.id())).outcome()).isEqualTo(ResumeOutcome.STOPPED);
    }


    @Test
    @DisplayName("기다림이 끝나 UNAVAILABLE 로 닫힌 넘기기는 살아 있는 카드로 가지 않고 다시 시킬 멈춤이다")
    void endedWaitHandoffResends() {
        AgentExecution turn = turn(room, "단백질 쉐이크 주문해 줘");
        String key = "action:" + fixture.handoff(turn, turn.startedAt(), turn.startedAt().plusSeconds(30), "UNAVAILABLE");

        ResumeVerdict verdict = judge(item(turn, key));

        assertThat(verdict.resends()).isTrue();
        assertThat(verdict.resend()).containsExactly(key);
    }


    @Test
    @DisplayName("시간이 지나 닫힌 로그인 카드는 다시 시킬 멈춤이고, 그 카드를 다시 열었거나 다음 글로 이어 갔으면 이어 가는 중이다")
    void expiredLoginResends() {
        AgentExecution expired = turn(archive(), "두유 주문해 줘");
        String key = "action:" + fixture.expiredLogin(expired, expired.startedAt(), expired.startedAt().plusSeconds(30));
        AgentExecution reopened = turn(archive(), "우유 주문해 줘");
        UUID reopenedLogin = fixture.expiredLogin(reopened, reopened.startedAt(), reopened.startedAt().plusSeconds(30));
        fixture.loginDispatch(reopenedLogin, "REOPENED");
        Conversation conversation = archive();
        AgentExecution continued = turn(conversation, "빵 주문해 줘");
        UUID continuedLogin = fixture.expiredLogin(continued, continued.startedAt(), continued.startedAt().plusSeconds(30));
        AgentExecution reply = turn(conversation, "로그인했어 이어서 해 줘");
        fixture.action(reply, "naver-shopping", "search_products", "READ", "SUCCEEDED", reply.startedAt().plusSeconds(61), null);

        ResumeVerdict verdict = judge(item(expired, key));

        assertThat(verdict.resends()).isTrue();
        assertThat(verdict.resend()).containsExactly(key);
        assertThat(judge(item(reopened, "action:" + reopenedLogin)).outcome()).isEqualTo(ResumeOutcome.ALREADY_RUNNING);
        assertThat(judge(item(continued, "action:" + continuedLogin)).outcome()).isEqualTo(ResumeOutcome.ALREADY_RUNNING);
    }


    @Test
    @DisplayName("이어 하려고 그만둔 넘기기는 다시 시킬 멈춤이고, 이미 누른 항목은 이어 가는 중이다")
    void releasedAndResumed() {
        AgentExecution turn = turn(room, "두유 주문해 줘");
        String key = "action:" + fixture.handoff(turn, turn.startedAt(), turn.startedAt().plusSeconds(30), "STOPPED");
        ResumeItems.Item released = new ResumeItems.Item("r1", List.of(key), key, room.id(), "answer:" + turn.id(), turn.startedAt(),
            null, List.of(key));
        ResumeItems.Item resumed = new ResumeItems.Item("r1", List.of(key), key, room.id(), "answer:" + turn.id(), turn.startedAt(),
            NOW.minusSeconds(60), List.of(key));

        assertThat(judge(released).resend()).containsExactly(key);
        assertThat(judge(resumed).outcome()).isEqualTo(ResumeOutcome.ALREADY_RUNNING);
    }


    @Test
    @DisplayName("남의 메시지, 기본 대화가 아닌 답, 항목 번호가 없는 답은 없는 대화와 같은 답이다")
    void refusesOthers() {
        AgentExecution turn = turn(room, "메일 보내 줘");
        UUID approval = pending(turn, NOW.plusSeconds(3600));
        Long answerId = briefingAnswer(room, item(turn, "action:" + approval));
        CurrentUser stranger = fixture.user();
        Conversation archive = archive();
        Long archived = briefingAnswer(archive, item(turn, "action:" + approval));

        assertNotFound(() -> judge.find(stranger, answerId, "r1"));
        assertNotFound(() -> judge.find(owner, archived, "r1"));
        assertNotFound(() -> judge.find(owner, answerId, "r2"));
    }


    private static void assertNotFound(Runnable call) {
        assertThatThrownBy(call::run)
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND));
    }


    private ResumeVerdict judge(ResumeItems.Item item) {
        return judge(find(item), NOW);
    }


    private ResumeVerdict judge(ResumeFound found, Instant now) {
        if (found.item().resumedAt() != null) {
            return ResumeVerdict.of(ResumeOutcome.ALREADY_RUNNING);
        }
        return judge.judgeStored(owner, found, now, judge.unresumable(owner, found.item()));
    }


    private ResumeFound find(ResumeItems.Item item) {
        return judge.find(owner, briefingAnswer(room, item), item.id());
    }


    /** 대표 멈춤이 첫 열쇠이고 멈춘 때가 그 turn 의 시작인 항목이다. */
    private ResumeItems.Item item(AgentExecution turn, String... keys) {
        return new ResumeItems.Item("r1", List.of(keys), keys[0], turn.conversationId(), "answer:" + turn.id(), turn.startedAt(), null,
            List.of());
    }


    /** 그 대화에 브리핑 답을 남기고 브리핑 줄에 항목을 적는다. 답 메시지 번호를 돌려준다. */
    private Long briefingAnswer(Conversation conversation, ResumeItems.Item item) {
        AgentExecution briefing = fixture.root(owner, agent, conversation, NOW.minusSeconds(600), NOW.minusSeconds(590),
            ExecutionStatus.SUCCEEDED);
        ProactiveCheck check = transactions.execute(status -> checks.save(
            ProactiveCheck.started(owner.id(), agent.id(), conversation.id(), CheckTrigger.BRIEFING, false, NOW.minusSeconds(600))));
        jdbc.update("UPDATE proactive_check SET root_execution_id = ? WHERE id = ?", briefing.id(), check.id());
        transactions.executeWithoutResult(status -> checks.recordResumeItems(check.id(), ResumeItems.of(List.of(item))));
        return messages.save(ChatMessage.fromAssistant(conversation.id(), "<result title=\"아침 브리핑\"></result>", briefing.id(),
            NOW.minusSeconds(590))).id();
    }


    private UUID pending(AgentExecution turn, Instant expiresAt) {
        UUID approval = fixture.action(turn, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        jdbc.update("UPDATE connector_action SET expires_at = ? WHERE public_id = ?", Timestamp.from(expiresAt),
            FinishedWorkFixture.bytes(approval));
        return approval;
    }


    private String status(UUID approval) {
        return jdbc.queryForObject("SELECT status FROM connector_action WHERE public_id = ?", String.class,
            FinishedWorkFixture.bytes(approval));
    }


    private Conversation archive() {
        return fixture.archive(owner, agent, NOW.minus(Duration.ofDays(6)));
    }


    /** 내 질문으로 돈 루트 turn 이다. 3일 전부터 차례로 시작한다. */
    private AgentExecution turn(Conversation conversation, String question) {
        Instant at = at();
        AgentExecution run = fixture.root(owner, agent, conversation, at, at.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        ChatMessage message = messages.save(ChatMessage.fromUser(conversation.id(), owner.id(), question, at));
        jdbc.update("UPDATE agent_execution SET question_message_id = ? WHERE id = ?", message.id(), run.id());
        return executions.findById(run.id()).orElseThrow();
    }


    private ChatMessage assistant(Conversation conversation, AgentExecution execution, String content) {
        return messages.save(ChatMessage.fromAssistant(conversation.id(), content, execution.id(), execution.startedAt().plusSeconds(4)));
    }


    private Instant at() {
        second += 60;
        return NOW.minus(Duration.ofDays(3)).plusSeconds(second);
    }
}

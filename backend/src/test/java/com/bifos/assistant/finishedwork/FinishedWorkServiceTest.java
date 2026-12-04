package com.bifos.assistant.finishedwork;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.finishedwork.application.FinishedWorkService;
import com.bifos.assistant.finishedwork.application.dto.FinishedItem;
import com.bifos.assistant.finishedwork.application.dto.FinishedLine;
import com.bifos.assistant.finishedwork.application.dto.FinishedWorkView;
import com.bifos.assistant.finishedwork.domain.type.FinishedKind;
import com.bifos.assistant.finishedwork.domain.type.FinishedState;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 최근 7일의 완료한 일(docs/features/chat/todo-screen/spec.md 의 REQ3, REQ4, REQ5 서버 부분). 시계는 한국 시각 12월 4일 정오다.
 */
@BackendIntegrationTest
class FinishedWorkServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-04T03:00:00Z");
    /** 한국 시각 11월 28일 0시. 범위의 첫 순간이다. */
    private static final Instant FROM = Instant.parse("2026-11-27T15:00:00Z");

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
    TestClock clock;

    @Autowired
    FinishedWorkService service;

    private FinishedWorkFixture fixture;
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        fixture = new FinishedWorkFixture(jdbc, users, agents, conversations, executions, messages);
        owner = fixture.user();
        agent = fixture.agent(owner, "쇼핑 도우미");
        room = fixture.room(owner, agent, FROM.minusSeconds(86400));
    }


    @AfterEach
    void tearDown() {
        fixture.cleanup();
    }


    @Test
    @DisplayName("범위는 한국 시각 11월 28일 0시부터다. 11월 27일 23:59 에 닫은 할 일은 없고 11월 28일 0시에 닫은 할 일은 있다")
    void rangeStartsAtServiceMidnight() {
        UUID inside = fixture.followUp(owner, null, null, "범위 첫 순간", "DONE", FROM);
        fixture.followUp(owner, null, null, "범위 앞", "DONE", FROM.minusSeconds(60));

        FinishedWorkView view = service.list(owner);

        assertThat(view.today()).isEqualTo(LocalDate.parse("2026-12-04"));
        assertThat(view.from()).isEqualTo(LocalDate.parse("2026-11-28"));
        assertThat(view.items()).extracting(FinishedItem::key).containsExactly("follow-up:" + inside);
        assertThat(view.items().getFirst().day()).isEqualTo(LocalDate.parse("2026-11-28"));
    }


    @Test
    @DisplayName("맡긴 일, 할 일, 승인한 일, 비서가 한 일이 상태와 함께 끝난 시각 내림차순으로 나오고 펼친 내용과 갈 곳을 갖는다")
    void fourKindsWithStates() {
        Instant t = FROM.plusSeconds(86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        fixture.answer(room, answer, "## 결과\n**운동화 세 켤레**를 찾았어요. 가장 싼 건 5.5만 원이에요.", t.plusSeconds(4));
        AgentExecution done = fixture.delegation(answer, agent, t.plusSeconds(1), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        AgentExecution failed = fixture.delegation(answer, agent, t.plusSeconds(2), t.plusSeconds(110), ExecutionStatus.SUCCEEDED);
        fixture.failWith(failed, "HERMES_TIMEOUT");
        AgentExecution stopped = fixture.delegation(answer, agent, t.plusSeconds(3), t.plusSeconds(120), ExecutionStatus.CANCELLED);
        UUID kept = fixture.followUp(owner, room, answer, "우유 사기", "DONE", t.plusSeconds(200));
        UUID dropped = fixture.followUp(owner, null, null, "병원 예약", "DROPPED", t.plusSeconds(210));
        UUID sent = fixture.action(answer, "gmail", "send_mail", "WRITE", "SUCCEEDED", t.plusSeconds(290), t.plusSeconds(300));
        UUID failedAction = fixture.action(answer, "notion", "write_page", "WRITE", "FAILED", t.plusSeconds(300), t.plusSeconds(310));
        UUID unknownAction = fixture.action(answer, "calendar", "add_event", "WRITE", "UNKNOWN", t.plusSeconds(310), t.plusSeconds(320));
        UUID wrote = fixture.workLog(answer, room.publicId(), "SEND", "hook:a", "Gmail 에서 메일 보내기를 했다", "DONE", t.plusSeconds(400));
        UUID wroteFailed = fixture.workLog(answer, room.publicId(), "WRITE", "hook:b", "Notion 에 쓰기를 했다", "FAILED", t.plusSeconds(410));
        UUID wroteUnknown = fixture.workLog(answer, room.publicId(), "BROWSER", "hook:c", "화면을 눌렀다", "UNKNOWN", t.plusSeconds(420));

        Map<String, FinishedItem> items = byKey(service.list(owner));

        assertThat(service.list(owner).items()).extracting(FinishedItem::key).containsExactly(
            "log:" + wroteUnknown, "log:" + wroteFailed, "log:" + wrote, "approval:" + unknownAction, "approval:" + failedAction,
            "approval:" + sent, "follow-up:" + dropped, "follow-up:" + kept, "task:" + stopped.id(), "task:" + failed.id(),
            "task:" + done.id());
        assertState(items.get("task:" + done.id()), FinishedKind.TASK, FinishedState.DONE);
        assertThat(items.get("task:" + done.id()).detail().result()).isEqualTo("운동화 세 켤레를 찾았어요.");
        assertThat(items.get("task:" + done.id()).agent().name()).isEqualTo("쇼핑 도우미");
        assertThat(items.get("task:" + done.id()).title()).isNull();
        assertThat(items.get("task:" + done.id()).chat()).satisfies(chat -> {
            assertThat(chat.conversationId()).isEqualTo(room.publicId());
            assertThat(chat.executionId()).isEqualTo(answer.id());
            assertThat(chat.card()).isEqualTo("task:" + done.id());
        });
        assertState(items.get("task:" + failed.id()), FinishedKind.TASK, FinishedState.FAILED);
        assertThat(items.get("task:" + failed.id()).detail().errorCode()).isEqualTo("HERMES_TIMEOUT");
        assertState(items.get("task:" + stopped.id()), FinishedKind.TASK, FinishedState.DROPPED);
        assertState(items.get("follow-up:" + kept), FinishedKind.FOLLOW_UP, FinishedState.DONE);
        assertThat(items.get("follow-up:" + kept).chat().executionId()).isEqualTo(answer.id());
        assertState(items.get("follow-up:" + dropped), FinishedKind.FOLLOW_UP, FinishedState.DROPPED);
        assertThat(items.get("follow-up:" + dropped).chat()).isNull();
        assertState(items.get("approval:" + sent), FinishedKind.APPROVAL, FinishedState.DONE);
        assertState(items.get("approval:" + failedAction), FinishedKind.APPROVAL, FinishedState.FAILED);
        assertState(items.get("approval:" + unknownAction), FinishedKind.APPROVAL, FinishedState.UNKNOWN);
        assertThat(items.get("approval:" + unknownAction).detail().acknowledgeNotice()).isEqualTo("ACTION");
        assertThat(items.get("approval:" + sent).detail().acknowledgeNotice()).isNull();
        assertThat(items.get("approval:" + sent).chat().executionId()).isEqualTo(answer.id());
        assertState(items.get("log:" + wrote), FinishedKind.AGENT, FinishedState.DONE);
        assertThat(items.get("log:" + wrote).title()).isEqualTo("Gmail 에서 메일 보내기를 했다");
        assertThat(items.get("log:" + wrote).detail().target()).isEqualTo("Gmail");
        assertState(items.get("log:" + wroteFailed), FinishedKind.AGENT, FinishedState.FAILED);
        assertState(items.get("log:" + wroteUnknown), FinishedKind.AGENT, FinishedState.UNKNOWN);
    }


    @Test
    @DisplayName("예약 작업 아래 쓰기와 카드, 점검 대화의 쓰기, 셸과 비밀값, 확인 중, 거절과 만료, 받기 전 제안은 없다. 예약 작업 카드 안에서 사람이 승인한 줄은 승인한 일이다")
    void excluded() {
        Instant t = FROM.plusSeconds(2 * 86400);
        AgentExecution scheduled = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        fixture.unattended(scheduled);
        AgentExecution scheduledChild = fixture.delegation(scheduled, agent, t.plusSeconds(1), t.plusSeconds(100),
            ExecutionStatus.SUCCEEDED);
        fixture.workLog(scheduled, room.publicId(), "SEND", "hook:s1", "예약 작업이 보냈다", "DONE", t.plusSeconds(10));
        fixture.workLog(scheduledChild, room.publicId(), "WRITE", "hook:s2", "예약 작업 자식이 썼다", "DONE", t.plusSeconds(50));
        UUID approvedByPerson = fixture.action(scheduledChild, "gmail", "send_mail", "WRITE", "SUCCEEDED", t.plusSeconds(60),
            t.plusSeconds(70));
        Conversation check = fixture.checkRun(owner, agent, t);
        AgentExecution checkRun = fixture.root(owner, agent, check, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        fixture.workLog(checkRun, check.publicId(), "WRITE", "hook:c1", "살펴보기가 썼다", "DONE", t.plusSeconds(10));
        AgentExecution answer = fixture.root(owner, agent, room, t.plusSeconds(200), t.plusSeconds(205), ExecutionStatus.SUCCEEDED);
        fixture.workLog(answer, room.publicId(), "SHELL", "hook:x1", "셸", "DONE", t.plusSeconds(210));
        fixture.workLog(answer, room.publicId(), "SECRET", "hook:x2", "비밀값", "DONE", t.plusSeconds(210));
        fixture.workLog(answer, room.publicId(), "WRITE", "hook:x3", "확인 중", null, null);
        fixture.action(answer, "gmail", "send_mail", "WRITE", "REJECTED", t.plusSeconds(220), null);
        fixture.action(answer, "gmail", "send_mail", "WRITE", "EXPIRED", null, null);
        fixture.followUp(owner, room, answer, "받기 전 제안", "PROPOSED", null);

        assertThat(service.list(owner).items()).extracting(FinishedItem::key).containsExactly("approval:" + approvedByPerson);
    }


    @Test
    @DisplayName("승인 카드로 한 쓰기는 승인한 일 한 줄이고, 같은 답의 같은 도구 승인 둘은 대상 이름을 가진 한 줄로 묶이며 하나가 실패면 묶음도 실패다")
    void approvalOnceAndGroups() {
        Instant t = FROM.plusSeconds(3 * 86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        UUID first = fixture.action(answer, "gmail", "send_mail", "WRITE", "SUCCEEDED", t.plusSeconds(10), t.plusSeconds(20));
        fixture.workLog(answer, room.publicId(), "SEND", "connector-card:" + first, "Gmail 에서 메일 보내기를 했다", "DONE",
            t.plusSeconds(20));
        UUID second = fixture.action(answer, "gmail", "send_mail", "WRITE", "FAILED", t.plusSeconds(25), t.plusSeconds(30));
        UUID other = fixture.action(answer, "gmail", "archive_mail", "WRITE", "SUCCEEDED", t.plusSeconds(35), t.plusSeconds(40));

        FinishedWorkView view = service.list(owner);

        assertThat(view.items()).extracting(FinishedItem::key).containsExactly("approval:" + other, "approvals:" + first);
        FinishedItem group = byKey(view).get("approvals:" + first);
        assertThat(group.state()).isEqualTo(FinishedState.FAILED);
        assertThat(group.finishedAt()).isEqualTo(t.plusSeconds(30));
        assertThat(group.detail().members()).extracting(member -> member.actionId()).containsExactly(first, second);
        // 대상 이름은 대화의 묶음 카드가 보이는 첫 인자 값이다(todo-screen 설계 「펼친 내용(PR1)」).
        assertThat(group.detail().members()).extracting(member -> member.label()).containsOnly("a@example.com");
    }


    @Test
    @DisplayName("끝난 맡긴 일 안의 쓰기와 승인은 그 줄을 펼치면 보이고 따로 줄이 없다. 실행 중인 맡긴 일 안의 쓰기는 아직 어디에도 없다")
    void insideTaskCards() {
        Instant t = FROM.plusSeconds(4 * 86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        AgentExecution finished = fixture.delegation(answer, agent, t.plusSeconds(1), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        fixture.workLog(finished, room.publicId(), "SEND", "hook:in1", "Gmail 에서 메일 보내기를 했다", "DONE", t.plusSeconds(50));
        fixture.action(finished, "notion", "write_page", "WRITE", "SUCCEEDED", t.plusSeconds(60), t.plusSeconds(70));
        AgentExecution running = fixture.delegation(answer, agent, t.plusSeconds(2), null, ExecutionStatus.RUNNING);
        fixture.workLog(running, room.publicId(), "WRITE", "hook:in2", "진행 중에 썼다", "DONE", t.plusSeconds(60));

        FinishedWorkView view = service.list(owner);

        assertThat(view.items()).extracting(FinishedItem::key).containsExactly("task:" + finished.id());
        assertThat(view.items().getFirst().detail().lines())
            .extracting(FinishedLine::kind, FinishedLine::state)
            .containsExactly(
                tuple(FinishedKind.AGENT, FinishedState.DONE),
                tuple(FinishedKind.APPROVAL, FinishedState.DONE));
    }


    @Test
    @DisplayName("범위 첫날 전에 시작해 범위 안에 끝난 맡긴 일은 범위 앞의 쓰기와 승인도 펼친 줄에 담는다. 범위 앞의 따로 줄은 없다")
    void taskStartedBeforeRange() {
        Instant before = FROM.minusSeconds(3600);
        AgentExecution answer = fixture.root(owner, agent, room, before, before.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        AgentExecution delegated = fixture.delegation(answer, agent, before.plusSeconds(1), FROM.plusSeconds(3600),
            ExecutionStatus.SUCCEEDED);
        fixture.workLog(delegated, room.publicId(), "SEND", "hook:early", "Gmail 에서 메일 보내기를 했다", "DONE", before.plusSeconds(60));
        fixture.action(delegated, "notion", "write_page", "WRITE", "SUCCEEDED", before.plusSeconds(100), before.plusSeconds(120));
        fixture.workLog(answer, room.publicId(), "SEND", "hook:old", "범위 앞에 보냈다", "DONE", before.plusSeconds(4));

        FinishedWorkView view = service.list(owner);

        assertThat(view.items()).extracting(FinishedItem::key).containsExactly("task:" + delegated.id());
        assertThat(view.items().getFirst().detail().lines()).extracting(FinishedLine::kind)
            .containsExactly(FinishedKind.AGENT, FinishedKind.APPROVAL);
    }


    @Test
    @DisplayName("사람이 맡긴 일이 끝난 뒤 비서가 결과를 받아 이어서 한 쓰기는 비서가 한 일 줄이다")
    void writeInResultTurn() {
        Instant t = FROM.plusSeconds(6 * 86400);
        AgentExecution answer = fixture.root(owner, agent, room, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        AgentExecution delegated = fixture.delegation(answer, agent, t.plusSeconds(1), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        AgentExecution resultTurn = fixture.root(owner, agent, room, t.plusSeconds(110), t.plusSeconds(130), ExecutionStatus.SUCCEEDED);
        UUID write = fixture.workLog(resultTurn, room.publicId(), "SEND", "hook:r1", "Gmail 에서 메일 보내기를 했다", "DONE",
            t.plusSeconds(120));

        assertThat(service.list(owner).items()).extracting(FinishedItem::key)
            .containsExactly("log:" + write, "task:" + delegated.id());
    }


    @Test
    @DisplayName("지운 대화의 할 일과 쓰기도 나오지만 대화에서 보기 갈 곳이 없다. 다른 사용자의 기록은 나오지 않는다")
    void deletedConversationAndOtherUsers() {
        Instant t = FROM.plusSeconds(5 * 86400);
        Conversation archived = fixture.archive(owner, agent, t);
        AgentExecution old = fixture.root(owner, agent, archived, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        UUID followUp = fixture.followUp(owner, archived, old, "지운 대화의 할 일", "DONE", t.plusSeconds(10));
        UUID write = fixture.workLog(old, archived.publicId(), "SEND", "hook:d1", "보냈다", "DONE", t.plusSeconds(20));
        fixture.delete(archived, t.plusSeconds(30));
        CurrentUser stranger = fixture.user();
        Agent strangerAgent = fixture.agent(stranger, "남의 비서");
        Conversation foreign = fixture.room(stranger, strangerAgent, t);
        AgentExecution foreignAnswer = fixture.root(stranger, strangerAgent, foreign, t, t.plusSeconds(5), ExecutionStatus.SUCCEEDED);
        fixture.delegation(foreignAnswer, strangerAgent, t.plusSeconds(1), t.plusSeconds(100), ExecutionStatus.SUCCEEDED);
        fixture.followUp(stranger, foreign, foreignAnswer, "남의 할 일", "DONE", t.plusSeconds(10));
        fixture.action(foreignAnswer, "gmail", "send_mail", "WRITE", "SUCCEEDED", t.plusSeconds(20), t.plusSeconds(30));
        fixture.workLog(foreignAnswer, foreign.publicId(), "SEND", "hook:f1", "남이 보냈다", "DONE", t.plusSeconds(40));

        FinishedWorkView view = service.list(owner);

        assertThat(view.items()).extracting(FinishedItem::key).containsExactly("log:" + write, "follow-up:" + followUp);
        assertThat(view.items()).allSatisfy(item -> assertThat(item.chat()).isNull());
    }


    private static Map<String, FinishedItem> byKey(FinishedWorkView view) {
        return view.items().stream().collect(Collectors.toMap(FinishedItem::key, Function.identity()));
    }


    private static void assertState(FinishedItem item, FinishedKind kind, FinishedState state) {
        assertThat(item.kind()).isEqualTo(kind);
        assertThat(item.state()).isEqualTo(state);
    }
}

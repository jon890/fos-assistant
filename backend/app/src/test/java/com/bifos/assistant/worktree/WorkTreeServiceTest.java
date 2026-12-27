package com.bifos.assistant.worktree;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.finishedwork.application.service.FinishedWorkService;
import com.bifos.assistant.shared.contract.chat.FinishedItem;
import com.bifos.assistant.orchestration.subtask.application.DelegatedAskOpening;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FinishedWorkFixture;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import com.bifos.assistant.worktree.application.WorkTreeService;
import com.bifos.assistant.shared.contract.agent.WorkTreeColumnView;
import com.bifos.assistant.shared.contract.agent.WorkTreeItem;
import com.bifos.assistant.shared.contract.agent.WorkTreeKindView;
import com.bifos.assistant.shared.contract.agent.WorkTreeStep;
import com.bifos.assistant.shared.contract.agent.WorkTreeView;
import com.bifos.assistant.shared.contract.agent.WorkTreeWaitView;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import java.util.Set;

/**
 * 작업 보드의 대기와 진행 중 열(docs/features/agent/work-tree/spec.md 의 REQ1, REQ2, REQ9, REQ10 서버 부분). 시계는 한국 시각 12월 4일 정오다.
 */
@BackendIntegrationTest
class WorkTreeServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-04T03:00:00Z");
    private static final String ASK = "가게를 골라 주세요.\n<ask>\n<question header=\"가게\">어디서 살까요?</question>\n<option>마트</option>\n"
        + "<option>시장</option>\n</ask>";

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
    WorkTreeService service;

    @Autowired
    FinishedWorkService finishedWork;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    DelegatedAskOpening askOpening;

    @Autowired
    TransactionTemplate transactions;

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
        room = fixture.room(owner, agent, NOW.minusSeconds(30 * 86400));
    }


    @AfterEach
    void tearDown() {
        fixture.cleanup();
    }


    @Test
    @DisplayName("맡긴 일 카드는 돌면 진행 중, 카드 안 승인을 기다리면 대기이고, 카드 안 승인은 따로 작업이 되지 않으며 끝난 카드는 없다")
    void taskCardsByState() {
        AgentExecution first = fixture.root(owner, agent, room, NOW.minusSeconds(3600), NOW.minusSeconds(3590), ExecutionStatus.SUCCEEDED);
        AgentExecution running = fixture.delegation(first, agent, NOW.minusSeconds(3000), null, ExecutionStatus.RUNNING);
        AgentExecution second = fixture.root(owner, agent, room, NOW.minusSeconds(2400), NOW.minusSeconds(2390), ExecutionStatus.SUCCEEDED);
        AgentExecution asking = fixture.delegation(second, agent, NOW.minusSeconds(2000), null, ExecutionStatus.RUNNING);
        UUID inner = fixture.action(asking, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        AgentExecution third = fixture.root(owner, agent, room, NOW.minusSeconds(1800), NOW.minusSeconds(1790), ExecutionStatus.SUCCEEDED);
        AgentExecution done = fixture.delegation(third, agent, NOW.minusSeconds(1700), NOW.minusSeconds(1000), ExecutionStatus.SUCCEEDED);

        WorkTreeView view = service.of(owner);

        assertThat(view.running()).extracting(WorkTreeItem::key, WorkTreeItem::kind).containsExactly(
            tuple("task:" + running.id(), WorkTreeKindView.TASK));
        assertThat(view.running().getFirst().agent().name()).isEqualTo("쇼핑 도우미");
        assertThat(view.running().getFirst().now().waitFor()).isNull();
        assertThat(view.running().getFirst().chat().executionId()).isEqualTo(first.id());
        assertThat(view.running().getFirst().chat().card()).isEqualTo("task:" + running.id());
        assertThat(view.waiting()).extracting(WorkTreeItem::key).containsExactly("task:" + asking.id());
        WorkTreeItem waiting = view.waiting().getFirst();
        assertThat(waiting.column()).isEqualTo(WorkTreeColumnView.WAITING);
        assertThat(waiting.now().waitFor()).isEqualTo(WorkTreeWaitView.APPROVAL);
        assertThat(waiting.steps()).extracting(WorkTreeStep::actionId, WorkTreeStep::state).containsExactly(tuple(inner, "PENDING"));
        assertThat(keys(view)).doesNotContain("approval:" + inner, "task:" + done.id());
    }


    @Test
    @DisplayName("카드 밖 승인은 대화의 묶음 카드와 같은 규칙으로 묶이고, 실행 중은 진행 중, 결과 모름과 실행하지 못한 승인은 확인 전까지 대기다")
    void standaloneApprovals() {
        AgentExecution answer = fixture.root(owner, agent, room, NOW.minusSeconds(600), NOW.minusSeconds(590), ExecutionStatus.SUCCEEDED);
        UUID mailA = fixture.action(answer, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        UUID mailB = fixture.action(answer, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        UUID page = fixture.action(answer, "notion", "write_page", "WRITE", "EXECUTING", NOW.minusSeconds(500), null);
        UUID unknown = fixture.action(answer, "calendar", "add_event", "WRITE", "UNKNOWN", NOW.minusSeconds(480), NOW.minusSeconds(470));
        UUID knownUnknown = fixture.action(answer, "calendar", "move_event", "WRITE", "UNKNOWN", NOW.minusSeconds(480),
            NOW.minusSeconds(470));
        fixture.acknowledge(knownUnknown, NOW.minusSeconds(400));
        UUID lostA = fixture.action(answer, "drive", "upload", "WRITE", "REJECTED", NOW.minusSeconds(460), null);
        fixture.refuse(lostA, "not_executable", null);
        UUID lostB = fixture.action(answer, "drive", "upload", "WRITE", "REJECTED", NOW.minusSeconds(455), null);
        fixture.refuse(lostB, "not_executable", null);
        UUID denied = fixture.action(answer, "drive", "upload", "WRITE", "REJECTED", NOW.minusSeconds(450), null);
        fixture.refuse(denied, "policy_denied", null);
        UUID closed = fixture.action(answer, "drive", "delete", "WRITE", "REJECTED", NOW.minusSeconds(440), null);
        fixture.refuse(closed, "not_executable", NOW.minusSeconds(300));
        fixture.action(answer, "drive", "rename", "WRITE", "REJECTED", NOW.minusSeconds(430), null);
        UUID replaced = fixture.action(answer, "drive", "copy", "WRITE", "REJECTED", NOW.minusSeconds(420), null);
        fixture.refuse(replaced, "replaced", null);

        WorkTreeView view = service.of(owner);
        Map<String, WorkTreeItem> items = byKey(view);

        assertThat(keys(view)).containsExactlyInAnyOrder("approvals:" + mailA, "approval:" + unknown, "approvals:" + lostA,
            "approval:" + denied, "approval:" + page);
        assertThat(view.running()).extracting(WorkTreeItem::key).containsExactly("approval:" + page);
        assertThat(items.get("approvals:" + mailA).steps()).extracting(WorkTreeStep::actionId).containsExactly(mailA, mailB);
        assertThat(items.get("approvals:" + mailA).now().waitFor()).isEqualTo(WorkTreeWaitView.APPROVAL);
        assertThat(items.get("approvals:" + mailA).chat().executionId()).isEqualTo(answer.id());
        assertThat(items.get("approvals:" + lostA).now().refusal()).isEqualTo("not_executable");
        assertThat(items.get("approvals:" + lostA).steps()).extracting(WorkTreeStep::refusal, WorkTreeStep::retry)
            .containsExactly(tuple("not_executable", true), tuple("not_executable", true));
        assertThat(items.get("approval:" + denied).now().refusal()).isEqualTo("policy_denied");
        assertThat(items.get("approval:" + unknown).column()).isEqualTo(WorkTreeColumnView.WAITING);
    }


    @Test
    @DisplayName("승인과 넘기기는 대화를 가리지 않는다. 점검 대화와 보관함 대화는 elsewhere 이고 갈 곳이 없으며, 지운 대화의 줄과 남의 줄은 없다")
    void conversationsAndOwners() {
        Conversation check = fixture.checkRun(owner, agent, NOW.minusSeconds(3600));
        AgentExecution checkRun = fixture.root(owner, agent, check, NOW.minusSeconds(3600), NOW.minusSeconds(3590), ExecutionStatus.SUCCEEDED);
        fixture.unattended(checkRun);
        UUID checkApproval = fixture.action(checkRun, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        UUID checkLogin = fixture.handoff(checkRun, NOW.minusSeconds(3500), null, null);
        Conversation archive = fixture.archive(owner, agent, NOW.minusSeconds(7200));
        AgentExecution archived = fixture.root(owner, agent, archive, NOW.minusSeconds(7200), NOW.minusSeconds(7190),
            ExecutionStatus.SUCCEEDED);
        UUID archiveApproval = fixture.action(archived, "notion", "write_page", "WRITE", "PENDING", null, null);
        Conversation gone = fixture.archive(owner, agent, NOW.minusSeconds(7200));
        AgentExecution goneRun = fixture.root(owner, agent, gone, NOW.minusSeconds(7200), NOW.minusSeconds(7190), ExecutionStatus.SUCCEEDED);
        fixture.action(goneRun, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        fixture.delete(gone, NOW.minusSeconds(100));
        CurrentUser stranger = fixture.user();
        Conversation strangerRoom = fixture.room(stranger, agent, NOW.minusSeconds(7200));
        AgentExecution strangerRun = fixture.root(stranger, agent, strangerRoom, NOW.minusSeconds(600), NOW.minusSeconds(590),
            ExecutionStatus.SUCCEEDED);
        UUID strangerApproval = fixture.action(strangerRun, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        UUID strangerFollowUp = fixture.followUp(stranger, null, null, "남의 할 일", "OPEN", null);

        WorkTreeView view = service.of(owner);
        Map<String, WorkTreeItem> items = byKey(view);

        assertThat(keys(view)).containsExactlyInAnyOrder("approval:" + checkApproval, "handoff:" + checkLogin,
            "approval:" + archiveApproval);
        assertThat(items.get("approval:" + checkApproval).elsewhere()).isTrue();
        assertThat(items.get("approval:" + checkApproval).chat()).isNull();
        assertThat(items.get("approval:" + archiveApproval).elsewhere()).isTrue();
        WorkTreeItem login = items.get("handoff:" + checkLogin);
        assertThat(login.kind()).isEqualTo(WorkTreeKindView.HANDOFF);
        assertThat(login.title()).isEqualTo("naver-shopping");
        assertThat(login.now().waitFor()).isEqualTo(WorkTreeWaitView.HANDOFF);
        assertThat(login.now().need()).isEqualTo("login");
        assertThat(keys(service.of(stranger))).containsExactly("approval:" + strangerApproval, "follow-up:" + strangerFollowUp);
    }


    @Test
    @DisplayName("예약 작업이 맡긴 일의 승인은 카드에 들지 않고 따로 대기 승인이며, 기본 대화 turn 의 열린 로그인 넘기기는 그 turn 카드의 넘기기 대기다")
    void unattendedCardAndRoomHandoff() {
        AgentExecution scheduled = fixture.root(owner, agent, room, NOW.minusSeconds(3600), NOW.minusSeconds(3590), ExecutionStatus.SUCCEEDED);
        fixture.unattended(scheduled);
        AgentExecution scheduledChild = fixture.delegation(scheduled, agent, NOW.minusSeconds(3500), null, ExecutionStatus.RUNNING);
        UUID scheduledApproval = fixture.action(scheduledChild, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        AgentExecution turn = fixture.root(owner, agent, room, NOW.minusSeconds(600), NOW.minusSeconds(590), ExecutionStatus.SUCCEEDED);
        UUID login = fixture.handoff(turn, NOW.minusSeconds(595), null, null);

        WorkTreeView view = service.of(owner);

        assertThat(keys(view)).containsExactlyInAnyOrder("approval:" + scheduledApproval, "task:" + turn.id());
        WorkTreeItem card = byKey(view).get("task:" + turn.id());
        assertThat(card.column()).isEqualTo(WorkTreeColumnView.WAITING);
        assertThat(card.now().waitFor()).isEqualTo(WorkTreeWaitView.HANDOFF);
        assertThat(card.now().need()).isEqualTo("login");
        assertThat(card.now().label()).isEqualTo("naver-shopping");
        assertThat(card.steps()).extracting(WorkTreeStep::actionId, WorkTreeStep::state).containsExactly(tuple(login, "OPEN"));
    }


    @Test
    @DisplayName("대기 열은 사람이 답할 작업을 최근 것부터 두고 그 뒤 열린 할 일을 기한 이른 것부터(기한 없는 것은 뒤) 둔다. 받기 전 제안은 없다")
    void waitingOrder() {
        UUID later = fixture.followUp(owner, null, null, "모레 할 일", "OPEN", null);
        UUID sooner = fixture.followUp(owner, null, null, "내일 할 일", "OPEN", null);
        UUID undated = fixture.followUp(owner, null, null, "언젠가", "OPEN", null);
        fixture.followUp(owner, null, null, "받기 전 제안", "PROPOSED", null);
        due(later, NOW.plusSeconds(2 * 86400));
        due(sooner, NOW.plusSeconds(86400));
        AgentExecution older = fixture.root(owner, agent, room, NOW.minusSeconds(900), NOW.minusSeconds(890), ExecutionStatus.SUCCEEDED);
        UUID olderApproval = fixture.action(older, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        AgentExecution newer = fixture.root(owner, agent, room, NOW.minusSeconds(300), NOW.minusSeconds(290), ExecutionStatus.SUCCEEDED);
        UUID newerApproval = fixture.action(newer, "notion", "write_page", "WRITE", "PENDING", null, null);

        WorkTreeView view = service.of(owner);

        assertThat(view.waiting()).extracting(WorkTreeItem::key).containsExactly("approval:" + newerApproval, "approval:" + olderApproval,
            "follow-up:" + sooner, "follow-up:" + later, "follow-up:" + undated);
        assertThat(byKey(view).get("follow-up:" + sooner).now().dueAt()).isEqualTo(NOW.plusSeconds(86400));
        assertThat(byKey(view).get("follow-up:" + sooner).now().waitFor()).isEqualTo(WorkTreeWaitView.FOLLOW_UP);
    }


    @Test
    @DisplayName("기본 대화에서 24시간 안에 저장된 답의 답하지 않은 선택 카드는 대기이고, 답했거나 24시간이 지난 카드는 없다")
    void openAsks() {
        AgentExecution old = fixture.root(owner, agent, room, NOW.minusSeconds(26 * 3600), NOW.minusSeconds(26 * 3600 - 10),
            ExecutionStatus.SUCCEEDED);
        fixture.answer(room, old, ASK, NOW.minusSeconds(26 * 3600 - 5));
        fixture.said(room, owner, "이건 나중에", NOW.minusSeconds(25 * 3600));
        AgentExecution answered = fixture.root(owner, agent, room, NOW.minusSeconds(7200), NOW.minusSeconds(7190), ExecutionStatus.SUCCEEDED);
        fixture.answer(room, answered, ASK, NOW.minusSeconds(7195));
        fixture.said(room, owner, "가게: 시장", NOW.minusSeconds(7000));
        AgentExecution open = fixture.root(owner, agent, room, NOW.minusSeconds(3600), NOW.minusSeconds(3590), ExecutionStatus.SUCCEEDED);
        Long openAnswer = fixture.answer(room, open, ASK, NOW.minusSeconds(3595)).id();

        WorkTreeView view = service.of(owner);

        assertThat(keys(view)).containsExactly("ask:" + openAnswer);
        WorkTreeItem ask = view.waiting().getFirst();
        assertThat(ask.kind()).isEqualTo(WorkTreeKindView.ASK);
        assertThat(ask.title()).isEqualTo("어디서 살까요?");
        assertThat(ask.now().waitFor()).isEqualTo(WorkTreeWaitView.ASK);
        assertThat(ask.steps()).extracting(WorkTreeStep::title, WorkTreeStep::text).containsExactly(tuple("가게", "어디서 살까요?"));
        assertThat(ask.chat().conversationId()).isEqualTo(room.publicId());
    }


    @Test
    @DisplayName("끝난 맡긴 일에 확인하지 않은 실행하지 못한 승인이 남으면 대기의 실패이고 완료한 일에 없으며, 확인하면 대기에서 빠지고 완료한 일에 든다")
    void endedCardWithRefusal() {
        AgentExecution answer = fixture.root(owner, agent, room, NOW.minusSeconds(3600), NOW.minusSeconds(3590), ExecutionStatus.SUCCEEDED);
        AgentExecution done = fixture.delegation(answer, agent, NOW.minusSeconds(3500), NOW.minusSeconds(3000), ExecutionStatus.SUCCEEDED);
        UUID refused = fixture.action(done, "gmail", "send_mail", "WRITE", "REJECTED", NOW.minusSeconds(3200), null);
        fixture.refuse(refused, "hidden_args", null);

        WorkTreeView view = service.of(owner);

        assertThat(keys(view)).containsExactly("task:" + done.id());
        WorkTreeItem card = view.waiting().getFirst();
        assertThat(card.ended()).isTrue();
        assertThat(card.now().waitFor()).isEqualTo(WorkTreeWaitView.APPROVAL);
        assertThat(card.now().refusal()).isEqualTo("hidden_args");
        assertThat(card.steps()).extracting(WorkTreeStep::actionId, WorkTreeStep::refusal, WorkTreeStep::retry)
            .containsExactly(tuple(refused, "hidden_args", true));
        assertThat(finishedWork.list(owner, null).items()).extracting(FinishedItem::key).doesNotContain("task:" + done.id());

        fixture.refuse(refused, "hidden_args", NOW.minusSeconds(10));

        assertThat(keys(service.of(owner))).isEmpty();
        assertThat(finishedWork.list(owner, null).items()).extracting(FinishedItem::key).contains("task:" + done.id());
    }


    @Test
    @DisplayName("돌고 있는 맡긴 일 카드 안의 실행하지 못한 승인은 확인 전에는 다시 시도 없는 실패 단계이고, 확인하면 실패가 아닌 단계로 남는다")
    void runningCardAcknowledgedRefusal() {
        AgentExecution answer = fixture.root(owner, agent, room, NOW.minusSeconds(3600), NOW.minusSeconds(3590), ExecutionStatus.SUCCEEDED);
        AgentExecution running = fixture.delegation(answer, agent, NOW.minusSeconds(3500), null, ExecutionStatus.RUNNING);
        UUID refused = fixture.action(running, "gmail", "send_mail", "WRITE", "REJECTED", NOW.minusSeconds(3200), null);
        fixture.refuse(refused, "not_executable", null);

        assertThat(steps(running)).extracting(WorkTreeStep::actionId, WorkTreeStep::refusal, WorkTreeStep::retry)
            .containsExactly(tuple(refused, "not_executable", false));

        fixture.refuse(refused, "not_executable", NOW.minusSeconds(10));

        assertThat(steps(running)).extracting(WorkTreeStep::actionId, WorkTreeStep::refusal, WorkTreeStep::retry)
            .containsExactly(tuple(refused, null, false));
    }


    private List<WorkTreeStep> steps(AgentExecution card) {
        WorkTreeView view = service.of(owner);
        return Stream.concat(view.waiting().stream(), view.running().stream())
            .filter(item -> item.key().equals("task:" + card.id()))
            .findFirst()
            .orElseThrow()
            .steps();
    }


    @Test
    @DisplayName("큰 작업은 하위 작업 하나가 질문을 기다리면 대기이고, 끝난 수와 전체 수, 하위 작업 줄마다 이름과 질문을 갖으며, 실행하지 못한 승인은 그 하위 작업이 끝났을 때만 다시 시도할 수 있다")
    void workCard() {
        AgentExecution answer = fixture.root(owner, agent, room, NOW.minusSeconds(7200), NOW.minusSeconds(7190), ExecutionStatus.SUCCEEDED);
        DelegatedSubtask search = subtask(null, 0, answer, "검색", "SUCCEEDED");
        // 질문을 올린 하위 작업은 사람 손 대기(PAUSED)다
        DelegatedSubtask compare = subtask(search.id(), 1, answer, "비교", "PAUSED");
        subtask(search.id(), 2, answer, "주문", "WAITING");
        AgentExecution searchRun = run(answer, search, NOW.minusSeconds(7000), NOW.minusSeconds(6000), ExecutionStatus.SUCCEEDED);
        AgentExecution compareRun = run(answer, compare, NOW.minusSeconds(5000), null, ExecutionStatus.RUNNING);
        UUID doneRefusal = fixture.action(searchRun, "drive", "upload", "WRITE", "REJECTED", NOW.minusSeconds(6500), null);
        fixture.refuse(doneRefusal, "not_executable", null);
        UUID runningRefusal = fixture.action(compareRun, "drive", "rename", "WRITE", "REJECTED", NOW.minusSeconds(4500), null);
        fixture.refuse(runningRefusal, "not_executable", null);
        transactions.executeWithoutResult(status -> askOpening.open(compareRun.id(), AskContent.of(List.of(
            new AskContent.Question("가게", "어디서 살까요?", "두 곳 값이 같아요", false, List.of(), null)))));

        WorkTreeView view = service.of(owner);

        assertThat(keys(view)).containsExactly("work:" + search.id());
        WorkTreeItem work = view.waiting().getFirst();
        assertThat(work.title()).isEqualTo("이사 준비");
        assertThat(work.now().waitFor()).isEqualTo(WorkTreeWaitView.ASK);
        assertThat(work.now().label()).isEqualTo("비교");
        assertThat(work.now().done()).isEqualTo(1);
        assertThat(work.now().total()).isEqualTo(3);
        assertThat(work.steps()).extracting(WorkTreeStep::title, WorkTreeStep::actionId, WorkTreeStep::refusal, WorkTreeStep::retry,
            WorkTreeStep::question)
            .containsExactly(tuple("검색", doneRefusal, "not_executable", true, null),
                tuple("비교", runningRefusal, "not_executable", false, "어디서 살까요?"),
                tuple("주문", null, null, false, null));
        assertThat(keys(view)).doesNotContain("approval:" + doneRefusal, "approval:" + runningRefusal);
    }


    @Test
    @DisplayName("실행이 끝났어도 넘기기가 열린 카드 밖 승인은 대기의 넘기기이고 완료한 일에 없으며, 넘기기를 닫으면 대기에서 빠지고 완료한 일에 든다")
    void succeededApprovalWithOpenHandoff() {
        Conversation check = fixture.checkRun(owner, agent, NOW.minusSeconds(3600));
        AgentExecution checkRun = fixture.root(owner, agent, check, NOW.minusSeconds(3600), NOW.minusSeconds(3590), ExecutionStatus.SUCCEEDED);
        UUID paid = fixture.action(checkRun, "shop", "checkout", "WRITE", "SUCCEEDED", NOW.minusSeconds(3500), NOW.minusSeconds(3400));
        fixture.handoffOn(paid, NOW.minusSeconds(3400), null);

        WorkTreeView view = service.of(owner);

        assertThat(keys(view)).containsExactly("approval:" + paid);
        assertThat(view.waiting().getFirst().now().waitFor()).isEqualTo(WorkTreeWaitView.HANDOFF);
        assertThat(view.waiting().getFirst().now().need()).isEqualTo("login");
        assertThat(finishedWork.list(owner, null).items()).extracting(FinishedItem::key).doesNotContain("approval:" + paid);

        fixture.handoffOn(paid, NOW.minusSeconds(3400), NOW.minusSeconds(60));

        assertThat(keys(service.of(owner))).isEmpty();
        assertThat(finishedWork.list(owner, null).items()).extracting(FinishedItem::key).contains("approval:" + paid);
    }


    @Test
    @DisplayName("카드 밖 실행하지 못한 승인 한 건은 단계 목록이 비어도 now.retry 로 다시 시도 여부를 주고, 정책이 막은 것은 거짓이다")
    void singleRefusalRetry() {
        AgentExecution answer = fixture.root(owner, agent, room, NOW.minusSeconds(600), NOW.minusSeconds(590), ExecutionStatus.SUCCEEDED);
        UUID lost = fixture.action(answer, "drive", "upload", "WRITE", "REJECTED", NOW.minusSeconds(500), null);
        fixture.refuse(lost, "connection_changed", null);
        UUID denied = fixture.action(answer, "drive", "delete", "WRITE", "REJECTED", NOW.minusSeconds(400), null);
        fixture.refuse(denied, "policy_denied", null);

        Map<String, WorkTreeItem> items = byKey(service.of(owner));

        assertThat(items.get("approval:" + lost).steps()).isEmpty();
        assertThat(items.get("approval:" + lost).now().retry()).isTrue();
        assertThat(items.get("approval:" + denied).now().retry()).isFalse();
    }


    @Test
    @DisplayName("결과를 전하는 turn 이 넘긴 실행이 묶인 맡긴 일 카드는 빠지고, 그 카드 안의 승인도 따로 작업이 되지 않는다")
    void excludesDeliveredCards() {
        AgentExecution first = fixture.root(owner, agent, room, NOW.minusSeconds(3600), NOW.minusSeconds(3590), ExecutionStatus.SUCCEEDED);
        AgentExecution delivered = fixture.delegation(first, agent, NOW.minusSeconds(3000), null, ExecutionStatus.RUNNING);
        UUID inner = fixture.action(delivered, "gmail", "send_mail", "WRITE", "PENDING", null, null);
        AgentExecution second = fixture.root(owner, agent, room, NOW.minusSeconds(2400), NOW.minusSeconds(2390), ExecutionStatus.SUCCEEDED);
        AgentExecution other = fixture.delegation(second, agent, NOW.minusSeconds(2000), null, ExecutionStatus.RUNNING);

        WorkTreeView view = service.of(owner, Set.of(delivered.id()));

        assertThat(keys(view)).containsExactly("task:" + other.id()).doesNotContain("approval:" + inner);
        assertThat(keys(service.of(owner))).contains("task:" + delivered.id(), "task:" + other.id());
    }


    private DelegatedSubtask subtask(Long workId, int seq, AgentExecution origin, String name, String status) {
        DelegatedSubtask line = subtasks.save(DelegatedSubtask.waiting(workId, seq, "work-tree-" + UUID.randomUUID(), owner.id(), room.id(),
            origin.id(), null, agent.id(), name, name + " 해 줘", List.of(), "fos-" + UUID.randomUUID(), "이사 준비",
            NOW.minusSeconds(7100)));
        jdbc.update("UPDATE delegated_subtask SET work_id = ?, status = ? WHERE id = ?", workId == null ? line.id() : workId, status, line.id());
        return line;
    }


    private AgentExecution run(AgentExecution origin, DelegatedSubtask line, Instant startedAt, Instant finishedAt, ExecutionStatus status) {
        AgentExecution run = fixture.delegation(origin, agent, startedAt, finishedAt, status);
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", line.id(), run.id());
        return run;
    }


    private void due(UUID followUp, Instant at) {
        jdbc.update("UPDATE follow_up SET due_at = ? WHERE public_id = ?", Timestamp.from(at), FinishedWorkFixture.bytes(followUp));
    }


    private static List<String> keys(WorkTreeView view) {
        return Stream.concat(view.waiting().stream(), view.running().stream()).map(WorkTreeItem::key).toList();
    }


    private static Map<String, WorkTreeItem> byKey(WorkTreeView view) {
        return Stream.concat(view.waiting().stream(), view.running().stream())
            .collect(Collectors.toMap(WorkTreeItem::key, Function.identity()));
    }
}

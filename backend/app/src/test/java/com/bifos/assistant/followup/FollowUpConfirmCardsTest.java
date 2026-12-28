package com.bifos.assistant.followup;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.followup.application.service.FollowUpProgress;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.application.ReactionLedger;
import com.bifos.assistant.feedback.application.dto.ControlEntry;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.followup.application.ClosedFollowUps;
import com.bifos.assistant.followup.application.FollowUpChatStarts;
import com.bifos.assistant.followup.application.FollowUpConfirmCards;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.FollowUpStarts;
import com.bifos.assistant.followup.application.RoomFollowUps;
import com.bifos.assistant.followup.application.dto.ClosedFollowUp;
import com.bifos.assistant.followup.application.dto.ConfirmCard;
import com.bifos.assistant.followup.application.dto.ConfirmCardOutcome;
import com.bifos.assistant.followup.application.dto.ConfirmCardState;
import com.bifos.assistant.followup.application.dto.FollowUpPatch;
import com.bifos.assistant.followup.application.dto.FollowUpSnapshot;
import com.bifos.assistant.followup.application.dto.NewFollowUp;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.followup.presentation.ConversationFollowUpController;
import com.bifos.assistant.followup.presentation.FollowUpController;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ChatResponseContract;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 할 일 끝내기 확인 카드의 저장, 목록, 그대로 둠을 본다(docs/features/proactive/follow-up-confirm-card/design.md 의 「카드 저장」,
 * 「카드 상태」, 「API」).
 */
@BackendIntegrationTest
class FollowUpConfirmCardsTest {

    private static final Instant NOW = Instant.parse("2026-12-09T09:00:00Z");
    private static final int LIMIT = 10;
    private static final String LIST = "/api/v1/chat/conversations/{conversationId}/follow-up-confirms";
    private static final String KEEP = "/api/v1/follow-ups/{id}/confirms/{answerExecutionId}/keep";

    @Autowired
    TestClock clock;

    @Autowired
    FollowUpConfirmCards cards;

    @Autowired
    FollowUpService followUps;

    @Autowired
    FollowUpChatStarts chatStarts;

    @Autowired
    FollowUpRepository followUpRows;

    @Autowired
    RoomFollowUps roomFollowUps;

    @Autowired
    ClosedFollowUps closedFollowUps;

    @Autowired
    ReactionLedger ledger;

    @Autowired
    DecisionFeedbackRecorder feedback;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    JdbcTemplate jdbc;

    private final AtomicReference<CurrentUser> requester = new AtomicReference<>();
    private CurrentUser owner;
    private Agent agent;
    private Conversation room;
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        clock.set(NOW);
        owner = member();
        requester.set(owner);
        agent = agentOf(owner);
        room = conversations.save(Conversation.startedForRoom(owner.id(), "대화방", agent.id(), NOW));
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenAnswer(invocation -> requester.get());
        mvc = MockMvcBuilders.standaloneSetup(
            new ConversationFollowUpController(roomFollowUps, cards, mock(FollowUpChatStarts.class), mock(FollowUpProgress.class), currentUser),
            new FollowUpController(followUps, cards, mock(FollowUpStarts.class), mock(FollowUpChatStarts.class), mock(FollowUpProgress.class), currentUser))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(ChatResponseContract.matches())
            .build();
    }


    @Test
    @DisplayName("카드 상태는 할 일 상태를 따른다. 끝냄은 DONE, 그만둠은 DROPPED, 그대로 둠은 KEPT, 누르지 않음은 ASK, 지운 할 일은 MISSING 이다")
    void followsFollowUpState() throws Exception {
        AgentExecution answer = root(room);
        FollowUpSnapshot ask = open("우산 챙기기");
        FollowUpSnapshot kept = open("병원 예약");
        FollowUpSnapshot done = open("택배 찾기");
        FollowUpSnapshot dropped = open("세금 내기");
        FollowUpSnapshot missing = open("우유 사기");
        List.of(ask, kept, done, dropped, missing).forEach(row -> assertThat(show(answer, row)).isEqualTo(ConfirmCardOutcome.SHOWN));

        mvc.perform(post(KEEP, kept.publicId(), answer.id()))
            .andExpect(matchesContract("proactive"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.state").value("KEPT"));
        mvc.perform(post("/api/v1/follow-ups/{id}/done", done.publicId())).andExpect(status().isOk());
        followUps.drop(owner, dropped.publicId());
        delete(missing);

        mvc.perform(get(LIST, room.publicId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(5))
            .andExpect(jsonPath("$[4].title").doesNotExist());
        assertThat(cards.list(owner, room.publicId()))
            .extracting(ConfirmCard::followUpId, ConfirmCard::answerExecutionId, ConfirmCard::state, ConfirmCard::title)
            .containsExactly(
                tuple(ask.publicId(), answer.id(), ConfirmCardState.ASK, "우산 챙기기"),
                tuple(kept.publicId(), answer.id(), ConfirmCardState.KEPT, "병원 예약"),
                tuple(done.publicId(), answer.id(), ConfirmCardState.DONE, "택배 찾기"),
                tuple(dropped.publicId(), answer.id(), ConfirmCardState.DROPPED, "세금 내기"),
                tuple(missing.publicId(), answer.id(), ConfirmCardState.MISSING, null));
        assertThat(closedFollowUps.between(owner.id(), NOW.minus(Duration.ofDays(1)), NOW.plus(Duration.ofDays(1))))
            .as("카드의 끝냄은 할 일 끝냄 API 라 완료한 일에 누른 시각으로 있다")
            .filteredOn(row -> row.publicId().equals(done.publicId()))
            .extracting(ClosedFollowUp::closedAt)
            .containsExactly(NOW);
    }


    @Test
    @DisplayName("그대로 둠 뒤 할 일을 그만두면 카드는 DROPPED 다. 할 일 상태가 그대로 둠보다 앞선다")
    void followUpStateWinsOverKeep() {
        AgentExecution answer = root(room);
        FollowUpSnapshot row = open("병원 예약");
        show(answer, row);
        cards.keep(owner, row.publicId(), answer.id());

        followUps.drop(owner, row.publicId());

        assertThat(cards.list(owner, room.publicId())).extracting(ConfirmCard::state).containsExactly(ConfirmCardState.DROPPED);
    }


    @Test
    @DisplayName("대화에서 내린 제안을 되돌리면 카드는 MISSING 이 아니라 UNDONE 이고, 되돌린 제안을 거절해도 그대로다. 줄이 정말 지워지면 MISSING 이다")
    void tellsUndoneSuggestionFromDeletedFollowUp() throws Exception {
        AgentExecution answer = root(room);
        String title = "책 반납을 알려 드릴까요?";
        UUID id = followUpRows.save(FollowUp.proposed(
            owner.id(), room.id(), answer.id(), title, FollowUpService.titleKey(title), null, false, NOW)).publicId();
        FollowUpSnapshot row = chatStarts.start(owner, room.id(), answer.id(), id).orElseThrow();
        assertThat(show(answer, row)).isEqualTo(ConfirmCardOutcome.SHOWN);

        chatStarts.undo(owner, id, answer.id());

        mvc.perform(get(LIST, room.publicId()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].state").value("UNDONE"))
            .andExpect(jsonPath("$[0].title").value(title));
        followUps.reject(owner, id);
        assertThat(cards.list(owner, room.publicId())).extracting(ConfirmCard::state).containsExactly(ConfirmCardState.UNDONE);
        delete(row);
        assertThat(cards.list(owner, room.publicId())).extracting(ConfirmCard::state).containsExactly(ConfirmCardState.MISSING);
    }


    @Test
    @DisplayName("카드의 제목과 기한은 읽는 때의 할 일 값이라, 카드가 생긴 뒤 할 일을 고치면 고친 값이 보인다")
    void readsCurrentTitleAndDueAt() {
        AgentExecution answer = root(room);
        FollowUpSnapshot row = open("우산 챙기기");
        show(answer, row);
        Instant due = Instant.parse("2026-12-10T09:00:00Z");

        followUps.update(owner, row.publicId(), new FollowUpPatch("장우산 챙기기", true, due, null));

        assertThat(cards.list(owner, room.publicId()))
            .extracting(ConfirmCard::title, ConfirmCard::dueAt)
            .containsExactly(tuple("장우산 챙기기", due));
    }


    @Test
    @DisplayName("그대로 둠은 카드가 없거나 할 일이 지워졌으면 404, 할 일이 끝났으면 409 이고, 두 번 눌러도 사건은 한 줄이다")
    void keepRejectsMissingAndClosed() throws Exception {
        AgentExecution answer = root(room);
        FollowUpSnapshot kept = open("병원 예약");
        FollowUpSnapshot done = open("택배 찾기");
        FollowUpSnapshot deleted = open("우유 사기");
        FollowUpSnapshot noCard = open("세금 내기");
        List.of(kept, done, deleted).forEach(row -> show(answer, row));
        followUps.done(owner, done.publicId());
        delete(deleted);

        mvc.perform(post(KEEP, noCard.publicId(), answer.id()))
            .andExpect(matchesContract("proactive"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("FOLLOW_UP_NOT_FOUND"));
        mvc.perform(post(KEEP, kept.publicId(), answer.id() + 1)).andExpect(status().isNotFound());
        mvc.perform(post(KEEP, deleted.publicId(), answer.id())).andExpect(status().isNotFound());
        mvc.perform(post(KEEP, done.publicId(), answer.id()))
            .andExpect(matchesContract("proactive"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("FOLLOW_UP_STATE_CONFLICT"));
        mvc.perform(post(KEEP, kept.publicId(), answer.id())).andExpect(status().isOk());
        mvc.perform(post(KEEP, kept.publicId(), answer.id())).andExpect(status().isOk());

        assertThat(eventTypes()).filteredOn("DISMISSED"::equals).hasSize(1);
        assertThat(jdbc.queryForObject(
            "SELECT conversation_id FROM decision_feedback_event WHERE user_id = ? AND event_type = 'DISMISSED'", Long.class, owner.id()))
                .as("그대로 둠도 카드가 생긴 대화에 묶인다")
                .isEqualTo(room.id());
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("같은 카드의 그대로 둠을 나란히 눌러도 모두 KEPT 로 성공하고 사건은 한 줄이다")
    void keepsConcurrentPressesIdempotent() throws Exception {
        AgentExecution answer = root(room);
        FollowUpSnapshot row = open("병원 예약");
        show(answer, row);
        int callers = 4;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        List<ConfirmCard> results = new ArrayList<>();
        try {
            List<Future<ConfirmCard>> futures = new ArrayList<>();
            for (int index = 0; index < callers; index++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return cards.keep(owner, row.publicId(), answer.id());
                }));
            }
            start.countDown();
            for (Future<ConfirmCard> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(results).extracting(ConfirmCard::state).containsOnly(ConfirmCardState.KEPT);
        assertThat(eventTypes()).filteredOn("DISMISSED"::equals).hasSize(1);
    }


    @Test
    @DisplayName("남의 대화의 카드 목록은 없는 대화와 같은 404 이고, 남의 카드를 그대로 두려 하면 404 다")
    void hidesOthersCards() throws Exception {
        AgentExecution answer = root(room);
        FollowUpSnapshot row = open("우산 챙기기");
        show(answer, row);

        requester.set(member());

        mvc.perform(get(LIST, room.publicId()))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.code").value("CONVERSATION_NOT_FOUND"));
        mvc.perform(post(KEEP, row.publicId(), answer.id())).andExpect(status().isNotFound());
        assertThat(cards.list(owner, room.publicId())).extracting(ConfirmCard::state).containsExactly(ConfirmCardState.ASK);
    }


    @Test
    @DisplayName("같은 답의 같은 할 일과, 같은 대화에 누르지 않은 카드가 있는 할 일은 새 카드를 만들지 않는다. 그대로 둔 뒤의 다른 답은 새 카드를 만든다")
    void keepsOneCardPerFollowUp() {
        AgentExecution first = root(room);
        AgentExecution second = root(room);
        AgentExecution third = root(room);
        FollowUpSnapshot row = open("우산 챙기기");

        assertThat(show(first, row)).isEqualTo(ConfirmCardOutcome.SHOWN);
        assertThat(show(first, row)).as("같은 답의 같은 할 일").isEqualTo(ConfirmCardOutcome.EXISTS);
        assertThat(show(second, row)).as("같은 대화의 누르지 않은 카드").isEqualTo(ConfirmCardOutcome.EXISTS);
        cards.keep(owner, row.publicId(), first.id());
        assertThat(show(first, row)).as("그대로 둔 뒤에도 같은 답의 같은 할 일은 한 장").isEqualTo(ConfirmCardOutcome.EXISTS);
        assertThat(show(third, row)).as("그대로 둔 뒤 다시 부탁한 답").isEqualTo(ConfirmCardOutcome.SHOWN);

        assertThat(cards.list(owner, room.publicId()))
            .extracting(ConfirmCard::answerExecutionId, ConfirmCard::state)
            .containsExactly(tuple(first.id(), ConfirmCardState.KEPT), tuple(third.id(), ConfirmCardState.ASK));
    }


    @Test
    @DisplayName("한 답의 카드는 상한까지만 생기고, 그대로 둠 사건은 상한 수에 들지 않으며, 다른 답은 따로 센다")
    void capsCardsPerAnswer() {
        AgentExecution answer = root(room);
        List<FollowUpSnapshot> rows = new ArrayList<>();
        for (int index = 0; index <= LIMIT; index++) {
            rows.add(open("할 일 " + index));
        }
        for (int index = 0; index < LIMIT; index++) {
            assertThat(show(answer, rows.get(index))).isEqualTo(ConfirmCardOutcome.SHOWN);
        }
        FollowUpSnapshot over = rows.get(LIMIT);

        assertThat(show(answer, over)).isEqualTo(ConfirmCardOutcome.TOO_MANY);
        cards.keep(owner, rows.getFirst().publicId(), answer.id());
        assertThat(show(answer, over)).as("그대로 둠은 세지 않는다").isEqualTo(ConfirmCardOutcome.TOO_MANY);
        assertThat(show(root(room), over)).isEqualTo(ConfirmCardOutcome.SHOWN);
    }


    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @Test
    @DisplayName("한 답이 상한보다 많은 할 일의 카드를 나란히 만들어도 상한 수만큼만 생긴다")
    void capsConcurrentCards() throws Exception {
        AgentExecution answer = root(room);
        int callers = LIMIT + 3;
        List<FollowUpSnapshot> rows = new ArrayList<>();
        for (int index = 0; index < callers; index++) {
            rows.add(open("나란한 할 일 " + index));
        }
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(callers);
        List<ConfirmCardOutcome> outcomes = new ArrayList<>();
        try {
            List<Future<ConfirmCardOutcome>> results = new ArrayList<>();
            for (FollowUpSnapshot row : rows) {
                results.add(pool.submit(() -> {
                    start.await();
                    return show(answer, row);
                }));
            }
            start.countDown();
            for (Future<ConfirmCardOutcome> result : results) {
                outcomes.add(result.get(30, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(outcomes).filteredOn(ConfirmCardOutcome.SHOWN::equals).hasSize(LIMIT);
        assertThat(outcomes).filteredOn(ConfirmCardOutcome.TOO_MANY::equals).hasSize(callers - LIMIT);
        assertThat(eventTypes()).filteredOn("SURFACED"::equals).hasSize(LIMIT);
    }


    @Test
    @DisplayName("도구가 할 일을 찾은 뒤 잠금 전에 할 일 화면에서 끝냈으면 카드를 만들지 않고 NOT_OPEN 이다")
    void skipsFollowUpClosedBeforeLock() {
        AgentExecution answer = root(room);
        FollowUpSnapshot row = open("우산 챙기기");
        followUps.done(owner, row.publicId());

        assertThat(show(answer, row)).isEqualTo(ConfirmCardOutcome.NOT_OPEN);
        assertThat(eventTypes()).isEmpty();
    }


    @Test
    @DisplayName("카드를 만들고 그대로 둬도 할 일 목록 API 의 응답은 카드 전과 같다")
    void leavesFollowUpListUntouched() throws Exception {
        AgentExecution answer = root(room);
        FollowUpSnapshot row = open("우산 챙기기");
        open("병원 예약");
        String before = mvc.perform(get("/api/v1/follow-ups")).andReturn().getResponse().getContentAsString();

        show(answer, row);
        String afterShow = mvc.perform(get("/api/v1/follow-ups")).andReturn().getResponse().getContentAsString();
        cards.keep(owner, row.publicId(), answer.id());
        String afterKeep = mvc.perform(get("/api/v1/follow-ups")).andReturn().getResponse().getContentAsString();

        assertThat(afterShow).isEqualTo(before);
        assertThat(afterKeep).isEqualTo(before);
    }


    @Test
    @DisplayName("목록은 ASK 카드를 모두 주고 그 밖의 카드는 최근에 만든 100장만 준다")
    void listsAllAskAndRecentSettled() {
        FollowUpSnapshot ask = open("우산 챙기기");
        surface(1L, ask);
        List<FollowUpSnapshot> settled = new ArrayList<>();
        for (int index = 0; index < 101; index++) {
            FollowUpSnapshot row = open("끝난 할 일 " + index);
            surface(index + 2L, row);
            settled.add(row);
        }
        jdbc.update("UPDATE follow_up SET status = 'DONE', open_marker = NULL, closed_at = ? WHERE user_id = ? AND id <> ?",
            Timestamp.from(NOW), owner.id(), row(ask).id());

        List<ConfirmCard> listed = cards.list(owner, room.publicId());

        assertThat(listed).hasSize(101);
        assertThat(listed.getFirst().followUpId()).isEqualTo(ask.publicId());
        assertThat(listed).extracting(ConfirmCard::followUpId).doesNotContain(settled.getFirst().publicId());
    }


    @Test
    @DisplayName("그대로 둠 사건은 카드 열쇠가 있는 제어 사건이다")
    void keepIsControlEventOfCard() {
        AgentExecution answer = root(room);
        FollowUpSnapshot row = open("우산 챙기기");
        show(answer, row);
        cards.keep(owner, row.publicId(), answer.id());

        assertThat(ledger.currentControlsOfCard(owner.id(), "FOLLOW_UP_CONFIRM", FeedbackSubjectType.FOLLOW_UP_CONFIRM))
            .extracting(record -> record.cardKey() + ":" + record.reasonCode())
            .containsExactly("FOLLOW_UP_CONFIRM:FOLLOW_UP_KEEP");
    }


    @Test
    @DisplayName("대화를 지우면 그 대화의 카드 사건도 함께 지운다")
    void forgetsCardsWithConversation() {
        Conversation other = conversations.save(Conversation.startedBy(owner.id(), "지난 대화", agent.id(), NOW));
        AgentExecution answer = root(other);
        FollowUpSnapshot row = open("우산 챙기기");
        show(answer, row);
        cards.keep(owner, row.publicId(), answer.id());

        feedback.forgetConversation(owner.id(), other.id());

        assertThat(eventTypes()).isEmpty();
    }


    private ConfirmCardOutcome show(AgentExecution answer, FollowUpSnapshot row) {
        return cards.show(owner, answer.conversationId(), answer.id(), row.publicId());
    }


    /** 실행 줄 없이 카드 사건만 넣는다. 목록 크기 사례가 답을 여럿 만들지 않으려고 쓴다. */
    private void surface(long answerId, FollowUpSnapshot row) {
        String key = "follow_up_confirm:" + answerId + ":" + row.publicId();
        ledger.append(new ControlEntry(
            FeedbackEntry.ofKey(owner.id(), FeedbackSubjectType.FOLLOW_UP_CONFIRM, key, FeedbackEventType.SURFACED, FeedbackActor.AGENT, NOW)
                .conversation(room.id()),
            null, null, key));
    }


    private FollowUp row(FollowUpSnapshot snapshot) {
        return followUpRows.findByPublicIdAndUserId(snapshot.publicId(), owner.id()).orElseThrow();
    }


    private void delete(FollowUpSnapshot snapshot) {
        followUpRows.delete(row(snapshot));
    }


    private List<String> eventTypes() {
        return jdbc.queryForList(
            "SELECT event_type FROM decision_feedback_event WHERE user_id = ? AND subject_type = 'FOLLOW_UP_CONFIRM' ORDER BY id",
            String.class,
            owner.id());
    }


    private FollowUpSnapshot open(String title) {
        return followUps.create(owner, new NewFollowUp(title, null, false, null));
    }


    private AgentExecution root(Conversation conversation) {
        return executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(agent.id())
            .conversationId(conversation.id())
            .profileName(agent.hermesProfile())
            .hermesSessionId("fos-" + UUID.randomUUID())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(clock.instant())
            .build());
    }


    private CurrentUser member() {
        String email = "confirm-card-" + UUID.randomUUID() + "@example.com";
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }


    private Agent agentOf(CurrentUser user) {
        String code = "confirm-card-" + UUID.randomUUID().toString().substring(0, 8);
        return agents.save(Agent.of(
            code,
            "확인 카드 검사 도우미",
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            user.id()));
    }
}

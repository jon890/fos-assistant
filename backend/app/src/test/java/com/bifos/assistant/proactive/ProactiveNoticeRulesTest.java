package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.connector.connection.domain.type.EventWatchResult;
import com.bifos.assistant.hermes.infra.client.HermesRunEventStream;
import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.notification.application.QuietHoursService;
import com.bifos.assistant.proactive.check.application.CheckAnnouncements;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckSkippedReason;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.TaskRunStarter;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.MissedPolicy;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.domain.type.TriggerType;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.task.infra.repository.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 비서가 먼저 말을 거는 횟수와 때의 규칙이다. 요구사항은 {@code docs/features/proactive/personal-knowledge/spec.md} 의 REQ11(하루 3번), REQ12(조용한
 * 시간의 결과는 아침 브리핑이 받는다), REQ13(대화 중에는 시작하지 않는다)이다.
 *
 * <p>시계는 고정이고 서비스 시간대는 서울이다. {@code BASE} 는 서울 09시다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class ProactiveNoticeRulesTest extends EventWatchTestSupport {

    /** 서울 다음 날 00시다. */
    private static final Instant MIDNIGHT = Instant.parse("2026-11-02T15:00:00Z");
    /** 서울 22시 45분이다. 확인 한 번이 15분을 더해 23시에 깨운다. */
    private static final Instant NIGHT = Instant.parse("2026-11-02T13:45:00Z");
    /** 서울 다음 날 07시다. */
    private static final Instant SEVEN = Instant.parse("2026-11-02T22:00:00Z");
    private static final String HELD = "미뤄 둔 살펴보기";
    private static final String BRIEFING = "좋은 아침이에요. 밤사이 메모 하나가 왔어요.";

    @Autowired
    HermesRunEventStream eventStream;

    @Autowired
    CheckAnnouncements announcements;

    @Autowired
    QuietHoursService quietHours;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    TurnCancellation turns;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    TaskRunStarter starter;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    TaskRepository tasks;

    private Task briefing;


    @BeforeEach
    void prepareBriefing() {
        primaries.make(user, newAgent(user));
        when(connector.readToolGuard(anyString())).thenReturn(true);
        briefing = briefings.ensure(user.id()).orElseThrow();
    }


    @AfterEach
    void cleanRuns() {
        jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", user.id());
    }


    @Test
    @DisplayName("사건 감지는 하루에 세 번 알리면 조회하지 않고 지점을 두며, 다음 날 00시대의 첫 확인이 그사이 온 항목을 받는다. 조용한 시간이라 알림 없이 아침 브리핑이 받는다 (REQ11, REQ12)")
    void eventWatchStopsAfterThreeNoticesAndResumesTomorrow() throws InterruptedException {
        announceThreeTimes();
        Instant checkpoint = state().checkpoint();
        listing("m4");
        clearInvocations(feed);
        clock.set(clock.instant().plus(Duration.ofMinutes(15)));

        poller.checkAll();
        awaitIdle();

        verify(feed, never()).listEvents(anyString(), anyString(), any(), any());
        assertThat(state().lastResult()).isEqualTo(EventWatchResult.DAILY_LIMIT);
        assertThat(state().checkpoint()).isEqualTo(checkpoint);
        assertThat(eventNotices()).isEqualTo(3);

        clock.set(MIDNIGHT);
        stub().willAnswer(command -> answer(eventFinding("m4")));
        wakeOnce();

        verify(feed).listEvents(eq(CONNECTOR), anyString(), any(), any());
        assertThat(stub().received().getLast().input()).contains("m4 · ");
        assertThat(eventNotices()).isEqualTo(3);
        assertThat(held()).isEqualTo(1);
        assertThat(briefingInput(SEVEN)).contains(HELD, FINDING_TITLE);
    }


    @Test
    @DisplayName("세 번 알린 날의 매일 깨우기는 Hermes 를 부르지 않고 NOTICE_LIMIT 으로 건너뛰고, 단추와 아침 브리핑은 돈다 (REQ11)")
    void scheduledSkipsAndButtonAndBriefingStillRun() throws InterruptedException {
        announceThreeTimes();
        int submitted = stub().received().size();
        TaskRun run = scheduledRun();

        starter.startQueued(clock.instant());
        starter.startQueued(clock.instant().plusSeconds(1));

        TaskRun skipped = runs.findById(run.id()).orElseThrow();
        assertThat(skipped.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(skipped.reason()).isEqualTo(TaskRunReason.NOTICE_LIMIT);
        assertThat(checks.findById(skipped.proactiveCheckId()).orElseThrow().skippedReason()).isEqualTo(CheckSkippedReason.NOTICE_LIMIT);
        assertThat(stub().received()).hasSize(submitted);

        startManual(user, agent, eventFinding("button"));
        assertThat(stub().received()).as("단추는 돈다").hasSize(submitted + 1);
        assertThat(roomResults()).as("단추의 결과는 바로 알린다").isEqualTo(4);
        assertThat(announced()).as("단추는 세지 않는다").isEqualTo(3);
        assertThat(fireBriefing(clock.instant()).status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(announced()).as("브리핑은 세지 않는다").isEqualTo(3);
    }


    @Test
    @DisplayName("하루의 경계는 서비스 시간대의 자정이다. 서울 23시 59분에는 막혀 있고 00시에 풀린다 (REQ11)")
    void dayBoundaryFollowsServiceZone() throws InterruptedException {
        announceThreeTimes();

        clock.set(MIDNIGHT.minusSeconds(1));
        assertThat(announcements.limitReached(user.id())).isTrue();
        clock.set(MIDNIGHT);
        assertThat(announcements.limitReached(user.id())).isFalse();
    }


    @Test
    @DisplayName("알릴 것이 없던 실행은 횟수로 세지 않는다 (REQ11)")
    void silentRunsAreNotCounted() throws InterruptedException {
        for (String id : List.of("m1", "m2", "m3", "m4")) {
            listing(id);
            wakeOnce();
        }

        assertThat(announced()).isZero();
        assertThat(announcements.limitReached(user.id())).isFalse();
    }


    @Test
    @DisplayName("두 살펴보기가 세 번째 자리를 두고 함께 끝나면 하나만 알리고, 다른 하나는 버리지 않고 다음 브리핑이 받는다 (REQ11)")
    void lastSlotIsTakenOnceAndTheOtherIsHeld() throws InterruptedException {
        announce("m1");
        announce("m2");
        Agent other = newAgent(user);
        CountDownLatch release = new CountDownLatch(1);
        stub().beforeAwait(() -> await(release));
        stub().willAnswer(command -> answer(eventFinding("daily")));
        checkService.startScheduled(user, agent.code(), false, saved -> {
        });
        checkService.startScheduled(user, other.code(), false, saved -> {
        });
        release.countDown();
        awaitIdle();
        stub().beforeAwait(() -> {
        });

        assertThat(announced()).isEqualTo(3);
        assertThat(held()).isEqualTo(1);
        assertThat(roomResults()).isEqualTo(3);

        assertThat(briefingInput(SEVEN)).contains(HELD, FINDING_TITLE);
    }


    @Test
    @DisplayName("밤에 끝난 사건 실행과 매일 깨우기는 알림도 결과 메시지도 남기지 않고, 다음 아침 브리핑 한 번에만 들어간다 (REQ12)")
    void nightResultsGoToNextBriefingOnce() throws InterruptedException {
        clock.set(NIGHT);
        listing("m1");
        stub().willAnswer(command -> answer(eventFinding("m1")));
        wakeOnce();
        wake(user, agent, candidateOutput());

        assertThat(eventNotices()).isZero();
        assertThat(roomResults()).isZero();
        assertThat(announced()).as("알리지 않았으니 세지 않는다").isZero();
        assertThat(held()).isEqualTo(2);

        assertThat(briefingInput(SEVEN)).contains(HELD, agent.name(), FINDING_TITLE, "예시 회사 지원 마감 하루 전");
        listing();
        poller.checkAll();
        awaitIdle();
        assertThat(eventNotices()).as("아침에 묶어 알리지 않는다").isZero();
        assertThat(roomResults()).isZero();

        assertThat(briefingInput(SEVEN.plus(Duration.ofDays(1)))).doesNotContain(HELD);
    }


    @Test
    @DisplayName("조용한 시간에 플러그인 도구만 실패하고 모델이 새 소식이 없다고 답해도 확인하지 못한 출처가 다음 브리핑에 들어가고, 다음 깨우기를 막지 않는다 (REQ12)")
    void toolFailureWithoutReportReachesBriefing() throws InterruptedException {
        when(connector.readCatalog()).thenReturn(List.of(manifest("none"), new ConnectorManifest(
            "sample-shopping", "예시 쇼핑", "", List.of(), "orders", "sample_shopping", 2,
            List.of(new ConnectorTool("orders", "READ", "none", null, null)))));
        ConnectorCatalogTimes.expire();
        clock.set(NIGHT.plus(Duration.ofMinutes(15)));
        streams(
            new HermesRunEvent("tool.started", null, "mcp__sample_shopping__orders", null, null, null),
            new HermesRunEvent("tool.completed", null, "mcp__sample_shopping__orders", null, 50L, true));
        wake(user, agent, nothingNewOutput());
        streams();

        assertThat(roomResults()).isZero();
        assertThat(held()).isEqualTo(1);
        assertThat(briefingInput(SEVEN)).contains(HELD, "예시 쇼핑을 확인하지 못했어요");

        clock.set(SEVEN.plus(Duration.ofHours(2)));
        wake(user, agent, nothingNewOutput());
        assertThat(checks.findFirstByUserIdAndAgentIdOrderByIdDesc(user.id(), agent.id()).orElseThrow().status()).isEqualTo(CheckStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("브리핑이 실패하면 받았던 밤의 결과를 다음 날 브리핑이 다시 받고, 그 뒤로는 받지 않는다 (REQ12)")
    void failedBriefingDoesNotLoseHeldResults() throws InterruptedException {
        holdOneAtNight();
        stub().willAnswer(command -> {
            throw new ApiException(ErrorCode.HERMES_UNAVAILABLE, "합성 장애");
        });
        clock.set(SEVEN);
        TaskRun failed = fireBriefing(SEVEN);
        assertThat(checks.findById(failed.proactiveCheckId()).orElseThrow().status()).isEqualTo(CheckStatus.FAILED);
        assertThat(held()).isEqualTo(1);

        assertThat(briefingInput(SEVEN.plus(Duration.ofDays(1)))).contains(HELD, FINDING_TITLE);
        assertThat(briefingInput(SEVEN.plus(Duration.ofDays(2)))).doesNotContain(HELD);
    }


    @Test
    @DisplayName("브리핑이 돌지 않은 날의 밤 결과는 그다음 날 브리핑에도 들지 않는다 (REQ12)")
    void skippedBriefingDropsHeldResults() throws InterruptedException {
        holdOneAtNight();

        assertThat(briefingInput(SEVEN.plus(Duration.ofDays(1)))).doesNotContain(HELD);
        assertThat(eventNotices()).isZero();
        assertThat(roomResults()).isZero();
    }


    @Test
    @DisplayName("브리핑이 받지 않은 미뤄 둔 소식은 다음 살펴보기 입력에 이미 알린 것으로 실리지 않고, 받은 뒤에는 실린다 (REQ12)")
    void heldResultIsNotReportedAsAnnounced() throws InterruptedException {
        holdOneAtNight();
        clock.set(SEVEN.plus(Duration.ofHours(-1)));
        startManual(user, agent, nothingNewOutput());
        assertThat(stub().received().getLast().input()).doesNotContain("m1 · " + FINDING_TITLE);

        briefingInput(SEVEN);
        startManual(user, agent, nothingNewOutput());
        assertThat(stub().received().getLast().input()).contains("m1 · " + FINDING_TITLE);
    }


    @Test
    @DisplayName("브리핑이 시작한 뒤 조용한 시간에 끝난 결과는 빠지지 않고 다음 날 브리핑이 받는다 (REQ12)")
    void resultHeldAfterBriefingWaitsForNextOne() throws InterruptedException {
        quietHours.change(user, true, "13:00", "15:00");
        assertThat(briefingInput(SEVEN)).doesNotContain(HELD);
        // 서울 13시 45분에서 시작한다. 확인 한 번이 15분을 더해 14시에 깨운다
        clock.set(Instant.parse("2026-11-03T04:45:00Z"));
        listing("m1");
        stub().willAnswer(command -> answer(eventFinding("m1")));
        wakeOnce();
        assertThat(eventNotices()).isZero();

        assertThat(briefingInput(SEVEN.plus(Duration.ofDays(1)))).contains(HELD, FINDING_TITLE);
    }


    @Test
    @DisplayName("기본 대화의 답이 도는 동안 사건 감지는 BUSY 로 지점을 두고 매일 깨우기는 QUEUED 로 남으며, 답이 끝나면 둘 다 돈다 (REQ13)")
    void waitsWhileUserIsTalking() throws InterruptedException {
        Conversation room = rooms.findOrCreate(user);
        listing("m1");
        stub().willAnswer(command -> answer(eventFinding("m1")));
        Instant checkpoint = state().checkpoint();
        TaskRun run = scheduledRun();
        TurnHandle talking = turns.open(user.id(), room.id());
        try {
            poller.checkAll();
            starter.startQueued(clock.instant());
            awaitIdle();

            assertThat(state().lastResult()).isEqualTo(EventWatchResult.BUSY);
            assertThat(state().checkpoint()).isEqualTo(checkpoint);
            assertThat(runs.findById(run.id()).orElseThrow().status()).isEqualTo(TaskRunStatus.QUEUED);
            assertThat(checks.findFirstByUserIdAndAgentIdOrderByIdDesc(user.id(), agent.id())).isEmpty();
        } finally {
            turns.close(talking);
        }

        poller.checkAll();
        awaitIdle();
        assertThat(state().lastResult()).isEqualTo(EventWatchResult.WOKE);
        starter.startQueued(clock.instant().plusSeconds(30));
        awaitIdle();
        starter.startQueued(clock.instant().plusSeconds(31));
        assertThat(runs.findById(run.id()).orElseThrow().status()).isEqualTo(TaskRunStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("다른 에이전트의 살펴보기가 도는 것은 사용자의 대화로 보지 않고, 사용자의 대화 중에도 단추는 시작한다 (REQ13)")
    void otherChecksDoNotBlockAndButtonIgnoresTalking() throws InterruptedException {
        Agent other = newAgent(user);
        CountDownLatch release = new CountDownLatch(1);
        stub().beforeAwait(() -> await(release));
        stub().willAnswer(command -> answer(nothingNewOutput()));
        checkService.startScheduled(user, other.code(), false, saved -> {
        });
        checkService.startScheduled(user, agent.code(), false, saved -> {
        });
        release.countDown();
        awaitIdle();
        stub().beforeAwait(() -> {
        });
        assertThat(count("SELECT COUNT(*) FROM proactive_check WHERE user_id = ? AND trigger_type = 'SCHEDULED' AND status = 'SUCCEEDED'"))
            .isEqualTo(2);

        TurnHandle talking = turns.open(user.id(), rooms.findOrCreate(user).id());
        try {
            assertThatThrownBy(() -> checkService.startScheduled(user, agent.code(), false, saved -> {
            })).isInstanceOf(ApiException.class).extracting(ex -> ((ApiException)ex).code()).isEqualTo(ErrorCode.CONVERSATION_BUSY);
            checkService.start(user, agent.code(), CheckTrigger.MANUAL);
            awaitIdle();
        } finally {
            turns.close(talking);
        }
        ProactiveCheck last = checks.findFirstByUserIdAndAgentIdOrderByIdDesc(user.id(), agent.id()).orElseThrow();
        assertThat(last.trigger()).isEqualTo(CheckTrigger.MANUAL);
        assertThat(last.status()).isEqualTo(CheckStatus.SUCCEEDED);
    }


    private void announceThreeTimes() throws InterruptedException {
        for (String id : List.of("m1", "m2", "m3")) {
            announce(id);
        }
        assertThat(announced()).isEqualTo(3);
    }


    private void announce(String id) throws InterruptedException {
        listing(id);
        stub().willAnswer(command -> answer(eventFinding(id)));
        wakeOnce();
    }


    private void holdOneAtNight() throws InterruptedException {
        clock.set(NIGHT);
        announce("m1");
        listing();
        assertThat(held()).isEqualTo(1);
    }


    private TaskRun scheduledRun() {
        Task check = Task.check(user.id(), agent.id(), "매일 먼저 살펴보기");
        check.reschedule(TriggerType.CRON, "0 9 * * *", null, clock.instant());
        check.changeMissedPolicy(MissedPolicy.SKIP);
        tasks.save(check);
        return runs.save(TaskRun.queued(check.id(), user.id(), clock.instant(), clock.instant()));
    }


    private String briefingInput(Instant at) throws InterruptedException {
        stub().willAnswer(command -> answer(BRIEFING));
        assertThat(fireBriefing(at).status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        return stub().received().getLast().input();
    }


    private TaskRun fireBriefing(Instant at) throws InterruptedException {
        clock.set(at);
        TaskRun run = runs.save(TaskRun.queued(briefing.id(), user.id(), at, at));
        starter.startQueued(at);
        awaitIdle();
        starter.startQueued(at.plusSeconds(1));
        return runs.findById(run.id()).orElseThrow();
    }


    private void streams(HermesRunEvent... events) {
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            List.of(events).forEach(onEvent);
            return null;
        }).when(eventStream).open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));
    }


    private long eventNotices() {
        return count("SELECT COUNT(*) FROM notification WHERE user_id = ? AND kind = 'EVENT_CHECK_REPORTED'");
    }


    private long announced() {
        return count("SELECT COUNT(*) FROM proactive_check WHERE user_id = ? AND announced_at IS NOT NULL");
    }


    private long held() {
        return count("SELECT COUNT(*) FROM proactive_check WHERE user_id = ? AND held_for_briefing = TRUE");
    }


    private long roomResults() {
        return rooms.find(user.id()).map(room -> messages.findByConversationIdOrderByIdAsc(room.id()).stream().filter(RoomLines::isResult).count())
            .orElse(0L);
    }
}

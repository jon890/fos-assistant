package com.bifos.assistant.proactive;

import com.bifos.assistant.context.domain.UnattendedInstructions;
import ch.qos.logback.classic.Level;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.task.application.EventWatchPoller;
import com.bifos.assistant.testsupport.LogCapture;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.RoomLines;
import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.conversation.domain.RoomResults;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.connector.connection.domain.EventWatchState;
import com.bifos.assistant.connector.connection.domain.type.EventWatchResult;
import com.bifos.assistant.hermes.domain.ConnectorCallError;
import com.bifos.assistant.hermes.application.dto.ConnectorEventListing;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckSkippedReason;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ConnectorCatalogTimes;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import com.bifos.assistant.usage.quota.application.DailyQuotaService;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 사건 감지의 확인과 깨우기 계약이다(ADR-20261105 / event-watch). 요구사항은 {@code docs/features/proactive/proactive/spec.md} 의 REQ 다.
 *
 * <p>준비와 대역은 {@link EventWatchTestSupport} 가 갖는다. 모든 값은 합성이다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class EventWatchPollerTest extends EventWatchTestSupport {

    @Autowired
    DailyQuotaService quotas;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatMessageRepository messages;


    @Test
    @DisplayName("주인의 하루 한도가 다했으면 새 소식으로 깨우지 않고 확인 결과에 까닭을 남기며, 한도가 채워진 뒤의 확인이 같은 소식을 다시 본다")
    void keepsCheckpointWhenSharedQuotaIsExhausted() throws InterruptedException {
        listing("m1");
        Instant checkpoint = state().checkpoint();
        quotas.changeLimit(user.id(), 0L);
        clock.set(BASE.plus(Duration.ofMinutes(15)));

        poller.checkAll();
        awaitIdle();

        assertThat(state().lastResult()).isEqualTo(EventWatchResult.SHARED_QUOTA_EXHAUSTED);
        assertThat(state().checkpoint()).as("읽은 지점을 옮기지 않는다").isEqualTo(checkpoint);
        assertThat(state().seen()).isEmpty();
        assertThat(count("SELECT COUNT(*) FROM proactive_check WHERE user_id = ?")).isZero();
        assertThat(count("SELECT COUNT(*) FROM conversation WHERE user_id = ?")).isZero();
        assertThat(stub().received()).isEmpty();

        quotas.changeLimit(user.id(), null);
        assertThat(wakeOnce().trigger()).isEqualTo(CheckTrigger.EVENT);
        assertThat(state().lastResult()).isEqualTo(EventWatchResult.WOKE);
    }


    @Test
    @DisplayName("새 항목이 없는 확인은 모델 실행 줄과 살펴보기 줄 없이 상태 하나만 덮어쓴다 (REQ1)")
    void checkWithoutNewItemsRunsNoModel() throws InterruptedException {
        listing();
        clock.set(BASE.plus(Duration.ofMinutes(15)));

        poller.checkAll();
        awaitIdle();

        assertThat(count("SELECT COUNT(*) FROM proactive_check WHERE user_id = ?")).isZero();
        assertThat(count("SELECT COUNT(*) FROM agent_execution WHERE user_id = ?")).isZero();
        EventWatchState state = state();
        assertThat(state.lastResult()).isEqualTo(EventWatchResult.NO_NEW);
        assertThat(state.checkpoint()).isEqualTo(clock.instant());
        assertThat(state.runs()).as("모델 없이 끝난 확인은 하루 실행 수에 들지 않는다").isZero();
        // 겹쳐 받더라도 켠 시각 앞은 받지 않는다. 켜기 전에 온 메일로 깨우지 않는다.
        verify(feed).listEvents(eq(CONNECTOR), eq(agent.hermesProfile()), eq(BASE), any());
    }


    @Test
    @DisplayName("새 항목은 읽기 경계의 EVENT 살펴보기 하나로 깨우고, 입력에 식별자와 원문 링크를 감싸 싣는다 (REQ4, REQ8)")
    void newItemsWakeOneReadOnlyEventCheck() throws InterruptedException {
        listing("m1", "m2");

        ProactiveCheck check = wakeOnce();

        assertThat(check.trigger()).isEqualTo(CheckTrigger.EVENT);
        assertThat(check.writesAllowed()).as("사건 실행은 읽기 경계다").isFalse();
        HermesRunCommand command = stub().received().getFirst();
        assertThat(command.input()).contains("새 사건", "<external-data>", "m1 · https://notes.example.test/n/m1", "새 메모: 2건");
        assertThat(command.instructions()).contains("사건 실행 규칙", UnattendedInstructions.SECTION);
        EventWatchState state = state();
        assertThat(state.lastResult()).isEqualTo(EventWatchResult.WOKE);
        assertThat(state.runs()).isEqualTo(1);
        assertThat(state.seen()).extracting(EventWatchState.Seen::id).containsExactlyInAnyOrder("m1", "m2");
    }


    @Test
    @DisplayName("사건 조회 중 감지를 끄면 이미 가져온 새 항목으로 실행을 열지 않는다")
    void disableDuringListingPreventsEventRun() throws InterruptedException {
        when(feed.listEvents(anyString(), anyString(), any(), any())).thenAnswer(invocation -> {
            watches.disable(user.id(), agent.id(), CONNECTOR);
            return ConnectorEventListing.success(List.of(new ConnectorEventListing.Item("m1", null, List.of("INBOX"))), false);
        });

        poller.checkAll();
        awaitIdle();

        assertThat(state()).isNull();
        assertThat(count("SELECT COUNT(*) FROM proactive_check WHERE user_id = ?")).isZero();
        assertThat(count("SELECT COUNT(*) FROM agent_execution WHERE user_id = ?")).isZero();
        assertThat(stub().received()).isEmpty();
        assertThat(count("SELECT COUNT(*) FROM conversation WHERE user_id = ?")).isZero();
    }


    @Test
    @DisplayName("사건 감지를 꺼 실행 예약을 취소해도 기존 점검 대화는 지우지 않는다")
    void disableDuringListingPreservesExistingConversation() throws InterruptedException {
        listing("m1");
        ProactiveCheck previous = wakeOnce();
        when(feed.listEvents(anyString(), anyString(), any(), any())).thenAnswer(invocation -> {
            watches.disable(user.id(), agent.id(), CONNECTOR);
            return ConnectorEventListing.success(List.of(new ConnectorEventListing.Item("m2", null, List.of("INBOX"))), false);
        });

        poller.checkAll();
        awaitIdle();

        assertThat(count("SELECT COUNT(*) FROM proactive_check WHERE user_id = ?")).isEqualTo(1);
        assertThat(stub().received()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM conversation WHERE id = ?", Long.class, previous.conversationId()))
            .isEqualTo(1);
    }


    @Test
    @DisplayName("같은 항목을 다시 받아도 다시 깨우지 않고, 저장된 상태만으로 다시 확인해도 같으며, 겹침 안에 늦게 온 항목은 깨운다 (REQ2)")
    void sameItemsNeverWakeTwiceAndLateItemsDo() throws InterruptedException {
        listing("m1");
        wakeOnce();
        clock.set(clock.instant().plus(Duration.ofMinutes(15)));

        // 서버가 다시 떠도 확인기는 바인딩 줄의 상태만 읽는다. 같은 항목이 겹침 구간에서 다시 와도 깨우지 않는다.
        poller.checkAll();
        awaitIdle();
        assertThat(count("SELECT COUNT(*) FROM proactive_check WHERE user_id = ?")).isEqualTo(1);
        assertThat(state().lastResult()).isEqualTo(EventWatchResult.NO_NEW);

        listing("m1", "late");
        clock.set(clock.instant().plus(Duration.ofMinutes(15)));
        poller.checkAll();
        awaitIdle();
        assertThat(count("SELECT COUNT(*) FROM proactive_check WHERE user_id = ?")).isEqualTo(2);
        assertThat(stub().received().getLast().input()).contains("late · ").doesNotContain("m1 · ");
    }


    @Test
    @DisplayName("한 번에 싣는 수를 넘은 항목은 본 것으로 적지 않고 지점을 두어, 시간이 지난 다음 확인이 나머지만 이어서 받는다")
    void overflowIsLeftForTheNextCheck() throws InterruptedException {
        String[] ids = IntStream.rangeClosed(101, 125).mapToObj(number -> "n" + number).toArray(String[]::new);
        Instant checkpoint = state().checkpoint();
        listing(ids);

        wakeOnce();
        assertThat(stub().received().getLast().input()).contains("n101 · ", "n120 · ").doesNotContain("n121 · ");
        assertThat(state().checkpoint()).isEqualTo(checkpoint);
        assertThat(state().seen()).hasSize(20);

        clock.set(clock.instant().plus(Duration.ofHours(3)));
        wakeOnce();
        assertThat(stub().received().getLast().input()).contains("n121 · ", "n125 · ").doesNotContain("n101 · ", "n120 · ");
        assertThat(state().checkpoint()).isEqualTo(clock.instant());
        int submitted = stub().received().size();

        listing();
        wakeOnce();
        assertThat(stub().received()).hasSize(submitted);
    }


    @Test
    @DisplayName("목록이 쪽 상한에 걸리면 받은 항목만 본 것으로 적고 지점을 두며, 다음 조회에 이미 본 식별자를 넘겨 나머지를 받는다")
    void truncatedListingKeepsCheckpoint() throws InterruptedException {
        Instant checkpoint = state().checkpoint();
        when(feed.listEvents(anyString(), anyString(), any(), any())).thenReturn(ConnectorEventListing.success(
            List.of(new ConnectorEventListing.Item("new1", null, List.of("INBOX"))), true));
        wakeOnce();
        assertThat(state().checkpoint()).isEqualTo(checkpoint);

        listing("old1");
        wakeOnce();
        verify(feed).listEvents(eq(CONNECTOR), anyString(), eq(BASE), eq(List.of("new1")));
        assertThat(stub().received().getLast().input()).contains("old1 · ");
        assertThat(state().checkpoint()).isEqualTo(clock.instant());
    }


    @Test
    @DisplayName("새 항목 없이 쪽 상한에 닿으면 지점을 바로 옮겨, 다음 확인이 같은 자리를 다시 읽지 않는다")
    void pageLimitWithoutNewItemsMovesCheckpoint() throws InterruptedException {
        when(feed.listEvents(anyString(), anyString(), any(), any())).thenReturn(ConnectorEventListing.success(List.of(), true));
        clock.set(BASE.plus(Duration.ofHours(3)));

        poller.checkAll();
        awaitIdle();

        assertThat(state().checkpoint()).isEqualTo(clock.instant());
        assertThat(state().lastResult()).isEqualTo(EventWatchResult.NO_NEW);
        assertThat(stub().received()).isEmpty();

        Instant moved = clock.instant();
        clock.set(moved.plus(Duration.ofMinutes(15)));
        poller.checkAll();
        awaitIdle();
        // 지점보다 30분 앞부터 겹쳐 받는다. 처음 조회는 켠 시각부터였다.
        verify(feed).listEvents(eq(CONNECTOR), anyString(), eq(BASE), any());
        verify(feed).listEvents(eq(CONNECTOR), anyString(), eq(moved.minus(Duration.ofMinutes(30))), any());
    }


    @Test
    @DisplayName("밀린 항목을 읽다 한 번 늦어도 지점을 두어, 정상으로 돌아오면 90건을 모두 살펴본다")
    void oneSlowReadLosesNothing() throws InterruptedException {
        List<String> backlog = IntStream.rangeClosed(101, 190).mapToObj(number -> "n" + number).toList();
        AtomicBoolean slow = new AtomicBoolean();
        when(feed.listEvents(anyString(), anyString(), any(), any())).thenAnswer(invocation -> {
            List<String> known = invocation.getArgument(3);
            return slow.get() ? ConnectorEventListing.cutOff(List.of()) : ConnectorEventListing.success(backlog.stream()
                .filter(id -> !known.contains(id))
                .map(id -> new ConnectorEventListing.Item(id, null, List.of("INBOX")))
                .toList(), false);
        });
        Instant checkpoint = state().checkpoint();
        wakeOnce();
        wakeOnce();
        assertThat(state().seen()).hasSize(40);

        slow.set(true);
        checkOnce();
        assertThat(state().checkpoint()).isEqualTo(checkpoint);
        assertThat(state().seen()).hasSize(40);
        assertThat(state().lastResult()).isEqualTo(EventWatchResult.FAILED);
        assertThat(state().slowReads()).isEqualTo(1);
        assertThat(state().failures()).as("연결 문제가 아니라 다시 연결 알림으로 세지 않는다").isZero();

        slow.set(false);
        wakeOnce();
        assertThat(state().slowReads()).isZero();
        wakeOnce();
        wakeOnce();
        assertThat(state().checkpoint()).isEqualTo(clock.instant());
        String inputs = stub().received().stream().map(command -> command.input()).collect(Collectors.joining("\n"));
        assertThat(backlog).allSatisfy(id -> assertThat(inputs).contains(id + " · "));
    }


    @Test
    @DisplayName("새 항목 없이 세 번 연달아 늦으면 지점을 옮기고 세던 수를 비워, 같은 자리를 맴돌지 않는다")
    void threeSlowReadsMoveCheckpoint() throws InterruptedException {
        when(feed.listEvents(anyString(), anyString(), any(), any())).thenReturn(ConnectorEventListing.cutOff(List.of()));

        checkOnce();
        checkOnce();
        assertThat(state().checkpoint()).isEqualTo(BASE);
        assertThat(state().slowReads()).isEqualTo(2);

        checkOnce();
        assertThat(state().checkpoint()).isEqualTo(clock.instant());
        assertThat(state().lastResult()).isEqualTo(EventWatchResult.NO_NEW);
        assertThat(state().slowReads()).isZero();
        assertThat(stub().received()).isEmpty();
    }


    /** 살펴보기를 열지 않을 확인 한 번이다. */
    private void checkOnce() throws InterruptedException {
        clock.set(clock.instant().plus(Duration.ofMinutes(15)));
        poller.checkAll();
        awaitIdle();
    }


    @Test
    @DisplayName("점검 대화에 도는 turn 이 있으면 지점을 옮기지 않고 다음 확인에서 깨운다 (REQ12)")
    void busyConversationKeepsCheckpoint() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        stub().beforeAwait(() -> await(release));
        stub().willAnswer(command -> answer(nothingNewOutput()));
        checkService.start(user, agent.code(), CheckTrigger.MANUAL);
        Instant before = state().checkpoint();
        listing("m1");
        clock.set(clock.instant().plus(Duration.ofMinutes(15)));

        poller.checkAll();

        assertThat(state().lastResult()).isEqualTo(EventWatchResult.BUSY);
        assertThat(state().checkpoint()).isEqualTo(before);
        assertThat(state().seen()).isEmpty();
        release.countDown();
        awaitIdle();
        stub().beforeAwait(() -> {
        });
        wakeOnce();
        assertThat(state().lastResult()).isEqualTo(EventWatchResult.WOKE);
    }


    @Test
    @DisplayName("바인딩의 하루 실행 상한에 닿으면 조회하지 않고 지점을 두며, 다음 날 쌓인 항목을 함께 본다 (REQ7)")
    void dailyLimitStopsUntilTomorrow() throws InterruptedException {
        watches.update(binding.id(), state -> new EventWatchState(state.checkpoint(), state.seen(),
            null, null, 0, 0, clock.instant().atZone(SEOUL).toLocalDate(), 12, state.enabledAt(), false, 0));
        listing("m1");
        clearInvocations(feed);

        poller.checkAll();
        awaitIdle();

        verify(feed, never()).listEvents(anyString(), anyString(), any(), any());
        assertThat(state().lastResult()).isEqualTo(EventWatchResult.DAILY_LIMIT);
        assertThat(state().checkpoint()).isEqualTo(BASE);
        assertThat(count("SELECT COUNT(*) FROM proactive_check WHERE user_id = ?")).isZero();

        clock.set(BASE.plus(Duration.ofDays(1)));
        wakeOnce();
        verify(feed).listEvents(eq(CONNECTOR), anyString(), eq(BASE), any());
    }


    @Test
    @DisplayName("연결 문제의 실패만 연속 실패로 세고 지점을 두며, 성공하면 풀린다 (REQ11)")
    void connectionFailuresAreCountedAndCleared() throws InterruptedException {
        when(feed.listEvents(anyString(), anyString(), any(), any()))
            .thenReturn(ConnectorEventListing.failure(ConnectorCallError.CREDENTIAL_REJECTED))
            .thenReturn(ConnectorEventListing.failure(ConnectorCallError.UNAVAILABLE))
            .thenReturn(ConnectorEventListing.success(List.of(), false));

        poller.checkAll();
        assertThat(state().failures()).isEqualTo(1);
        poller.checkAll();
        assertThat(state().failures()).as("동시 호출 한도나 장애는 다시 연결할 일이 아니다").isEqualTo(1);
        assertThat(state().lastResult()).isEqualTo(EventWatchResult.FAILED);
        assertThat(state().checkpoint()).isEqualTo(BASE);
        poller.checkAll();
        awaitIdle();
        assertThat(state().failures()).isZero();
        assertThat(state().lastResult()).isEqualTo(EventWatchResult.NO_NEW);
    }


    @Test
    @DisplayName("셸·파일·코드 실행·위임 toolset 이 켜진 메인 에이전트도 스킬 없이 깨운다 (REQ9, REQ10, REQ13)")
    void mainAgentWithDangerousToolsetsStillWakes() throws InterruptedException {
        when(toolsets.readEnabled(anyString(), anyString()))
            .thenReturn(List.of("web", "terminal", "file", "code_execution", "delegation", "browser", "connections"));
        listing("m1");

        ProactiveCheck check = wakeOnce();

        assertThat(check.trigger()).isEqualTo(CheckTrigger.EVENT);
        assertThat(state().lastResult()).isEqualTo(EventWatchResult.WOKE);
        assertThat(stub().received().getLast().input()).doesNotContain("skill_view(name=\"proactive-check\")");
    }


    @Test
    @DisplayName("판정 plugin 이 없거나 설치 상태를 읽지 못하면 깨우지 않고 지점을 둔다 (REQ9)")
    void missingToolGuardBlocksWaking() throws InterruptedException {
        when(connector.readConnector(anyString(), anyString())).thenReturn(installed(false));
        listing("m1");

        poller.checkAll();
        awaitIdle();

        assertThat(state().lastResult()).isEqualTo(EventWatchResult.BLOCKED);
        assertThat(state().checkpoint()).isEqualTo(BASE);
        assertThat(count("SELECT COUNT(*) FROM proactive_check WHERE user_id = ?")).isZero();

        when(connector.readConnector(anyString(), anyString())).thenThrow(new IllegalStateException());
        clock.set(clock.instant().plus(Duration.ofMinutes(15)));
        poller.checkAll();
        awaitIdle();
        assertThat(state().lastResult()).isEqualTo(EventWatchResult.BLOCKED);
        assertThat(count("SELECT COUNT(*) FROM proactive_check WHERE user_id = ?")).isZero();
    }


    @Test
    @DisplayName("카탈로그를 읽지 못해 막히면 첫 확인에만 바인딩 번호와 단계, 코드를 WARN 으로 남기고 카탈로그 실패는 종류를 남긴다")
    void catalogFailureWarnsOnlyOnFirstBlock() throws InterruptedException {
        when(connector.readCatalog()).thenThrow(new IllegalStateException("SYNTHETIC_DASHBOARD_TEXT"));
        ConnectorCatalogTimes.expire();
        listing("m1");

        try (LogCapture pollerLogs = LogCapture.of(EventWatchPoller.class);
            LogCapture catalogLogs = LogCapture.of(ConnectorCatalogCache.class)) {
            poller.checkAll();
            awaitIdle();
            clock.set(clock.instant().plus(Duration.ofMinutes(15)));
            poller.checkAll();
            awaitIdle();

            assertThat(state().lastResult()).isEqualTo(EventWatchResult.BLOCKED);
            assertThat(pollerLogs.messages(Level.WARN)).singleElement().asString()
                .contains("bindingId=" + binding.id(), "stage=declaration", "code=CONNECTOR_UNAVAILABLE");
            assertThat(catalogLogs.messages(Level.WARN)).singleElement().asString()
                .contains("kind=IllegalStateException").doesNotContain("SYNTHETIC_DASHBOARD_TEXT");
        }
    }


    @Test
    @DisplayName("주인이 그 에이전트로 대화를 시작할 수 없어 막히면 단계와 코드를 WARN 으로 한 번 남긴다")
    void unstartableOwnerWarnsOnce() throws InterruptedException {
        jdbc.update("UPDATE agent SET enabled = FALSE WHERE id = ?", agent.id());
        listing("m1");

        try (LogCapture logs = LogCapture.of(EventWatchPoller.class)) {
            poller.checkAll();
            awaitIdle();
            clock.set(clock.instant().plus(Duration.ofMinutes(15)));
            poller.checkAll();
            awaitIdle();

            assertThat(state().lastResult()).isEqualTo(EventWatchResult.BLOCKED);
            assertThat(logs.messages(Level.WARN)).singleElement().asString()
                .contains("bindingId=" + binding.id(), "stage=owner", "code=");
        } finally {
            jdbc.update("UPDATE agent SET enabled = TRUE WHERE id = ?", agent.id());
        }
    }


    @Test
    @DisplayName("그 에이전트의 바인딩이 gateway 재시작을 기다리면 파일이 새 판이어도 깨우지 않는다 (REQ9)")
    void restartPendingBindingBlocksWaking() throws InterruptedException {
        // 같은 profile 의 다른 설치가 fos-ctx 를 바꿔 떠 있는 gateway 가 옛 코드를 쥘 수 있는 상태다.
        jdbc.update("UPDATE agent_connector_binding SET restart_required = TRUE WHERE id = ?", binding.id());
        listing("m1");

        poller.checkAll();
        awaitIdle();

        assertThat(state().lastResult()).isEqualTo(EventWatchResult.BLOCKED);
        assertThat(state().checkpoint()).isEqualTo(BASE);
        assertThat(count("SELECT COUNT(*) FROM proactive_check WHERE user_id = ?")).isZero();
    }


    @Test
    @DisplayName("같은 연결에서는 바인딩 하나만 켜고, 조회 도구가 승인 없이 불리지 않으면 켜지 않는다 (REQ10)")
    void enableRequiresSingleBindingAndApprovalFreeTool() {
        Agent other = newAgent(user);
        bind(other);
        assertThatThrownBy(() -> watches.enable(user.id(), other.id(), CONNECTOR, clock.instant()))
            .isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.code()).isEqualTo(ErrorCode.PROACTIVE_CHECK_UNAVAILABLE));

        watches.disable(user.id(), agent.id(), CONNECTOR);
        when(connector.readCatalog()).thenReturn(List.of(manifest("required")));
        ConnectorCatalogTimes.expire();
        assertThatThrownBy(() -> watches.enable(user.id(), other.id(), CONNECTOR, clock.instant()))
            .isInstanceOf(ApiException.class);
    }


    @Test
    @DisplayName("사건 실행의 결과 메시지는 사건 묶음의 플러그인 id 로 사건 줄을 맨 앞에 두고, 입력 식별자의 발견에 그 플러그인 아이콘을 단다")
    void eventResultMessageCarriesPluginId() throws InterruptedException {
        primaries.make(user, agent);
        listing("m1");
        stub().willAnswer(command -> answer(eventFinding("m1")));

        wakeOnce();

        Conversation room = rooms.find(user.id()).orElseThrow();
        RoomResult result = messages.findByConversationIdOrderByIdAsc(room.id()).stream()
            .filter(RoomLines::isResult)
            .map(line -> RoomResults.read(line.content()).orElseThrow())
            .findFirst()
            .orElseThrow();
        assertThat(result.lines()).extracting(RoomResult.Line::type, RoomResult.Line::text).startsWith(
            tuple("CHECKED", "메모 새 메모 1건을 확인했어요"), tuple("FINDING", FINDING_TITLE));
        assertThat(result.lines().get(0).source()).isEqualTo(new RoomResult.Source("PLUGIN", CONNECTOR, "메모"));
        assertThat(result.lines().get(1).source().connectorId()).isEqualTo(CONNECTOR);
    }


    @Test
    @DisplayName("사건 실행이 남긴 읽지 않은 보고는 매일 깨우기를 건너뛰게 하지 않는다")
    void unreadEventReportDoesNotSkipDailyWake() throws InterruptedException {
        listing("m1");
        stub().willAnswer(command -> answer(eventFinding("m1")));
        ProactiveCheck event = wakeOnce();
        assertThat(event.hasReport()).as("알린 항목이 있어 보고를 남긴다").isTrue();

        Long scheduled = wake(user, agent, nothingNewOutput());

        assertThat(checks.findById(scheduled).orElseThrow().skippedReason()).isNotEqualTo(CheckSkippedReason.UNREAD_REPORT);
    }


    @Test
    @DisplayName("사건 실행은 다음 매일 깨우기의 「지난 살펴보기」 와 기억 변화의 시작 경계를 옮기지 않는다")
    void eventCheckDoesNotMoveDailyWakeBoundary() throws InterruptedException {
        Long daily = wake(user, agent, nothingNewOutput());
        Instant dailyEnded = checks.findById(daily).orElseThrow().finishedAt();
        listing("m1");
        wakeOnce();
        clock.set(clock.instant().plus(Duration.ofMinutes(15)));

        wake(user, agent, nothingNewOutput());

        assertThat(stub().received().getLast().input()).contains("- 지난 살펴보기: " + serviceTime(dailyEnded));
    }
}

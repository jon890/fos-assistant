package com.bifos.assistant.testsupport;

import com.bifos.assistant.browser.application.FakeBrowserScreens;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;

import com.bifos.assistant.people.infra.AllowedPersonRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageContents;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.crypto.application.DataKeyService;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.runtime.application.dto.SessionRuntime;
import com.bifos.assistant.shared.auth.UserAccessRevoked;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.usage.execution.application.LiveRunEvents;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.StaticApplicationContext;

class IntegrationTestIsolationTest {

    private static final Instant FIXED = Instant.parse("2020-01-01T00:00:00Z");

    private final TrackingBackgroundTasks tasks = new TrackingBackgroundTasks();
    private final StubHermesRunsClient stub = new StubHermesRunsClient();
    private final TestClock clock = new TestClock();
    private final DataKeyService dataKeys = mock(DataKeyService.class);
    private final ConversationRepository conversations = mock(ConversationRepository.class);
    private final ChatMessageContents messageContents = new ChatMessageContents(dataKeys, conversations, clock);
    private final FailingAccessRevoker revoker = new FailingAccessRevoker();
    private final ConnectorChangeRecorder recorder = new ConnectorChangeRecorder();
    private final FakeBrowserRuntime browsers = new FakeBrowserRuntime();
    private final LiveRunEvents liveEvents = new LiveRunEvents();
    private final StaticApplicationContext context = new StaticApplicationContext();


    @BeforeEach
    void setUp() {
        context.getBeanFactory().registerSingleton("tasks", tasks);
        context.getBeanFactory().registerSingleton("stub", stub);
        context.getBeanFactory().registerSingleton("clock", clock);
        context.getBeanFactory().registerSingleton("acp", new FakeAcpAgent());
        context.getBeanFactory().registerSingleton("dataKeys", dataKeys);
        context.getBeanFactory().registerSingleton("messageContents", messageContents);
        context.getBeanFactory().registerSingleton("scheduler", new CapturingTaskScheduler());
        context.getBeanFactory().registerSingleton("retryThreads", new WakeRetryThreads());
        context.getBeanFactory().registerSingleton("recorder", recorder);
        context.getBeanFactory().registerSingleton("revoker", revoker);
        context.getBeanFactory().registerSingleton("results", new TestAutoTurnResultSource());
        context.getBeanFactory().registerSingleton("failing", new AttentionTestCandidates.FailingCandidates());
        context.getBeanFactory().registerSingleton("counting", new AttentionTestCandidates.ReadCountingCandidates());
        context.getBeanFactory().registerSingleton("browsers", browsers);
        context.getBeanFactory().registerSingleton("liveEvents", liveEvents);
        context.getBeanFactory().registerSingleton("relays", new EchoCdpRelayConnector());
        context.getBeanFactory().registerSingleton("cdpTargets", new FakeCdpTargets());
        context.getBeanFactory().registerSingleton("browserScreens", new FakeBrowserScreens(List::of, tab -> null, Map::of, url -> null));
        context.getBeanFactory().registerSingleton("loginJudgeRuns", new SwitchableLoginJudgeRuns(null));
        context.getBeanFactory().registerSingleton("contentStarter", new RecordingContentDraftJobStarter());
        context.getBeanFactory().registerSingleton("webPush", new RecordingWebPushClient());
        context.getBeanFactory().registerSingleton("linkWeb", new FakeLinkImageWeb());
        context.getBeanFactory().registerSingleton("primaries", new TestPrimaryAgents(mock(AllowedPersonRepository.class)));
        context.refresh();
        stub.willReportSessionRuntime(new SessionRuntime("model", "provider"));
        clock.set(FIXED);
        revoker.fail();
        recorder.start();
        browsers.create("profile");
        browsers.failingActions().add("list");
    }


    @AfterEach
    void tearDown() {
        context.close();
    }


    @Test
    @DisplayName("띄운 작업이 끝나면 afterTest 가 돌아오고 대역 응답과 시계의 고정 시각, 켜 둔 대역을 되돌린다")
    void returnsAfterTasksFinishAndResetsDoubles() throws InterruptedException {
        CountDownLatch mayFinish = new CountDownLatch(1);
        tasks.start("short-task", () -> awaitQuietly(mayFinish));
        Thread.ofVirtual().start(mayFinish::countDown);

        IntegrationTestIsolation.afterTest(context, Duration.ofSeconds(5));

        assertThat(stub.readSessionRuntime("url", "profile", "session"))
            .as("대역에 넣어 둔 세션 응답이 비워져야 한다")
            .isNull();
        assertThat(clock.instant()).as("시계가 고정 시각에서 풀려야 한다").isNotEqualTo(FIXED);
        verify(dataKeys).forgetCachedKeys();
        assertThatCode(() -> revoker.on(new UserAccessRevoked(1L)))
            .as("켜 둔 폐기 실패 대역이 꺼져야 한다")
            .doesNotThrowAnyException();
        recorder.on(new ConnectorActionChanged(1L, UUID.randomUUID()));
        assertThat(recorder.seen()).as("켜 둔 사건 기록 대역이 꺼져야 한다").isEmpty();
        assertThat(browsers.containers()).as("브라우저 대역의 컨테이너가 비워져야 한다").isEmpty();
        assertThatCode(browsers::list).as("브라우저 대역에 넣어 둔 실패가 비워져야 한다").doesNotThrowAnyException();
        assertThat(browsers.create("profile")).as("컨테이너 번호를 처음부터 세야 한다").isEqualTo("c1");
    }


    @Test
    @DisplayName("붙잡힌 작업이 있으면 그 스레드 이름을 담아 실패하고 대역과 시계는 되돌린다")
    void failsWithHeldThreadNameAndStillResetsDoubles() throws InterruptedException {
        CountDownLatch hold = new CountDownLatch(1);
        Thread held = tasks.start("held-turn", () -> awaitQuietly(hold));
        try {
            assertThatThrownBy(() -> IntegrationTestIsolation.afterTest(context, Duration.ofMillis(100)))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("held-turn");

            assertThat(stub.readSessionRuntime("url", "profile", "session"))
                .as("실패해도 대역에 넣어 둔 세션 응답이 비워져야 한다")
                .isNull();
            assertThat(clock.instant()).as("실패해도 시계가 고정 시각에서 풀려야 한다").isNotEqualTo(FIXED);
            verify(dataKeys).forgetCachedKeys();
        } finally {
            hold.countDown();
            held.join();
        }
    }


    @Test
    @DisplayName("한 대역의 reset 이 던져도 설정과 다른 대역은 되돌리고, 처음 예외에 뒤의 예외를 붙여 던진다")
    void resetsSettingsAndOtherDoublesWhenOneDoubleResetThrows() {
        OverridableLiveProperties<String> setting = new OverridableLiveProperties<>(LiveProperties.fixed(String.class, "startup"));
        setting.override("changed");
        StaticApplicationContext broken = new StaticApplicationContext();
        try {
            broken.getBeanFactory().registerSingleton("tasks", new TrackingBackgroundTasks());
            broken.getBeanFactory().registerSingleton("setting", setting);
            broken.getBeanFactory().registerSingleton("stub", new StubHermesRunsClient() {
                @Override
                public void reset() {
                    throw new IllegalStateException("stub reset failed");
                }
            });
            broken.getBeanFactory().registerSingleton("clock", clock);
            broken.getBeanFactory().registerSingleton("acp", new FakeAcpAgent());
            broken.getBeanFactory().registerSingleton("dataKeys", dataKeys);
            broken.getBeanFactory().registerSingleton("messageContents", messageContents);
            broken.getBeanFactory().registerSingleton("scheduler", new CapturingTaskScheduler());
            broken.getBeanFactory().registerSingleton("retryThreads", new WakeRetryThreads() {
                @Override
                public void reset() {
                    throw new IllegalStateException("retry reset failed");
                }
            });
            broken.getBeanFactory().registerSingleton("recorder", recorder);
            broken.getBeanFactory().registerSingleton("revoker", revoker);
            broken.getBeanFactory().registerSingleton("results", new TestAutoTurnResultSource());
            broken.getBeanFactory().registerSingleton("failing", new AttentionTestCandidates.FailingCandidates());
            broken.getBeanFactory().registerSingleton("counting", new AttentionTestCandidates.ReadCountingCandidates());
            broken.getBeanFactory().registerSingleton("browsers", browsers);
            broken.getBeanFactory().registerSingleton("relays", new EchoCdpRelayConnector());
            broken.getBeanFactory().registerSingleton("cdpTargets", new FakeCdpTargets());
            broken.getBeanFactory().registerSingleton("browserScreens", new FakeBrowserScreens(List::of, tab -> null, Map::of, url -> null));
            broken.getBeanFactory().registerSingleton("loginJudgeRuns", new SwitchableLoginJudgeRuns(null));
            broken.getBeanFactory().registerSingleton("contentStarter", new RecordingContentDraftJobStarter());
            broken.getBeanFactory().registerSingleton("webPush", new RecordingWebPushClient());
            broken.getBeanFactory().registerSingleton("linkWeb", new FakeLinkImageWeb());
            broken.getBeanFactory().registerSingleton("primaries", new TestPrimaryAgents(mock(AllowedPersonRepository.class)));
            broken.refresh();

            assertThatThrownBy(() -> IntegrationTestIsolation.afterTest(broken, Duration.ofSeconds(5)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("stub reset failed")
                .satisfies(thrown -> assertThat(thrown.getSuppressed())
                    .as("뒤에 던진 대역의 예외가 붙어야 한다")
                    .extracting(Throwable::getMessage)
                    .containsExactly("retry reset failed"));

            assertThat(setting.current()).as("바꾼 설정이 기동 값으로 돌아와야 한다").isEqualTo("startup");
            assertThat(clock.instant()).as("던진 대역 뒤의 시계도 고정 시각에서 풀려야 한다").isNotEqualTo(FIXED);
            verify(dataKeys).forgetCachedKeys();
            assertThatCode(() -> revoker.on(new UserAccessRevoked(1L)))
                .as("던진 대역 뒤의 폐기 실패 대역도 꺼져야 한다")
                .doesNotThrowAnyException();
            recorder.on(new ConnectorActionChanged(1L, UUID.randomUUID()));
            assertThat(recorder.seen()).as("던진 대역 뒤의 사건 기록 대역도 꺼져야 한다").isEmpty();
        } finally {
            broken.close();
        }
    }


    @Test
    @DisplayName("앞 검사가 시계를 미래로 옮겨도 다음 검사는 재사용된 대화 번호의 새 주인으로 본문을 푼다")
    void reloadsConversationOwnerAfterTestClockMovesBack() throws InterruptedException {
        var message = mock(ChatMessage.class);
        when(message.id()).thenReturn(1L);
        when(message.conversationId()).thenReturn(2L);
        when(message.contentKeyId()).thenReturn(3L);
        when(message.storedContent()).thenReturn("sealed");
        when(conversations.findOwnerId(2L)).thenReturn(Optional.of(11L)).thenReturn(Optional.of(22L));
        when(dataKeys.open(any(), any(Long.class), anyString(), anyString()))
            .thenAnswer(invocation -> Optional.of("owner=" + invocation.getArgument(1)));
        clock.set(Instant.parse("2100-01-01T00:00:00Z"));
        assertThat(messageContents.open(message)).isEqualTo("owner=11");

        IntegrationTestIsolation.afterTest(context, Duration.ofSeconds(5));

        assertThat(messageContents.open(message)).isEqualTo("owner=22");
    }


    @Test
    @DisplayName("앞 검사가 맡겨 둔 막힌 도구 호출은 같은 실행 번호를 다시 받은 다음 검사의 스트림에 들어가지 않는다")
    void forgetsHeldBlockedToolsForReusedExecutionId() throws InterruptedException {
        liveEvents.showBlocked(7L, "call-1", "mcp_tool", "막았다", "key");

        IntegrationTestIsolation.afterTest(context, Duration.ofSeconds(5));

        List<RunEvent> received = new ArrayList<>();
        liveEvents.open(7L, received::add).close();
        assertThat(received).isEmpty();
    }


    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}

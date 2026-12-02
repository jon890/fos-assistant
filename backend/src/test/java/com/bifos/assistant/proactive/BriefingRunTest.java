package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.chat.turn.application.TurnHandle;
import com.bifos.assistant.hermes.application.dto.HermesRunCommand;
import com.bifos.assistant.hermes.application.dto.HermesRunEvent;
import com.bifos.assistant.hermes.infra.HermesRunEventStream;
import com.bifos.assistant.runtime.domain.ToolDetailScope;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.task.application.BriefingSchedules;
import com.bifos.assistant.task.application.TaskRunStarter;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.task.infra.TaskRunRepository;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.TestPrimaryAgents;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 아침 브리핑 발화가 기본 대화에서 살펴보기 계기 BRIEFING 으로 돌아 답 하나와 푸시 한 줄을 남긴다(docs/features/chat/single-chat-ui/spec.md 의
 * REQ11, REQ12). 사용자의 전문 에이전트 하나에 대역 플러그인 연결이 붙어 있고 판정 plugin 이 깔린 설치 상태다. 대역 Hermes 가 답한다.
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
class BriefingRunTest extends EventWatchTestSupport {

    /** Asia/Seoul 2026-11-03 07:00 이다. */
    private static final Instant SEVEN = Instant.parse("2026-11-02T22:00:00Z");
    private static final String BRIEFING = "좋은 아침이에요. 오늘 10시 회의 전에 답장할 메일이 하나 있어요.";

    @Autowired
    BriefingSchedules briefings;

    @Autowired
    TaskRunStarter starter;

    @Autowired
    TaskRunRepository runs;

    @Autowired
    RoomConversations rooms;

    @Autowired
    ChatMessageRepository messages;

    @Autowired
    ChatService chat;

    @Autowired
    TestPrimaryAgents primaries;

    @Autowired
    HermesRunEventStream eventStream;

    @Autowired
    TurnCancellation turns;

    private Agent primary;
    private Task task;


    @BeforeEach
    void prepareBriefing() {
        primary = primaries.make(user, newAgent(user));
        when(connector.readToolGuard(anyString())).thenReturn(true);
        task = briefings.ensure(user.id()).orElseThrow();
    }


    @AfterEach
    void cleanRuns() {
        jdbc.update("DELETE FROM task_run WHERE owner_user_id = ?", user.id());
    }


    @Test
    @DisplayName("7시 브리핑은 기본 대화에 답 하나와 첫 안내 줄을 남기고 MORNING_BRIEFING 한 건을 만든다. 옮긴 줄과 알림 줄은 없고 둘째 날은 안내 줄이 없다")
    void leavesAnswerAndPushInRoom() throws InterruptedException {
        answerWith(BRIEFING);

        TaskRun finished = fire(SEVEN);
        // 알림 줄과 옮긴 줄은 가상 스레드가 적는다. 다 끝난 뒤에도 답과 안내 줄만 있어야 한다
        awaitIdle();

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        Conversation room = rooms.find(user.id()).orElseThrow();
        List<ChatMessage> history = messages.findByConversationIdOrderByIdAsc(room.id());
        assertThat(history).extracting(ChatMessage::role).containsExactly(MessageRole.ASSISTANT, MessageRole.SYSTEM);
        assertThat(history.getFirst().content()).isEqualTo(BRIEFING);
        assertThat(history.getFirst().executionId()).as("작업 과정을 여는 실행 번호").isNotNull();
        assertThat(history.getLast().content()).contains("설정의 「아침 브리핑」");
        assertThat(jdbc.queryForList(
            "SELECT kind, title, body, target_public_id FROM notification WHERE user_id = ?", user.id()))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.get("KIND")).isEqualTo("MORNING_BRIEFING");
                    assertThat(row.get("BODY")).as("정한 글이고 모델 답을 넣지 않는다").isEqualTo("오늘 아침 브리핑이 도착했어요");
                    assertThat(UuidBytes.uuid((byte[])row.get("TARGET_PUBLIC_ID"))).as("누르면 기본 대화").isEqualTo(room.publicId());
                });
        HermesRunCommand sent = stub().received().getLast();
        assertThat(sent.input()).contains("지금 시각: 2026-11-03T07:00 (Asia/Seoul)", agent.code())
            .doesNotContain(primary.code() + ",");
        assertThat(sent.instructions()).contains("아침 브리핑", "# 맡길 수 있는 에이전트").doesNotContain("<fos-check-result>");
        ProactiveCheck check = checks.findById(finished.proactiveCheckId()).orElseThrow();
        assertThat(check.trigger()).isEqualTo(CheckTrigger.BRIEFING);
        assertThat(check.conversationId()).isEqualTo(room.id());
        assertThat(check.writesAllowed()).as("쓰기는 승인 카드로 간다").isTrue();

        fire(SEVEN.plusSeconds(86_400));

        assertThat(messages.findByConversationIdOrderByIdAsc(room.id()))
            .filteredOn(message -> message.content().contains("설정의 「아침 브리핑」"))
            .as("끄는 길 안내는 첫 브리핑 뒤에만")
            .hasSize(1);
    }


    @Test
    @DisplayName("06:00 에 끝난 브리핑은 대화에만 남고 알림이 없다")
    void quietHoursSkipPush() throws InterruptedException {
        answerWith(BRIEFING);

        fire(SEVEN.minusSeconds(3_600));

        assertThat(messages.findByConversationIdOrderByIdAsc(rooms.find(user.id()).orElseThrow().id()))
            .extracting(ChatMessage::content)
            .contains(BRIEFING);
        assertThat(notificationCount(user)).isZero();
    }


    @Test
    @DisplayName("[SILENT] 로 답한 브리핑은 대화와 알림을 남기지 않는다")
    void silentLeavesNothing() throws InterruptedException {
        answerWith("  [SILENT]\n");

        TaskRun finished = fire(SEVEN);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(messages.findByConversationIdOrderByIdAsc(rooms.find(user.id()).orElseThrow().id())).isEmpty();
        assertThat(notificationCount(user)).isZero();
    }


    @Test
    @DisplayName("맡길 연결이 없으면 Hermes 를 부르지 않고 NO_CONNECTIONS 로 건너뛴다")
    void noConnectionsSkipsBeforeHermes() throws InterruptedException {
        jdbc.update("DELETE FROM agent_connector_binding WHERE agent_id = ?", agent.id());

        TaskRun finished = fire(SEVEN);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(finished.reason()).isEqualTo(TaskRunReason.NO_CONNECTIONS);
        assertThat(stub().received()).isEmpty();
        assertThat(notificationCount(user)).isZero();
    }


    @Test
    @DisplayName("기본 비서의 profile 에 판정 plugin 이 없으면 BLOCKED 로 건너뛴다")
    void missingToolGuardBlocks() throws InterruptedException {
        when(connector.readToolGuard(primary.hermesProfile())).thenReturn(false);

        TaskRun finished = fire(SEVEN);

        assertThat(finished.reason()).isEqualTo(TaskRunReason.BLOCKED);
        assertThat(stub().received()).isEmpty();
    }


    @Test
    @DisplayName("살펴보기의 도구 호출 상한을 넘어도 브리핑은 멈추지 않는다")
    void briefingIgnoresToolLimit() throws InterruptedException {
        answerWith(BRIEFING);
        HermesRunEvent[] tools = new HermesRunEvent[60];
        for (int i = 0; i < tools.length; i++) {
            tools[i] = new HermesRunEvent("tool.started", null, "mcp__fos_assistant__agent_status", "call-" + i, null, null);
        }
        doAnswer(invocation -> {
            Consumer<HermesRunEvent> onEvent = invocation.getArgument(3);
            for (HermesRunEvent event : tools) {
                onEvent.accept(event);
            }
            return null;
        })
            .when(eventStream)
            .open(any(), any(), any(), any(), any(), any(ToolDetailScope.class));

        TaskRun finished = fire(SEVEN);

        assertThat(checks.findById(finished.proactiveCheckId()).orElseThrow().errorCode()).isNull();
        assertThat(finished.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
    }


    @Test
    @DisplayName("날을 넘긴 첫 브리핑은 어제 이야기를 먼저 요약하고 그 요약 단락을 브리핑 입력 앞에 붙인다")
    void briefingRollsRoomDay() throws InterruptedException {
        stub().willAnswer(command -> command.input().startsWith("[대화 요약 요청]")
            ? answer("등산 준비를 이야기했다")
            : answer(BRIEFING));
        clock.set(SEVEN.minusSeconds(43_200));
        chat.send(user, rooms.findOrCreate(user).id(), "다음 주에 등산 가", null);

        fire(SEVEN);

        List<HermesRunCommand> sent = stub().received();
        assertThat(sent).anySatisfy(command -> assertThat(command.input()).startsWith("[대화 요약 요청]"));
        assertThat(sent.getLast().input()).contains("[어제까지의 대화 요약]", "등산 준비를 이야기했다", "아침 브리핑을 시작한다");
    }


    @Test
    @DisplayName("7시에 기본 대화의 답이 돌고 있으면 발화가 QUEUED 로 남고, 그 답이 끝난 뒤 tick 에서 돈다")
    void waitsForRunningTurn() throws InterruptedException {
        answerWith(BRIEFING);
        Conversation room = rooms.findOrCreate(user);
        clock.set(SEVEN);
        TaskRun run = runs.save(TaskRun.queued(task.id(), user.id(), SEVEN, SEVEN));
        TurnHandle busy = turns.open(user.id(), room.id());
        try {
            starter.startQueued(SEVEN);
            assertThat(runs.findById(run.id()).orElseThrow().status()).isEqualTo(TaskRunStatus.QUEUED);
        } finally {
            turns.close(busy);
        }

        starter.startQueued(SEVEN.plusSeconds(30));
        awaitIdle();
        starter.startQueued(SEVEN.plusSeconds(31));

        assertThat(runs.findById(run.id()).orElseThrow().status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(messages.findByConversationIdOrderByIdAsc(room.id())).extracting(ChatMessage::content).contains(BRIEFING);
    }


    @Test
    @DisplayName("열지 않은 앞 브리핑이 있어도 다음 날 브리핑이 돈다")
    void unreadBriefingDoesNotSkip() throws InterruptedException {
        answerWith(BRIEFING);
        fire(SEVEN);

        TaskRun second = fire(SEVEN.plusSeconds(86_400));

        assertThat(second.status()).isEqualTo(TaskRunStatus.SUCCEEDED);
        assertThat(second.reason()).isNull();
    }


    /** 그 시각에 발화 줄 하나를 열고 끝난 결과를 발화 줄에 회복할 때까지 돌린다. */
    private TaskRun fire(Instant at) throws InterruptedException {
        clock.set(at);
        TaskRun run = runs.save(TaskRun.queued(task.id(), user.id(), at, at));
        starter.startQueued(at);
        awaitIdle();
        starter.startQueued(at.plusSeconds(1));
        return runs.findById(run.id()).orElseThrow();
    }


    private void answerWith(String output) {
        stub().willAnswer(command -> answer(output));
    }


    /** 저장소의 {@code BINARY(16)} 공개 식별자를 읽는다. */
    private static final class UuidBytes {
        static UUID uuid(byte[] bytes) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            return new UUID(buffer.getLong(), buffer.getLong());
        }
    }
}

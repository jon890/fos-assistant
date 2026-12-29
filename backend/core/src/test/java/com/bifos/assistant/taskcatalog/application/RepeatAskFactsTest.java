package com.bifos.assistant.taskcatalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.proactive.check.suggest.application.TaskSuggestResults;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Ask;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Facts;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.RepeatTask;
import com.bifos.assistant.proactive.check.application.dto.SuggestContext.Repeats;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.TaskService;
import com.bifos.assistant.task.application.dto.TaskDetail;
import com.bifos.assistant.task.config.TaskProperties;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskState;
import com.bifos.assistant.task.domain.type.TriggerType;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

/** 예약 카드의 재료를 모을 때의 상한과 읽기 실패를 본다(docs/features/proactive/repeat-schedule/design.md 의 「입력」, 「실패 처리」). 값은 합성이다. */
class RepeatAskFactsTest {

    private static final Instant NOW = Instant.parse("2026-12-14T00:00:00Z");
    private static final int TASKS_MAX = 2;

    private final ChatMessageRepository messages = mock(ChatMessageRepository.class);
    private final TaskService tasks = mock(TaskService.class);
    private final TaskSuggestResults results = mock(TaskSuggestResults.class);
    private final CurrentUser user = new CurrentUser(7L, "ask@example.com", "사용자A", 1L, UserRole.MEMBER);
    private final RepeatAskFacts facts = new RepeatAskFacts(messages, tasks,
        new TaskProperties("-", Duration.ofMinutes(2), Duration.ofMinutes(10), TASKS_MAX, Duration.ofMinutes(15), 48, false, "-"), results);


    @BeforeEach
    void three() {
        asks("하나", "둘", "셋");
        when(tasks.list(user)).thenReturn(List.of());
        when(results.since(anyLong(), any())).thenReturn(List.of());
    }


    @Test
    @DisplayName("부탁은 30일 전부터 200개까지 읽고, 글은 줄바꿈을 빈칸으로 바꿔 80자까지만 둔다. 이모지도 한 글자로 센다")
    void limitsAsks() {
        asks("할 일\n 정리해 줘", "가".repeat(80), "🙂".repeat(81));

        Facts<Ask> asks = facts.asks(user, NOW);

        verify(messages).findAsksSince(7L, NOW.minus(Duration.ofDays(30)), PageRequest.of(0, 200));
        assertThat(asks.items()).extracting(Ask::text).containsExactly("할 일 정리해 줘", "가".repeat(80), "🙂".repeat(80));
    }


    @Test
    @DisplayName("풀 수 없는 메시지와 글이 없는 메시지는 그 부탁만 빼고, 남은 부탁이 3개보다 적으면 예약 카드의 재료만 없다")
    void skipsUnreadableAsks() {
        asks("하나", ChatMessage.UNREADABLE_CONTENT, " ", "둘", "셋");
        assertThat(facts.asks(user, NOW).items()).extracting(Ask::text).containsExactly("하나", "둘", "셋");

        asks("하나", ChatMessage.UNREADABLE_CONTENT, "둘");
        assertThat(facts.asks(user, NOW).items()).as("예약 카드를 고르지 않아도 부탁은 남는다").extracting(Ask::text).containsExactly("하나", "둘");
        assertThat(of()).isEqualTo(Repeats.NONE);
    }


    @Test
    @DisplayName("예약 작업이 상한에 닿으면 재료가 없고, 그보다 적으면 반복 작업만 멈춤 여부와 함께 준다")
    void taskLimitAndRepeatingTasks() {
        TaskDetail paused = task("날씨 알림", TriggerType.CRON, TaskState.PAUSED);
        TaskDetail once = task("한 번 알림", TriggerType.ONCE, TaskState.ACTIVE);

        when(tasks.list(user)).thenReturn(List.of(paused));
        assertThat(of().tasks()).containsExactly(new RepeatTask("날씨 알림", "0 7 * * *", true));
        when(tasks.list(user)).thenReturn(List.of(once));
        assertThat(of()).satisfies(repeats -> {
            assertThat(repeats.present()).isTrue();
            assertThat(repeats.tasks()).isEmpty();
        });

        when(tasks.list(user)).thenReturn(List.of(paused, once));
        assertThat(of()).isEqualTo(Repeats.NONE);
    }


    @Test
    @DisplayName("종료일까지 다 돈 작업은 이미 예약된 일로 주지 않는다")
    void leavesOutEndedTask() {
        TaskDetail ended = new TaskDetail(task("감기약 먹기", TriggerType.CRON, TaskState.ACTIVE).task(), null, null, null, true);
        when(tasks.list(user)).thenReturn(List.of(ended));

        assertThat(of().tasks()).isEmpty();
    }


    @Test
    @DisplayName("켜진 아침 브리핑은 반복 예약 작업에 들고 예약 작업 상한에는 세지 않는다. 브리핑을 읽지 못하면 재료를 모두 뺀다")
    void activeBriefingIsScheduledWork() {
        TaskDetail weather = task("날씨 알림", TriggerType.CRON, TaskState.ACTIVE);
        Task briefing = task("아침 브리핑", TriggerType.CRON, TaskState.ACTIVE).task();
        when(tasks.list(user)).thenReturn(List.of(weather));
        when(tasks.activeBriefing(user)).thenReturn(Optional.of(briefing));

        assertThat(of().tasks())
            .containsExactly(new RepeatTask("날씨 알림", "0 7 * * *", false), new RepeatTask("아침 브리핑", "0 7 * * *", false));

        when(tasks.activeBriefing(user)).thenThrow(new IllegalStateException("briefing"));
        assertThat(of()).isEqualTo(Repeats.NONE);
    }


    @Test
    @DisplayName("지난 부탁, 예약 작업, 쉬는 제안 가운데 하나라도 읽지 못하면 재료를 모두 뺀다. 풀지 못한 작업 제목과 카드도 읽지 못한 것이다")
    void dropsAllWhenOneFails() {
        when(tasks.list(user)).thenThrow(new IllegalStateException("tasks"));
        assertThat(of()).as("예약 작업").isEqualTo(Repeats.NONE);

        TaskDetail unreadable = task(Task.UNREADABLE_CONTENT, TriggerType.CRON, TaskState.ACTIVE);
        doReturn(List.of(unreadable)).when(tasks).list(user);
        assertThat(of()).as("풀지 못한 작업 제목").isEqualTo(Repeats.NONE);

        doReturn(List.of()).when(tasks).list(user);
        ProactiveCheck check = mock(ProactiveCheck.class);
        when(check.outcome()).thenReturn(CheckOutcome.FINDINGS);
        when(results.since(anyLong(), any())).thenReturn(List.of(check));
        when(results.cardsOf(check)).thenReturn(List.of());
        assertThat(of()).as("풀지 못한 카드").isEqualTo(Repeats.NONE);

        when(messages.findAsksSince(anyLong(), any(), any())).thenThrow(new IllegalStateException("messages"));
        assertThat(facts.asks(user, NOW)).as("지난 부탁은 없음이 아니라 읽지 못함이다").isEqualTo(Facts.unread());
        assertThat(of()).as("지난 부탁").isEqualTo(Repeats.NONE);
    }


    private Repeats of() {
        return facts.of(user, NOW, facts.asks(user, NOW), Map.of());
    }


    private void asks(String... texts) {
        List<ChatMessage> found = Arrays.stream(texts).map(text -> ChatMessage.fromUser(1L, 7L, text, NOW)).toList();
        when(messages.findAsksSince(eq(7L), any(), any())).thenReturn(found);
    }


    private static TaskDetail task(String title, TriggerType type, TaskState state) {
        Task task = mock(Task.class);
        when(task.title()).thenReturn(title);
        when(task.type()).thenReturn(type);
        when(task.state()).thenReturn(state);
        when(task.cronExpr()).thenReturn("0 7 * * *");
        return new TaskDetail(task, null);
    }
}

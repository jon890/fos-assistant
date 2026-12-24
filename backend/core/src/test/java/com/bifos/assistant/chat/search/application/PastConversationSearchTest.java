package com.bifos.assistant.chat.search.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.search.application.dto.PastSearchQuery;
import com.bifos.assistant.chat.search.application.dto.PastSearchResult;
import com.bifos.assistant.chat.search.infra.PastLines;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 한 번에 보는 줄 수와 시간 상한, 이어 보기의 경계를 본다. 저장소의 조건은 {@code McpConversationToolTest} 가 본다. */
class PastConversationSearchTest {
    private static final Instant NOW = Instant.parse("2026-12-20T00:00:00Z");
    private static final PastSearchQuery QUERY = new PastSearchQuery("달빛식당", null, null, null);

    private final PastLines lines = mock(PastLines.class);
    private final PastLineViews views = mock(PastLineViews.class);
    private final Clock clock = mock(Clock.class);
    private final AgentExecution execution = mock(AgentExecution.class);
    private final PastConversationSearch search = new PastConversationSearch(lines, views, new ServiceTimeProperties("Asia/Seoul"), clock);
    private final List<Long> opened = new ArrayList<>();
    private long total;


    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(NOW);
        when(views.currentQuestion(execution)).thenReturn(Long.MAX_VALUE);
        when(views.of(any(), any())).thenReturn(List.of());
        when(lines.ids(eq(7L), any(), anyLong(), any(), any(), anyInt())).thenAnswer(call -> {
            long newest = Math.min(total, call.<Long>getArgument(2) - 1);
            return LongStream.iterate(newest, id -> id > 0, id -> id - 1).limit(call.<Integer>getArgument(5)).boxed().toList();
        });
        when(lines.lines(eq(7L), any())).thenAnswer(call -> {
            Collection<Long> ids = call.getArgument(1);
            opened.addAll(ids);
            return ids.stream().map(PastConversationSearchTest::message).toList();
        });
    }


    @Test
    @DisplayName("5,000줄이면 한 번에 끝나고, 5,001줄이면 이어 볼 자리를 주며 이어 보면 빠짐과 겹침이 없다")
    void continuesPastScanLimit() {
        total = PastConversationSearch.SCAN_LIMIT;
        assertThat(search.search(7L, execution, QUERY).nextCursor()).isNull();

        opened.clear();
        total = PastConversationSearch.SCAN_LIMIT + 1L;
        PastSearchResult first = search.search(7L, execution, QUERY);
        PastSearchResult second = search.search(7L, execution, new PastSearchQuery("달빛식당", null, null, first.nextCursor()));

        assertThat(first.scanned()).isEqualTo(5_000);
        assertThat(second.scanned()).isEqualTo(1);
        assertThat(second.nextCursor()).isNull();
        assertThat(opened).hasSize(5_001).doesNotHaveDuplicates();
    }


    @Test
    @DisplayName("시간 상한을 넘으면 그때까지 본 것과 이어 볼 자리를 주고, 느려도 한 묶음은 본다")
    void stopsAtTimeLimit() {
        total = 3_000;
        when(clock.instant()).thenReturn(NOW, NOW.plusMillis(700), NOW.plusMillis(1_500));

        PastSearchResult result = search.search(7L, execution, QUERY);

        assertThat(result.scanned()).isEqualTo(2 * PastConversationSearch.BATCH);
        assertThat(result.nextCursor()).startsWith((3_000 - 1_000 + 1) + ".");
        assertThat(result.searchedFrom()).isNotNull();
        when(clock.instant()).thenReturn(NOW, NOW.plusSeconds(9));
        assertThat(search.search(7L, execution, QUERY).scanned()).isEqualTo(PastConversationSearch.BATCH);
    }


    @Test
    @DisplayName("데이터베이스 실패를 빈 결과로 바꾸지 않고, 질문이나 기간이 바뀐 이어 볼 자리는 거절한다")
    void surfacesFailureAndForeignCursor() {
        total = 6_000;
        String cursor = search.search(7L, execution, QUERY).nextCursor();
        assertThat(cursor).doesNotContain("달빛");
        assertThatThrownBy(() -> new PastSearchQuery("햇빛식당", null, null, cursor).before()).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> new PastSearchQuery("달빛식당", null, null, "아무 글").before()).isInstanceOf(ApiException.class);

        when(lines.lines(eq(7L), any())).thenThrow(new IllegalStateException("down"));
        assertThatThrownBy(() -> search.search(7L, execution, QUERY)).isInstanceOf(IllegalStateException.class);
    }


    private static ChatMessage message(long id) {
        ChatMessage message = mock(ChatMessage.class);
        when(message.id()).thenReturn(id);
        when(message.conversationId()).thenReturn(1L);
        when(message.role()).thenReturn(id % 2 == 0 ? MessageRole.ASSISTANT : MessageRole.USER);
        when(message.content()).thenReturn("달빛식당 이야기");
        when(message.createdAt()).thenReturn(NOW.minusSeconds(100_000 - id));
        return message;
    }
}

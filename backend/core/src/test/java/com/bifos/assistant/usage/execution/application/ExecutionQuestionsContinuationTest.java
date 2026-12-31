package com.bifos.assistant.usage.execution.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionQuestionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ExecutionQuestionsContinuationTest {
    private final AgentExecutionRepository runs = mock(AgentExecutionRepository.class);
    private final ExecutionEventRepository events = mock(ExecutionEventRepository.class);
    private final ExecutionQuestions questions = new ExecutionQuestions(mock(ExecutionQuestionRepository.class), runs, events, Clock.systemUTC());
    private final Map<Long, AgentExecution> rows = new HashMap<>();
    private final List<ExecutionEvent> relations = new ArrayList<>();


    @BeforeEach
    void setUp() {
        when(runs.findAllById(any())).thenAnswer(call -> {
            Iterable<Long> ids = call.getArgument(0);
            List<AgentExecution> found = new ArrayList<>();
            ids.forEach(id -> {
                if (rows.containsKey(id)) {
                    found.add(rows.get(id));
                }
            });
            return found;
        });
        when(events.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(any(), any())).thenAnswer(call -> {
            Collection<Long> ids = call.getArgument(0);
            ExecutionEventType type = call.getArgument(1);
            return relations.stream().filter(row -> ids.contains(row.executionId()) && row.eventType() == type).toList();
        });
    }


    @Test
    @DisplayName("여러 이어 가기를 층마다 읽고 하위 실행을 이은 경우도 같은 처음 질문으로 모은다")
    void readsInBatches() {
        row(1L, 7L, 2L, 1L, 100L);
        row(2L, 7L, 2L, 1L, null);
        row(3L, 7L, 2L, 3L, null);
        row(4L, 7L, 2L, 4L, null);
        row(5L, 7L, 2L, 5L, null);
        continued(3L, 2L);
        continued(4L, 3L);
        continued(5L, 2L);

        assertThat(questions.continuedQuestionIds(7L, List.of(3L, 4L, 5L))).containsExactlyInAnyOrderEntriesOf(
            Map.of(3L, 100L, 4L, 100L, 5L, 100L));
        // 마지막 질문을 읽는 층까지 세 층이며, 루트 수가 아니라 층 수만큼 사건을 읽는다.
        verify(events, times(6)).findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(any(), any());
        verify(runs, times(5)).findAllById(any());
    }


    @Test
    @DisplayName("다른 사용자와 대화, 어긋난 번호, 중지와 여러 앞 실행은 묶지 않는다")
    void refusesUnverifiedLinks() {
        row(1L, 7L, 2L, 1L, 100L);
        row(2L, 8L, 2L, 2L, 101L);
        row(3L, 7L, 9L, 3L, 102L);
        row(4L, 7L, 2L, 3L, null);
        for (long id = 10; id <= 19; id++) {
            row(id, 7L, 2L, id, null);
        }
        continued(10L, 2L);
        continued(11L, 3L);
        continued(12L, 13L);
        continued(13L, 12L);
        continued(14L, 9L);
        continued(15L, 1L);
        continued(15L, 2L);
        continued(16L, 1L);
        relations.add(ExecutionEvent.stoppedFrom(16L, -2, 1L, Instant.EPOCH));
        relations.add(ExecutionEvent.builder().executionId(17L).eventType(ExecutionEventType.CONTINUED_FROM)
            .detail("bad").sequence(-1).occurredAt(Instant.EPOCH).build());
        continued(18L, 4L);
        continued(19L, 19L);

        assertThat(questions.continuedQuestionIds(7L, List.of(10L, 11L, 12L, 13L, 14L, 15L, 16L, 17L, 18L, 19L)))
            .isEmpty();
    }


    @Test
    @DisplayName("상한을 넘는 이어 가기 사슬의 질문을 추정하지 않는다")
    void boundsDepth() {
        row(1L, 7L, 2L, 1L, 100L);
        for (long id = 2; id <= 18; id++) {
            row(id, 7L, 2L, id, null);
            continued(id, id - 1);
        }

        assertThat(questions.continuedQuestionIds(7L, List.of(18L))).isEmpty();
        verify(events, times(32)).findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(any(), any());
    }


    private void row(Long id, Long user, Long room, Long root, Long question) {
        AgentExecution row = mock(AgentExecution.class);
        when(row.id()).thenReturn(id);
        when(row.userId()).thenReturn(user);
        when(row.conversationId()).thenReturn(room);
        when(row.treeRootId()).thenReturn(root);
        when(row.questionMessageId()).thenReturn(question);
        rows.put(id, row);
    }


    private void continued(Long id, Long prior) {
        relations.add(ExecutionEvent.continuedFrom(id, -1, prior, Instant.EPOCH));
    }
}

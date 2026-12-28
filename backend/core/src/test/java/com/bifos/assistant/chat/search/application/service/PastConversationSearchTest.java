package com.bifos.assistant.chat.search.application.service;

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
import com.bifos.assistant.chat.search.application.dto.PastLineText;
import com.bifos.assistant.chat.search.application.dto.PastLineView;
import com.bifos.assistant.chat.search.application.dto.PastSearchQuery;
import com.bifos.assistant.chat.search.application.dto.PastSearchResult;
import com.bifos.assistant.chat.search.domain.PastLine;
import com.bifos.assistant.chat.search.infra.repository.PastLines;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionTimedOutException;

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
    private final Map<Long, ChatMessage> made = new HashMap<>();
    /** 찾는 낱말이 있는 줄이다. */
    private final Set<Long> matching = new HashSet<>();
    /** 줄마다 따로 정한 글이다. */
    private final Map<Long, String> written = new HashMap<>();
    private long total;


    @BeforeEach
    void setUp() {
        when(clock.instant()).thenReturn(NOW);
        when(views.currentQuestion(execution)).thenReturn(Long.MAX_VALUE);
        when(views.of(any(), any())).thenAnswer(call -> {
            Collection<PastLine> found = call.getArgument(0);
            Function<PastLine, PastLineText> text = call.getArgument(1);
            return found.stream().map(line -> new PastLineView(line.message().id(), NOW.atZone(ZoneOffset.UTC), line.fromUser(),
                text.apply(line).text(), text.apply(line).cut(), List.of(), null)).toList();
        });
        when(lines.ids(eq(7L), any(), anyLong(), any(), any(), anyInt())).thenAnswer(call -> {
            Collection<MessageRole> roles = call.getArgument(1);
            long newest = Math.min(total, call.<Long>getArgument(2) - 1);
            return LongStream.iterate(newest, id -> id > 0, id -> id - 1).filter(id -> roles.contains(role(id)))
                .limit(call.<Integer>getArgument(5)).boxed().toList();
        });
        when(lines.lines(eq(7L), any())).thenAnswer(call -> {
            Collection<Long> ids = call.getArgument(1);
            opened.addAll(ids);
            return messages(ids);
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
        PastSearchResult second = search.search(7L, execution, from(first));

        assertThat(first.scanned()).isEqualTo(5_000);
        assertThat(second.scanned()).isEqualTo(1);
        assertThat(second.nextCursor()).isNull();
        assertThat(opened).hasSize(5_001).doesNotHaveDuplicates();
    }


    @Test
    @DisplayName("한 구간에서 8건을 넘게 맞으면 나머지를 다음 호출에서 점수순으로 받고, 5,000줄 경계의 앞뒤도 빠짐과 겹침이 없다")
    void givesEveryMatchAcrossPages() {
        total = PastConversationSearch.SCAN_LIMIT + 40L;
        matching.addAll(List.of(1L, 39L, 41L, 43L));
        LongStream.range(0, 17).forEach(i -> matching.add(5_001 - 100 * i));

        List<List<Long>> pages = pages(QUERY);

        assertThat(pages).extracting(List::size).containsExactly(8, 8, 3, 2);
        assertThat(pages.stream().flatMap(List::stream).toList()).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(matching);
    }


    @Test
    @DisplayName("비슷한 말을 여섯 넣어도 한 낱말만 맞는 줄이 나오고, 많이 맞은 줄이 먼저이며, 8건이 넘으면 이어 받는다")
    void givesLinesMatchingAnyWord() {
        total = 600;
        for (long id = 101; id <= 117; id += 2) {
            written.put(id, "냉면 이야기 ");
        }
        written.put(11L, "칼국수 맛집 추천 이야기 ");
        written.put(21L, "식당 추천 이야기 ");

        List<List<Long>> pages = pages(new PastSearchQuery("국수집 칼국수 냉면 식당 맛집 추천", null, null, null));

        assertThat(pages).extracting(List::size).containsExactly(8, 3);
        assertThat(pages.getFirst()).startsWith(11L, 21L);
        assertThat(pages.stream().flatMap(List::stream).toList()).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(written.keySet());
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
    @DisplayName("첫 호출이 시간 상한으로 끊긴 뒤 이어 보면, 서버가 느려도 끊긴 구간을 끝까지 다시 풀어 남은 것을 주고 그 앞 구간으로 넘어간다")
    void continuesWindowCutByTime() {
        total = 3_000;
        LongStream.range(0, 12).forEach(i -> matching.add(2_999 - 80 * i));
        matching.addAll(List.of(1_999L, 1_001L, 1L));
        when(clock.instant()).thenReturn(NOW, NOW.plusMillis(700), NOW.plusMillis(1_500));
        PastSearchResult first = search.search(7L, execution, QUERY);
        opened.clear();
        when(clock.instant()).thenReturn(NOW, NOW.plusSeconds(5), NOW.plusSeconds(10));

        PastSearchResult second = search.search(7L, execution, from(first));

        assertThat(numbers(first)).hasSize(8);
        assertThat(numbers(second)).hasSize(4);
        assertThat(second.scanned()).as("끊긴 구간 1,000줄을 그대로 다시 본다").isEqualTo(1_000);
        when(clock.instant()).thenReturn(NOW);
        List<Long> found = new ArrayList<>(numbers(first));
        found.addAll(numbers(second));
        pages(from(second)).forEach(found::addAll);
        assertThat(found).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(matching);
    }


    @Test
    @DisplayName("이어 보는 사이 새 메시지가 들어와도 순서가 밀리지 않아 처음 본 구간의 나머지를 빠짐과 겹침 없이 주고 새 글은 섞지 않는다")
    void ignoresMessagesArrivedBetweenPages() {
        total = 600;
        LongStream.range(0, 20).forEach(i -> matching.add(599 - 20 * i));
        List<Long> before = pages(QUERY).stream().flatMap(List::stream).toList();
        PastSearchResult first = search.search(7L, execution, QUERY);

        total = 700;
        LongStream.range(0, 30).forEach(i -> matching.add(699 - 2 * i));
        List<Long> found = new ArrayList<>(numbers(first));
        pages(from(first)).forEach(found::addAll);

        assertThat(before).hasSize(20);
        assertThat(found).containsExactlyElementsOf(before);
    }


    @Test
    @DisplayName("낱말이 없으면 내 말을 최근 것부터 40건씩 앞 100자로 주고, 이어 보면 빠짐과 겹침 없이 끝난다")
    void listsFortyRecentLinesPerPage() {
        total = 180;
        PastSearchQuery week = new PastSearchQuery(null, LocalDate.parse("2026-12-01"), null, null);

        List<List<Long>> pages = pages(week);

        assertThat(pages).extracting(List::size).containsExactly(40, 40, 10);
        assertThat(pages.stream().flatMap(List::stream).toList())
            .containsExactlyElementsOf(LongStream.iterate(179, id -> id > 0, id -> id - 2).boxed().toList());
        assertThat(search.search(7L, execution, week).items()).allSatisfy(item -> {
            assertThat(item.text()).startsWith("처음").hasSizeLessThanOrEqualTo(101);
            assertThat(item.cut()).isTrue();
        });
    }


    @Test
    @DisplayName("이어 보는 중에 데이터베이스가 실패하면 실패로 올리고, 같은 이어 볼 자리로 다시 부르면 이어진다")
    void resumesWithSameCursorAfterFailure() {
        total = 1_500;
        LongStream.range(0, 12).forEach(i -> matching.add(1_499 - 100 * i));
        PastSearchResult first = search.search(7L, execution, QUERY);
        AtomicInteger calls = new AtomicInteger();
        when(lines.lines(eq(7L), any())).thenAnswer(call -> {
            if (calls.incrementAndGet() == 2) {
                throw new TransactionTimedOutException("deadline");
            }
            return messages(call.getArgument(1));
        });

        assertThatThrownBy(() -> search.search(7L, execution, from(first))).isInstanceOf(TransactionTimedOutException.class);
        List<Long> found = new ArrayList<>(numbers(first));
        pages(from(first)).forEach(found::addAll);

        assertThat(found).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(matching);
    }


    @Test
    @DisplayName("이어 볼 자리의 범위가 5,000줄이면 끝까지 보고, 한 줄이라도 넘거나 거꾸로면 인자 오류로 거절한다")
    void rejectsWiderWindowThanScanLimit() {
        total = 6_000;
        LongStream.range(0, 9).forEach(i -> matching.add(5_999 - 10 * i));
        String cursor = search.search(7L, execution, QUERY).nextCursor();
        assertThat(cursor).startsWith("6000-1001-8.");
        String mark = cursor.substring(cursor.indexOf('.'));

        assertThat(search.search(7L, execution, new PastSearchQuery("달빛식당", null, null, cursor)).scanned()).isEqualTo(5_000);
        opened.clear();
        for (String place : List.of("6000-1000-8", "6000-1-8", "1000-6000-8")) {
            assertThatThrownBy(() -> search.search(7L, execution, new PastSearchQuery("달빛식당", null, null, place + mark)))
                .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        }
        assertThat(opened).as("거절한 범위는 풀지 않는다").isEmpty();
    }


    @Test
    @DisplayName("데이터베이스 실패를 빈 결과로 바꾸지 않고, 질문이나 기간이 바뀐 이어 볼 자리는 거절한다")
    void surfacesFailureAndForeignCursor() {
        total = 6_000;
        String cursor = search.search(7L, execution, QUERY).nextCursor();
        assertThat(cursor).doesNotContain("달빛");
        assertThatThrownBy(() -> new PastSearchQuery("햇빛식당", null, null, cursor).place()).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> new PastSearchQuery("달빛식당", null, null, "아무 글").place()).isInstanceOf(ApiException.class);

        when(lines.lines(eq(7L), any())).thenThrow(new IllegalStateException("down"));
        assertThatThrownBy(() -> search.search(7L, execution, QUERY)).isInstanceOf(IllegalStateException.class);
    }


    private static PastSearchQuery from(PastSearchQuery query, PastSearchResult result) {
        return new PastSearchQuery(query.query(), query.from(), query.to(), result.nextCursor());
    }


    private static PastSearchQuery from(PastSearchResult result) {
        return from(QUERY, result);
    }


    /** 이어 볼 자리가 없을 때까지 부른 쪽마다의 번호다. */
    private List<List<Long>> pages(PastSearchQuery query) {
        List<List<Long>> pages = new ArrayList<>();
        PastSearchQuery next = query;
        while (pages.size() < 10) {
            PastSearchResult result = search.search(7L, execution, next);
            pages.add(numbers(result));
            if (result.nextCursor() == null) {
                return pages;
            }
            next = from(query, result);
        }
        throw new AssertionError("이어 보기가 끝나지 않는다");
    }


    private static List<Long> numbers(PastSearchResult result) {
        return result.items().stream().map(PastLineView::message).toList();
    }


    private static MessageRole role(long id) {
        return id % 2 == 0 ? MessageRole.ASSISTANT : MessageRole.USER;
    }


    private List<ChatMessage> messages(Collection<Long> ids) {
        return ids.stream().map(id -> made.computeIfAbsent(id, this::message)).toList();
    }


    private ChatMessage message(long id) {
        ChatMessage message = mock(ChatMessage.class);
        when(message.id()).thenReturn(id);
        // 비워 두면 모의 객체가 0 을 돌려줘 알림 줄과 암호문으로 보인다
        when(message.notificationId()).thenReturn(null);
        when(message.contentKeyId()).thenReturn(null);
        when(message.conversationId()).thenReturn(1L);
        when(message.role()).thenReturn(role(id));
        when(message.content()).thenReturn(written.getOrDefault(id, matching.contains(id) ? "달빛식당 이야기 " : "처음 하는 말 ") + "산책 준비물 ".repeat(20 + (int)(id % 7)));
        when(message.createdAt()).thenReturn(NOW.minusSeconds(100_000 - id));
        return message;
    }
}

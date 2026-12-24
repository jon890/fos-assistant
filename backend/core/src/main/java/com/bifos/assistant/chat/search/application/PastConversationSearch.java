package com.bifos.assistant.chat.search.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.search.application.dto.PastLineText;
import com.bifos.assistant.chat.search.application.dto.PastLineView;
import com.bifos.assistant.chat.search.application.dto.PastSearchQuery;
import com.bifos.assistant.chat.search.application.dto.PastSearchResult;
import com.bifos.assistant.chat.search.domain.PastExcerpt;
import com.bifos.assistant.chat.search.domain.PastLine;
import com.bifos.assistant.chat.search.infra.PastLines;
import com.bifos.assistant.memory.domain.Bm25;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 요청자의 지난 대화에서 낱말이나 기간으로 줄을 찾는다(docs/features/chat/conversation-search/design.md).
 *
 * <p>본문은 사용자마다 다른 key 로 암호화돼 있어 SQL 로 찾지 못한다. 최근 줄부터 나눠 풀어 낱말 수만 남기고 본문은 버린다. 색인이나 사본을 저장하지 않는다.
 */
@Service
@RequiredArgsConstructor
public class PastConversationSearch {
    /** 한 번에 보는 줄 수다. 넘으면 이어 볼 자리를 준다. */
    static final int SCAN_LIMIT = 5_000;
    static final int BATCH = 500;
    /** 이 시간이 지나면 그때까지 본 것으로 돌려준다. */
    static final Duration TIME_LIMIT = Duration.ofMillis(1_500);
    static final int ITEMS = 8;
    static final int EXCERPT = 200;
    /** 질문 토큰 가운데 이 비율보다 적게 가진 글은 맞은 글로 보지 않는다. 기억 검색의 기본값과 같다. */
    private static final double MIN_COVERAGE = 0.3;
    private static final int RECENT_BATCH = 20;
    private static final Instant BEGINNING = Instant.EPOCH;
    private static final Instant END = Instant.parse("9999-01-01T00:00:00Z");

    private final PastLines lines;
    private final PastLineViews views;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    /**
     * @param owner 요청자. 이 사용자가 주인인 대화만 찾는다
     * @param execution 찾기를 부른 실행. 이 실행이 답하는 질문보다 앞의 줄만 본다
     */
    @Transactional(readOnly = true)
    public PastSearchResult search(Long owner, AgentExecution execution, PastSearchQuery query) {
        Instant startedAt = clock.instant();
        boolean recent = query.query() == null;
        long before = Math.min(query.before(), views.currentQuestion(execution));
        List<Long> ids = lines.ids(owner, recent ? Set.of(MessageRole.USER) : Set.of(MessageRole.values()), before,
            query.from() == null ? BEGINNING : startOf(query.from()), query.to() == null ? END : startOf(query.to().plusDays(1)), SCAN_LIMIT + 1);
        int end = Math.min(ids.size(), SCAN_LIMIT);
        Scan scan = new Scan(recent ? "" : query.query());
        int batch = recent ? RECENT_BATCH : BATCH;
        int seen = 0;
        while (seen < end && !(recent && scan.recent.size() >= ITEMS)
            && (seen == 0 || Duration.between(startedAt, clock.instant()).compareTo(TIME_LIMIT) < 0)) {
            List<Long> part = ids.subList(seen, Math.min(end, seen + batch));
            for (ChatMessage message : lines.lines(owner, part)) {
                scan.see(message);
                if (recent && scan.recent.size() >= ITEMS) {
                    break;
                }
            }
            seen = recent && scan.recent.size() >= ITEMS ? ids.indexOf(scan.oldest.id()) + 1 : seen + part.size();
        }
        boolean more = seen < ids.size();
        return new PastSearchResult(items(owner, query, recent ? scan.recent : scan.best()), searchedFrom(query, more, scan.oldest),
            scan.unreadable, seen, more ? query.cursorAt(ids.get(seen - 1)) : null);
    }


    private List<PastLineView> items(Long owner, PastSearchQuery query, List<Long> ids) {
        Map<Long, PastLine> found = new HashMap<>();
        lines.lines(owner, ids).forEach(message -> PastLine.of(message).filter(PastLine::readable).ifPresent(line -> found.put(message.id(), line)));
        Collection<PastLine> ordered = ids.stream().map(found::get).filter(line -> line != null).toList();
        return views.of(ordered, line -> {
            String excerpt = PastExcerpt.around(line.text(), query.query(), EXCERPT);
            return new PastLineText(excerpt, line.text().strip().length() > EXCERPT);
        });
    }


    private LocalDate searchedFrom(PastSearchQuery query, boolean more, ChatMessage oldest) {
        if (!more && query.from() != null) {
            return query.from();
        }
        return oldest == null ? null : LocalDate.ofInstant(oldest.createdAt(), serviceTime.zone());
    }


    private Instant startOf(LocalDate day) {
        return day.atStartOfDay(serviceTime.zone()).toInstant();
    }


    /** 최근 줄부터 보며 모은 것이다. 본문은 갖지 않는다. */
    private static final class Scan {
        private final Bm25<Hit> bm25;
        private final List<Long> recent = new ArrayList<>();
        /** 대화마다 바로 앞(더 최근)에 본 답의 묶음이다. 그 답의 질문을 만나면 같은 묶음에 넣는다. */
        private final Map<Long, Long> openPairs = new HashMap<>();
        private long nextPair;
        private int unreadable;
        private ChatMessage oldest;


        private Scan(String query) {
            this.bm25 = new Bm25<>(query);
        }


        private void see(ChatMessage message) {
            oldest = message;
            long pair = pairOf(message);
            Optional<PastLine> line = PastLine.of(message);
            if (line.isEmpty()) {
                return;
            }
            if (!line.get().readable()) {
                unreadable++;
                return;
            }
            if (bm25.blank()) {
                recent.add(message.id());
            } else {
                bm25.add(new Hit(message.id(), pair), line.get().text());
            }
        }


        /** 답과 그 질문을 한 묶음으로 센다. 끼워 넣은 글은 그 답의 묶음이고, 사이에 끼어든 결과 줄은 저마다 따로다. */
        private long pairOf(ChatMessage message) {
            if (message.role() == MessageRole.SYSTEM) {
                return nextPair++;
            }
            if (message.role() == MessageRole.ASSISTANT) {
                openPairs.put(message.conversationId(), nextPair);
                return nextPair++;
            }
            Long open = message.steerState() == null ? openPairs.remove(message.conversationId()) : openPairs.get(message.conversationId());
            return open == null ? nextPair++ : open;
        }


        /** 점수가 높은 줄부터 번호다. 한 묶음에서는 하나만 준다. */
        private List<Long> best() {
            Set<Long> taken = new HashSet<>();
            return bm25.scores(MIN_COVERAGE).stream()
                .sorted(Comparator.comparingDouble((Bm25.Score<Hit> score) -> score.bm25()).reversed()
                    .thenComparing(score -> score.key().message(), Comparator.reverseOrder()))
                .filter(score -> taken.add(score.key().pair()))
                .limit(ITEMS)
                .map(score -> score.key().message())
                .toList();
        }
    }

    private record Hit(long message, long pair) {
    }
}

package com.bifos.assistant.chat.search.application.service;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.search.application.dto.PastLineText;
import com.bifos.assistant.chat.search.application.dto.PastLineView;
import com.bifos.assistant.chat.search.application.dto.PastSearchPlace;
import com.bifos.assistant.chat.search.application.dto.PastSearchQuery;
import com.bifos.assistant.chat.search.application.dto.PastSearchResult;
import com.bifos.assistant.chat.search.domain.PastExcerpt;
import com.bifos.assistant.chat.search.domain.PastLine;
import com.bifos.assistant.chat.search.infra.repository.PastLines;
import com.bifos.assistant.memory.domain.Bm25;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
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
import java.util.function.Function;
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
    /** 한 구간의 줄 수다. 넘으면 이어 볼 자리를 준다. */
    static final int SCAN_LIMIT = 5_000;
    static final int BATCH = 500;
    /** 새 구간을 볼 때 이 시간이 지나면 그때까지 본 줄로 구간을 끝낸다. 앞 호출이 본 구간을 다시 볼 때는 쓰지 않는다. */
    static final Duration TIME_LIMIT = Duration.ofMillis(1_500);
    /**
     * 요청 전체의 시한(초)이다. 한 구간을 끝까지 푸는 시간보다 길다. 잰 값은 docs/features/chat/conversation-search/design.md 의 「대화 수와 시간」 이
     * 갖는다. 넘으면 다음 질의가 예외로 끝난다.
     */
    static final int REQUEST_TIMEOUT_SECONDS = 10;
    static final int ITEMS = 8;
    static final int EXCERPT = 200;
    /** 낱말 없이 기간만 줄 때의 건수와 발췌 길이다. */
    static final int RECENT_ITEMS = 40;
    static final int RECENT_EXCERPT = 100;
    /** 낱말이 하나라도 맞은 줄을 모두 준다. 비슷한 말을 여럿 넣은 질문에서 하나만 맞는 줄을 말없이 빼지 않게 하려는 것이다. 무엇이 맞는지는 비서가 읽고 고른다. */
    private static final double ANY_MATCH = 0;
    private static final Instant BEGINNING = Instant.EPOCH;
    private static final Instant END = Instant.parse("9999-01-01T00:00:00Z");

    private final PastLines lines;
    private final PastLineViews views;
    private final ServiceTimeProperties serviceTime;
    private final Clock clock;


    /**
     * @param owner 요청자. 이 사용자가 주인인 대화만 찾는다
     * @param execution 찾기를 부른 실행. 이 실행이 답하는 질문보다 앞의 줄만 본다
     * @throws ApiException 이어 볼 자리가 이 질문의 것이 아니거나 그 구간이 {@link #SCAN_LIMIT} 줄을 넘을 때
     */
    @Transactional(readOnly = true, timeout = REQUEST_TIMEOUT_SECONDS)
    public PastSearchResult search(Long owner, AgentExecution execution, PastSearchQuery query) {
        PastSearchPlace place = query.place();
        long current = views.currentQuestion(execution);
        return query.query() == null ? recent(owner, query, Math.min(place.last(), current)) : matching(owner, query, place, current);
    }


    /** 기간 안의 사용자 메시지를 최근 것부터 준다. */
    private PastSearchResult recent(Long owner, PastSearchQuery query, long before) {
        List<Long> ids = ids(owner, query, Set.of(MessageRole.USER), before);
        Scan scan = new Scan("");
        int seen = scan(owner, ids.subList(0, Math.min(ids.size(), SCAN_LIMIT)), scan, true, RECENT_ITEMS);
        boolean more = seen < ids.size();
        return new PastSearchResult(items(owner, scan.recent, line -> shown(line, "", RECENT_EXCERPT)), searchedFrom(query, more, scan.oldest),
            scan.unreadable, seen, more ? query.cursorAt(PastSearchPlace.before(ids.get(seen - 1))) : null);
    }


    /**
     * 구간 하나에서 점수가 높은 것부터 준다. 앞 호출이 본 구간이면 그 줄만 끝까지 다시 풀어 순서를 되살리고, 이미 준 것 다음부터 준다. 점수는 구간의 줄 수와 평균
     * 길이에 달려 있어 구간이 달라지면 순서가 밀린다.
     */
    private PastSearchResult matching(Long owner, PastSearchQuery query, PastSearchPlace place, long current) {
        boolean pinned = place.pinned();
        List<Long> ids = ids(owner, query, Set.of(MessageRole.values()), Math.min(pinned ? place.first() + 1 : place.last(), current));
        int end = Math.min(ids.size(), SCAN_LIMIT);
        if (pinned) {
            end = (int)ids.stream().takeWhile(id -> id >= place.last()).count();
            if (end > SCAN_LIMIT) {
                throw PastSearchQuery.invalidCursor();
            }
        }
        Scan scan = new Scan(query.query());
        int seen = scan(owner, ids.subList(0, end), scan, !pinned, Integer.MAX_VALUE);
        List<Long> ranked = scan.ranked();
        int from = Math.min(place.given(), ranked.size());
        int given = Math.min(from + ITEMS, ranked.size());
        boolean older = seen < ids.size();
        PastSearchPlace next = null;
        if (given < ranked.size()) {
            next = new PastSearchPlace(pinned ? place.first() : ids.getFirst(), pinned ? place.last() : ids.get(seen - 1), given);
        } else if (older) {
            next = PastSearchPlace.before(pinned ? place.last() : ids.get(seen - 1));
        }
        return new PastSearchResult(items(owner, ranked.subList(from, given), line -> shown(line, query.query(), EXCERPT)),
            searchedFrom(query, older, scan.oldest), scan.unreadable, seen, next == null ? null : query.cursorAt(next));
    }


    /** 한 구간보다 하나 많은 번호까지 읽는다. 하나 더 있으면 그 앞에도 볼 줄이 있다. */
    private List<Long> ids(Long owner, PastSearchQuery query, Set<MessageRole> roles, long before) {
        return lines.ids(owner, roles, before, query.from() == null ? BEGINNING : startOf(query.from()),
            query.to() == null ? END : startOf(query.to().plusDays(1)), SCAN_LIMIT + 1);
    }


    /**
     * 줄을 나눠 읽고 푼다. 느려도 한 묶음은 본다.
     *
     * @param limited {@link #TIME_LIMIT} 에서 멈추는가
     * @param enough 낱말 없는 찾기에서 이만큼 모으면 멈춘다
     * @return 본 줄 수
     */
    private int scan(Long owner, List<Long> ids, Scan scan, boolean limited, int enough) {
        Instant startedAt = clock.instant();
        int batch = Math.min(BATCH, enough);
        int seen = 0;
        while (seen < ids.size() && (seen == 0 || !limited || Duration.between(startedAt, clock.instant()).compareTo(TIME_LIMIT) < 0)) {
            List<Long> part = ids.subList(seen, Math.min(ids.size(), seen + batch));
            for (ChatMessage message : lines.lines(owner, part)) {
                scan.see(message);
                if (scan.recent.size() >= enough) {
                    return ids.indexOf(message.id()) + 1;
                }
            }
            seen += part.size();
        }
        return seen;
    }


    private List<PastLineView> items(Long owner, List<Long> ids, Function<PastLine, PastLineText> text) {
        Map<Long, PastLine> found = new HashMap<>();
        lines.lines(owner, ids).forEach(message -> PastLine.of(message).filter(PastLine::readable).ifPresent(line -> found.put(message.id(), line)));
        Collection<PastLine> ordered = ids.stream().map(found::get).filter(line -> line != null).toList();
        return views.of(ordered, text);
    }


    private static PastLineText shown(PastLine line, String query, int limit) {
        return new PastLineText(PastExcerpt.around(line.text(), query, limit), line.text().strip().length() > limit);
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
        private List<Long> ranked() {
            Set<Long> taken = new HashSet<>();
            return bm25.scores(ANY_MATCH).stream()
                .sorted(Comparator.comparingDouble((Bm25.Score<Hit> score) -> score.bm25()).reversed()
                    .thenComparing(score -> score.key().message(), Comparator.reverseOrder()))
                .filter(score -> taken.add(score.key().pair()))
                .map(score -> score.key().message())
                .toList();
        }
    }

    private record Hit(long message, long pair) {
    }
}

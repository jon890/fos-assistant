package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Comparator;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 암호화된 메시지 5,000줄이 넘는 사용자의 찾기를 실제 MySQL 에서 돌린다. 재어 본 시간과 힙은 표준 출력에 남기고, 기준값은
 * docs/features/chat/conversation-search/design.md 의 「대화 수와 시간」 이 갖는다. CI 의 속도에 따라 흔들려 시간은 단언하지 않는다.
 */
@MysqlIntegrationTest
class McpConversationMysqlTest extends McpConversationToolTest {
    private static final int LINES = 5_400;
    private static final int CHARACTERS = 600;
    /** 심은 줄의 번호다. 최근 것이 앞이다. */
    private final List<Long> seeded = new ArrayList<>();
    private static final List<String> WORDS = List.of("오늘", "일정을", "정리하고", "산책", "준비물을", "챙겨요", "저녁", "메뉴는", "두부조림", "좋겠어요", "창고", "선반을", "고쳐요");


    @Test
    @MysqlCase(MysqlCase.Reason.MIGRATION_DDL)
    @DisplayName("평균 600자의 5,400줄을 이어 보면 표본을 빠짐과 겹침 없이 찾고, 첫 5,000줄과 고정한 5,000줄을 다시 푸는 시간, 힙 최고 사용량을 남긴다")
    void searchesFiveThousandLines() throws Exception {
        Set<Long> marked = seed();
        List<Long> times = new ArrayList<>();
        System.gc();
        List<MemoryPoolMXBean> heap = ManagementFactory.getMemoryPoolMXBeans().stream().filter(pool -> pool.getType() == MemoryType.HEAP).toList();
        long before = heap.stream().mapToLong(pool -> pool.getUsage().getUsed()).sum();
        heap.forEach(MemoryPoolMXBean::resetPeakUsage);
        for (int i = 0; i < 40; i++) {
            if (i % 10 == 0) {
                newRun();
                ask();
            }
            long startedAt = System.nanoTime();
            assertThat(isError(search("달빛식당 산책"))).isFalse();
            times.add((System.nanoTime() - startedAt) / 1_000_000);
        }
        long peak = heap.stream().mapToLong(pool -> pool.getPeakUsage().getUsed()).sum();
        List<Long> sorted = times.stream().skip(5).sorted().toList();
        System.out.printf("conversation_search MySQL %d lines x %d chars: p50=%dms p95=%dms max=%dms heap before=%dMB peak=%dMB%n",
            LINES, CHARACTERS, median(sorted), sorted.get((int)Math.ceil(sorted.size() * 0.95) - 1), sorted.getLast(), before >> 20, peak >> 20);

        measurePinnedWindow();

        newRun();
        List<Long> found = new ArrayList<>();
        String cursor = null;
        do {
            ObjectNode arguments = json.createObjectNode().put("query", "달빛식당");
            if (cursor != null) {
                arguments.put("cursor", cursor);
            }
            JsonNode page = call("conversation_search", arguments);
            found.addAll(ids(page));
            cursor = body(page).path("nextCursor").asString(null);
        } while (cursor != null);

        assertThat(found).doesNotHaveDuplicates().containsExactlyInAnyOrderElementsOf(marked);
    }


    /** 거의 모든 줄에 있는 낱말로 5,000줄의 고정한 구간을 끝까지 다시 푸는 시간이다. 요청 전체의 시한은 이 값보다 길어야 한다. */
    private void measurePinnedWindow() throws Exception {
        newRun();
        String cursor = body(search("산책")).path("nextCursor").asString();
        String window = seeded.getFirst() + "-" + seeded.get(4_999) + "-8" + cursor.substring(cursor.indexOf('.'));
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            if (i % 10 == 0) {
                newRun();
                ask();
            }
            long startedAt = System.nanoTime();
            assertThat(ids(call("conversation_search", json.createObjectNode().put("query", "산책").put("cursor", window)))).hasSize(8);
            times.add((System.nanoTime() - startedAt) / 1_000_000);
        }
        List<Long> sorted = times.stream().skip(5).sorted().toList();
        System.out.printf("conversation_search MySQL pinned 5000 lines: p50=%dms p95=%dms max=%dms%n",
            median(sorted), sorted.get((int)Math.ceil(sorted.size() * 0.95) - 1), sorted.getLast());
    }


    /** 가장 오래된 줄, 5,000줄 경계의 앞뒤, 가장 최근 줄에 표본 낱말을 둔다. */
    private Set<Long> seed() {
        Set<Integer> places = Set.of(0, LINES - 5_001, LINES - 4_998, LINES - 1);
        Set<Long> marked = new HashSet<>();
        for (int from = 0; from < LINES; from += 200) {
            List<ChatMessage> part = new ArrayList<>();
            for (int i = from; i < Math.min(LINES, from + 200); i++) {
                StringBuilder text = new StringBuilder(places.contains(i) ? "달빛식당 이야기 " : "");
                for (int word = i; text.length() < CHARACTERS; word += 1 + word % 3) {
                    text.append(WORDS.get(word % WORDS.size())).append(' ');
                }
                var at = now.minus(LINES - i, ChronoUnit.MINUTES);
                part.add(i % 2 == 0 ? ChatMessage.fromUser(dadRoom.id(), dadRoom.userId(), text.toString(), at)
                    : ChatMessage.fromAssistant(dadRoom.id(), text.toString(), null, at));
            }
            List<ChatMessage> saved = messages.saveAll(part);
            for (int i = 0; i < saved.size(); i++) {
                seeded.add(saved.get(i).id());
                if (places.contains(from + i)) {
                    marked.add(saved.get(i).id());
                }
            }
        }
        seeded.sort(Comparator.reverseOrder());
        return marked;
    }
}

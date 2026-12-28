package com.bifos.assistant.mcp.browser.application.support;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.domain.WebHosts;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 승인한 구매를 이어 가는 실행이 화면에서 읽은 숫자다. 비서가 적은 주문 합계가 승인한 뒤 읽은 화면에 있는지 볼 때 쓴다. 화면 글은 두지 않고 숫자만 메모리에 둔다. 서버가 다시
 * 뜨면 비어 있고, 그러면 읽지 않은 것으로 본다.
 */
public final class SeenAmounts {
    /** 기억하는 실행 수다. 넘으면 오래된 것부터 비운다. */
    private static final int MAX_RUNS = 1024;
    /** 한 실행이 기억하는 숫자의 상한이다. 넘으면 먼저 읽은 것부터 비운다. */
    private static final int MAX_AMOUNTS = 2048;
    /**
     * 숫자 하나다. 쉼표나 점, 줄표, 쌍점으로 다른 숫자와 이어진 것은 한 덩어리로 잡아 그 일부를 금액으로 보지 않는다. 「2만 8,800원」 의 뒤쪽이나 「3만」 의 앞쪽처럼 단위로 이어진
     * 숫자도 뺀다.
     */
    private static final Pattern NUMBER = Pattern.compile("(?<!\\d)(?<!\\d[만억천]\\s{0,2})\\d+(?:[.,:-]\\d+)*(?!\\d)(?!\\s{0,2}[만억천])");
    private static final Pattern AMOUNT = Pattern.compile("\\d{1,15}|\\d{1,3}(?:,\\d{3}){1,4}");
    private final Map<Long, Set<Seen>> runs = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Set<Seen>> eldest) {
            return size() > MAX_RUNS;
        }
    };


    /** @param approvedAt 읽을 때의 승인 시각. 다시 승인하면 달라져 앞에서 읽은 숫자를 쓰지 않는다 */
    private record Seen(Instant approvedAt, String store, long amount) {
    }


    /** 비서에게 보여 준 화면의 숫자를 기억한다. */
    public synchronized void remember(Long executionId, Instant approvedAt, PageRead read) {
        String store = store(read);
        if (executionId == null || store.isEmpty()) {
            return;
        }
        Set<Seen> seen = runs.computeIfAbsent(executionId, ignored -> new LinkedHashSet<>());
        for (long amount : amounts(read.text())) {
            Seen next = new Seen(approvedAt, store, amount);
            seen.remove(next);
            seen.add(next);
        }
        while (seen.size() > MAX_AMOUNTS) {
            seen.remove(seen.iterator().next());
        }
    }


    /** 이 실행이 같은 승인으로 같은 가게의 화면에서 그 금액을 읽었는가. */
    public synchronized boolean has(Long executionId, Instant approvedAt, PageRead screen, long amount) {
        return runs.getOrDefault(executionId, Set.of()).contains(new Seen(approvedAt, store(screen), amount));
    }


    /** 화면의 글에 그 금액이 적혀 있는가. */
    public static boolean shows(PageRead read, long amount) {
        return amounts(read.text()).contains(amount);
    }


    /** 같은 가게인지 볼 이름이다. 장바구니와 주문서의 호스트가 달라도 등록 도메인이 같으면 같은 가게다. */
    private static String store(PageRead read) {
        String site = read.site() == null ? "" : read.site();
        return WebHosts.registeredDomain(site).orElse(site);
    }


    private static Set<Long> amounts(String text) {
        return text == null ? Set.of() : NUMBER.matcher(text).results().map(found -> found.group()).map(AMOUNT::matcher).filter(Matcher::matches)
            .map(found -> Long.valueOf(found.group().replace(",", ""))).collect(Collectors.toCollection(LinkedHashSet::new));
    }
}

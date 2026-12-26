package com.bifos.assistant.quality.overview.domain;

import com.bifos.assistant.quality.domain.EvalResult.ItemUsage;
import com.bifos.assistant.quality.domain.type.EvalCause;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 돈 문항 여럿의 합이다.
 *
 * @param causes 통과하지 못한 까닭의 나눔마다의 수. 없는 나눔은 빠진다
 * @param costMicros 비용을 아는 문항의 합. 아는 문항이 없거나 화폐가 섞이면 null
 * @param costUnknown 비용을 모르는 문항 수. 화폐가 섞이면 더할 수 없으므로 센 문항 모두다
 */
public record ItemSum(int ran, int passed, Map<EvalCause, Long> causes, long elapsedMs, long inputTokens, long outputTokens, Long costMicros, String currency,
    int costUnknown) {

    /** 건너뛴 문항은 세지 않는다. */
    public static ItemSum of(List<EndedItem> items) {
        List<EndedItem> ran = items.stream().filter(EndedItem::ran).toList();
        List<ItemUsage> usages = ran.stream().map(found -> found.item().usage()).filter(Objects::nonNull).toList();
        List<ItemUsage> priced = usages.stream().filter(usage -> usage.costMicros() != null).toList();
        Set<String> currencies = priced.stream().map(usage -> String.valueOf(usage.currency())).collect(Collectors.toSet());
        boolean known = currencies.size() == 1;
        return new ItemSum(
            ran.size(),
            (int)ran.stream().filter(EndedItem::passed).count(),
            ran.stream().filter(EndedItem::notPassed).collect(Collectors.groupingBy(EndedItem::cause, Collectors.counting())),
            ran.stream().mapToLong(found -> found.item().elapsedMs()).sum(),
            usages.stream().mapToLong(ItemUsage::inputTokens).sum(),
            usages.stream().mapToLong(ItemUsage::outputTokens).sum(),
            known ? priced.stream().mapToLong(ItemUsage::costMicros).sum() : null,
            known ? priced.getFirst().currency() : null,
            known ? ran.size() - priced.size() : ran.size());
    }
}

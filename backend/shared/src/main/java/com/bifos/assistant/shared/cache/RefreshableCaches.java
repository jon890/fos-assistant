package com.bifos.assistant.shared.cache;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionExecution;
import org.springframework.transaction.TransactionExecutionListener;

/**
 * DB 의 값을 메모리에 두는 캐시를 만들고 이름으로 등록하고 다시 읽게 하는 한 자리다. 무엇을 담고 담지 않는지는
 * {@code backend/docs/code-architecture.md} 의 「DB 의 값을 메모리에 두기」 가 갖는다.
 *
 * <p>트랜잭션이 시작할 때마다 그때의 변경 번호를 적어 둔다. Spring Boot 가 이 빈을 트랜잭션 관리자에 붙인다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class RefreshableCaches implements TransactionExecutionListener {

    /** 담은 값을 다시 읽기까지의 시간이다. 배포로 두 프로세스가 잠깐 함께 돌 때 다른 프로세스가 저장한 값을 늦어도 이 안에 읽는다. */
    static final Duration MAX_AGE = Duration.ofMinutes(5);

    private final Clock clock;

    private final ChangeOrder order = new ChangeOrder();
    private final Map<String, Refreshable> caches = new ConcurrentSkipListMap<>();
    private final Map<String, Instant> refreshedAt = new ConcurrentHashMap<>();


    /**
     * 캐시를 만들어 등록한다.
     *
     * @param reader 열쇠로 DB 를 읽어 바뀌지 않는 값을 준다. null 을 주지 않는다. 없는 값은 빈 {@code Optional} 이나 빈 목록으로 준다. JPA 엔티티를 주지 않는다
     */
    public <K, V> RefreshableCache<K, V> create(String name, Function<K, V> reader) {
        return registered(new RefreshableCache<>(name, reader, order, clock, MAX_AGE));
    }


    /** 시간이 지나도 비우지 않는 캐시를 만들어 등록한다. 다른 프로세스가 저장한 값은 {@link #refresh} 를 불러야 읽는다. */
    public <K, V> RefreshableCache<K, V> createWithoutExpiry(String name, Function<K, V> reader) {
        return registered(new RefreshableCache<>(name, reader, order, clock, null));
    }


    /** 스스로 값을 지키는 캐시도 다시 읽게 할 수 있게 등록한다. */
    public void register(Refreshable cache) {
        if (caches.putIfAbsent(cache.name(), cache) != null) {
            throw new IllegalStateException("이미 등록한 캐시의 이름이다: " + cache.name());
        }
    }


    /** 등록한 모든 캐시의 상태다. 이름 순이다. */
    public List<CacheState> list() {
        return caches.values().stream().map(cache -> new CacheState(cache.name(), cache.size(), refreshedAt.get(cache.name()))).toList();
    }


    /**
     * 캐시를 다시 읽게 한다. 하나가 실패해도 나머지는 다시 읽는다.
     *
     * @param name 다시 읽을 캐시. null 이면 모두다
     * @throws ApiException 등록하지 않은 이름이면 {@code VALIDATION_FAILED}
     */
    public CacheRefresh refresh(@Nullable String name) {
        List<String> kept = new ArrayList<>();
        for (Refreshable cache : named(name)) {
            try {
                cache.refresh();
                refreshedAt.put(cache.name(), clock.instant());
            } catch (RuntimeException ex) {
                log.error("cache cannot be refreshed, keeping the old one name={}", cache.name(), ex);
                kept.add(cache.name());
            }
        }
        return new CacheRefresh(list(), List.copyOf(kept));
    }


    @Override
    public void afterBegin(TransactionExecution transaction, @Nullable Throwable beginFailure) {
        if (beginFailure == null) {
            order.transactionBegan();
        }
    }


    private Collection<Refreshable> named(@Nullable String name) {
        if (name == null) {
            return caches.values();
        }
        Refreshable cache = caches.get(name);
        if (cache == null) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "no such cache");
        }
        return List.of(cache);
    }


    private <K, V> RefreshableCache<K, V> registered(RefreshableCache<K, V> cache) {
        register(cache);
        return cache;
    }
}

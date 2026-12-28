package com.bifos.assistant.shared.cache;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.core.Ordered;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * DB 에서 읽은 값을 열쇠마다 담는다. {@link RefreshableCaches} 가 만든다.
 *
 * <ul>
 * <li>고친 트랜잭션이 커밋된 뒤에만 그 열쇠를 비운다. 되돌린 트랜잭션은 담은 값을 바꾸지 않는다.
 * <li>고치는 트랜잭션 안의 읽기는 늘 DB 를 읽고 담지 않는다. 방금 쓴 값이 보인다.
 * <li>커밋 전의 DB 를 본 읽기는 커밋 뒤에 끝나도 담지 못한다({@link ChangeOrder}).
 * <li>읽다 실패한 것은 담지 않고 예외를 그대로 낸다.
 * </ul>
 *
 * <p>담은 값과 열쇠는 로그에 남기지 않는다. 비밀값도 담는다.
 */
public final class RefreshableCache<K, V> implements Refreshable {

    private final String name;
    private final Function<K, V> reader;
    private final ChangeOrder order;
    private final Cache<K, V> values;

    /** 열쇠마다 마지막 변경의 번호다. {@link #hold} 와 함께 이 객체를 잠그고 고친다. */
    private final Map<K, Long> changedAt = new HashMap<>();
    private long allChangedAt;


    RefreshableCache(String name, Function<K, V> reader, ChangeOrder order, Clock clock, @Nullable Duration maxAge) {
        this.name = name;
        this.reader = reader;
        this.order = order;
        Caffeine<Object, Object> builder = Caffeine.newBuilder().executor(Runnable::run);
        if (maxAge != null) {
            builder.expireAfterWrite(maxAge).ticker(() -> TimeUnit.MILLISECONDS.toNanos(clock.millis()));
        }
        this.values = builder.build();
    }


    public V get(K key) {
        if (changingHere(key)) {
            return read(key);
        }
        V held = values.getIfPresent(key);
        if (held != null) {
            return held;
        }
        // DB 를 읽기 전에 정한다. 읽는 동안 온 변경보다 앞선 번호여야 한다
        OptionalLong since = order.readingSince();
        V value = read(key);
        since.ifPresent(number -> hold(key, value, number));
        return value;
    }


    /**
     * 지금 트랜잭션이 그 열쇠의 값을 고친다고 알린다. 이때부터 이 트랜잭션은 DB 를 읽고, 커밋되면 담은 값을 비운다. 트랜잭션이 없으면 바로 비우므로 저장한 뒤에
     * 부른다.
     */
    public void changing(K key) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            forget(key);
        } else if (!changingHere(key)) {
            TransactionSynchronizationManager.registerSynchronization(new Change<>(this, key));
        }
    }


    @Override
    public String name() {
        return name;
    }


    @Override
    public int size() {
        values.cleanUp();
        return Math.toIntExact(values.estimatedSize());
    }


    @Override
    public synchronized void refresh() {
        allChangedAt = order.next();
        changedAt.clear();
        values.invalidateAll();
    }


    private V read(K key) {
        return Objects.requireNonNull(reader.apply(key), name);
    }


    private synchronized void hold(K key, V value, long readSince) {
        if (Math.max(allChangedAt, changedAt.getOrDefault(key, 0L)) <= readSince) {
            values.put(key, value);
        }
    }


    private synchronized void forget(K key) {
        changedAt.put(key, order.next());
        values.invalidate(key);
    }


    private boolean changingHere(K key) {
        return TransactionSynchronizationManager.isSynchronizationActive()
            && TransactionSynchronizationManager.getSynchronizations().stream()
                .anyMatch(item -> item instanceof Change<?, ?> change && change.cache == this && change.key.equals(key));
    }


    /** 커밋된 뒤 그 열쇠를 비운다. 커밋 뒤에 도는 다른 일이 옛 값을 읽지 않게 가장 먼저 돈다. */
    private static final class Change<K, V> implements TransactionSynchronization {

        private final RefreshableCache<K, V> cache;
        private final K key;
        private boolean forgotten;


        private Change(RefreshableCache<K, V> cache, K key) {
            this.cache = cache;
            this.key = key;
        }


        @Override
        public int getOrder() {
            return Ordered.HIGHEST_PRECEDENCE;
        }


        @Override
        public void afterCommit() {
            cache.forget(key);
            forgotten = true;
        }


        /** 커밋됐는지 알 수 없게 끝났으면 커밋된 것으로 보고 비운다. */
        @Override
        public void afterCompletion(int status) {
            if (!forgotten && status != STATUS_ROLLED_BACK) {
                cache.forget(key);
            }
        }
    }
}

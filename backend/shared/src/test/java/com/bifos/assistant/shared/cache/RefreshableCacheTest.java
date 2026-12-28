package com.bifos.assistant.shared.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 담은 값이 커밋, 되돌리기, 겹친 읽기 뒤에도 DB 의 지금 값과 같은지 본다. */
class RefreshableCacheTest {

    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2027-01-01T00:00:00Z"));
    private final RefreshableCaches caches = new RefreshableCaches(new MovingClock(now));
    private final SnapshotDatabase db = new SnapshotDatabase(caches);
    private final RefreshableCache<String, Optional<String>> cache = caches.create("values", db::read);


    @Test
    @DisplayName("한 번 읽은 값은 DB 를 다시 읽지 않고, 저장이 커밋되면 바로 새 값을 읽는다")
    void readsAgainRightAfterCommit() {
        save("a", "old");
        assertThat(cache.get("a")).contains("old");
        assertThat(cache.get("a")).contains("old");
        assertThat(db.reads()).isEqualTo(1);

        save("a", "new");

        assertThat(cache.get("a")).contains("new");
    }


    @Test
    @DisplayName("트랜잭션 없이 저장한 값도 바로 다음 읽기에 보인다")
    void writeWithoutTransactionIsSeen() {
        save("a", "old");
        cache.get("a");

        db.write("a", "new");
        cache.changing("a");

        assertThat(cache.get("a")).contains("new");
    }


    @Test
    @DisplayName("저장한 트랜잭션 안의 읽기는 방금 쓴 값을 보고, 되돌리면 담은 값은 그대로라 DB 를 다시 읽지 않는다")
    void rollbackKeepsHeldValue() {
        save("a", "old");
        cache.get("a");

        db.transaction().executeWithoutResult(status -> {
            cache.changing("a");
            db.write("a", "undone");
            assertThat(cache.get("a")).contains("undone");
            status.setRollbackOnly();
        });
        int reads = db.reads();

        assertThat(cache.get("a")).contains("old");
        assertThat(db.reads()).isEqualTo(reads);
    }


    @Test
    @DisplayName("저장이 커밋되기 전에 시작해 커밋 뒤에 끝난 읽기는 옛 값을 담지 않는다")
    void readOverlappingCommitIsNotHeld() {
        save("a", "old");
        AtomicBoolean saved = new AtomicBoolean();
        RefreshableCache<String, Optional<String>> slow = caches.create("slow", key -> {
            Optional<String> value = db.read(key);
            if (saved.compareAndSet(false, true)) {
                save(key, "new");
            }
            return value;
        });
        slowCache.set(slow);

        assertThat(slow.get("a")).contains("old");
        assertThat(slow.get("a")).contains("new");
    }


    @Test
    @DisplayName("커밋 전의 DB 를 보는 긴 트랜잭션이 커밋 뒤에 처음 읽어도 옛 값을 담지 않는다")
    void oldSnapshotIsNotHeld() {
        save("a", "old");

        db.transaction().executeWithoutResult(status -> {
            db.read("다른 줄");
            inOtherThread(() -> save("a", "new"));
            assertThat(cache.get("a")).contains("old");
        });

        assertThat(cache.get("a")).contains("new");
    }


    @Test
    @DisplayName("읽기 트랜잭션 안에서 읽은 값도 그 사이 바뀐 것이 없으면 담는다")
    void readInsideTransactionIsHeld() {
        save("a", "old");

        db.transaction().executeWithoutResult(status -> cache.get("a"));
        int reads = db.reads();

        assertThat(cache.get("a")).contains("old");
        assertThat(db.reads()).isEqualTo(reads);
    }


    @Test
    @DisplayName("긴 트랜잭션을 멈추고 시작한 새 트랜잭션은 자기가 시작한 때로 견줘 새 값을 담는다")
    void innerTransactionUsesItsOwnStart() {
        save("a", "old");

        db.transaction().executeWithoutResult(status -> {
            db.read("a");
            inOtherThread(() -> save("a", "new"));
            assertThat(db.newTransaction().<Optional<String>>execute(inner -> cache.get("a"))).contains("new");
            int reads = db.reads();
            assertThat(cache.get("a")).contains("new");
            assertThat(db.reads()).isEqualTo(reads);
        });
    }


    @Test
    @DisplayName("없는 값도 담아 다시 읽지 않고, 그 값의 첫 저장이 커밋되면 새 값을 읽는다")
    void absentValueIsHeldUntilFirstSave() {
        assertThat(cache.get("a")).isEmpty();
        assertThat(cache.get("a")).isEmpty();
        assertThat(db.reads()).isEqualTo(1);

        save("a", "first");

        assertThat(cache.get("a")).contains("first");
    }


    @Test
    @DisplayName("한 열쇠의 저장은 다른 열쇠에 담은 값을 비우지 않는다")
    void otherKeysStayHeld() {
        save("a", "a");
        save("b", "b");
        cache.get("a");
        cache.get("b");
        int reads = db.reads();

        save("a", "a2");

        assertThat(cache.get("b")).contains("b");
        assertThat(db.reads()).isEqualTo(reads);
    }


    @Test
    @DisplayName("읽다 실패하면 예외를 그대로 내고 담지 않아 다음 읽기가 DB 를 다시 읽는다")
    void failureIsNotHeld() {
        AtomicBoolean broken = new AtomicBoolean(true);
        RefreshableCache<String, String> failing = caches.create("failing", key -> {
            if (broken.get()) {
                throw new IllegalStateException("db down");
            }
            return "value";
        });
        assertThatThrownBy(() -> failing.get("a")).isInstanceOf(IllegalStateException.class).hasMessage("db down");

        broken.set(false);

        assertThat(failing.get("a")).isEqualTo("value");
    }


    @Test
    @DisplayName("커밋 뒤에 도는 일은 순서와 상관없이 새 값을 읽는다")
    void afterCommitWorkSeesNewValue() {
        save("a", "old");
        cache.get("a");
        AtomicReference<Optional<String>> seen = new AtomicReference<>();

        db.transaction().executeWithoutResult(status -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    inOtherThread(() -> seen.set(cache.get("a")));
                }
            });
            cache.changing("a");
            db.write("a", "new");
        });

        assertThat(seen.get()).contains("new");
    }


    @Test
    @DisplayName("다른 프로세스가 저장한 값은 정한 시간이 지나면 읽고, 시간이 없는 캐시는 다시 읽게 할 때 읽는다")
    void expiresAfterMaxAge() {
        RefreshableCache<String, Optional<String>> lasting = caches.createWithoutExpiry("lasting", db::read);
        db.write("a", "old");
        cache.get("a");
        lasting.get("a");
        db.write("a", "from-other-process");
        assertThat(cache.get("a")).contains("old");

        now.updateAndGet(time -> time.plus(RefreshableCaches.MAX_AGE).plus(Duration.ofSeconds(1)));

        assertThat(cache.get("a")).contains("from-other-process");
        assertThat(lasting.get("a")).contains("old");
        caches.refresh("lasting");
        assertThat(lasting.get("a")).contains("from-other-process");
    }


    private final AtomicReference<RefreshableCache<String, Optional<String>>> slowCache = new AtomicReference<>(cache);


    private void save(String key, String value) {
        db.transaction().executeWithoutResult(status -> {
            cache.changing(key);
            if (slowCache.get() != cache) {
                slowCache.get().changing(key);
            }
            db.write(key, value);
        });
    }


    /** 다른 스레드에서 돌리고 끝나기를 기다린다. 그 스레드의 실패는 테스트의 실패로 올린다. */
    private static void inOtherThread(Runnable work) {
        FutureTask<Void> task = new FutureTask<>(work, null);
        Thread.ofVirtual().start(task);
        try {
            task.get();
        } catch (ExecutionException ex) {
            throw new AssertionError("다른 스레드의 일이 실패했다", ex.getCause());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError("다른 스레드를 기다리다 끊겼다", ex);
        }
    }


    private static final class MovingClock extends Clock {

        private final AtomicReference<Instant> now;


        private MovingClock(AtomicReference<Instant> now) {
            this.now = now;
        }


        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }


        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }


        @Override
        public Instant instant() {
            return now.get();
        }
    }
}

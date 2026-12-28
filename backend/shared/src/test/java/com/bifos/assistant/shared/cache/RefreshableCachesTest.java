package com.bifos.assistant.shared.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 이름으로 하나나 전부를 다시 읽게 하는지 본다. */
class RefreshableCachesTest {

    private static final Instant NOW = Instant.parse("2027-01-01T00:00:00Z");

    private final RefreshableCaches caches = new RefreshableCaches(Clock.fixed(NOW, ZoneOffset.UTC));
    private final AtomicInteger reads = new AtomicInteger();
    private final RefreshableCache<String, Integer> first = caches.create("first", key -> reads.incrementAndGet());
    private final RefreshableCache<String, Integer> second = caches.create("second", key -> reads.incrementAndGet());


    @Test
    @DisplayName("이름을 주면 그 캐시만 비우고 비운 때를 적는다")
    void refreshesOneByName() {
        first.get("a");
        first.get("b");
        second.get("a");
        assertThat(caches.list()).containsExactly(new CacheState("first", 2, null), new CacheState("second", 1, null));

        CacheRefresh result = caches.refresh("first");

        assertThat(result).isEqualTo(new CacheRefresh(caches.list(), List.of()));
        assertThat(caches.list()).containsExactly(new CacheState("first", 0, NOW), new CacheState("second", 1, null));
        assertThat(first.get("a")).isEqualTo(4);
        assertThat(second.get("a")).isEqualTo(3);
    }


    @Test
    @DisplayName("이름이 없으면 모두 비우고, 하나가 실패해도 나머지는 비우며 실패한 이름을 돌려준다")
    void refreshesAllAndReportsKept() {
        first.get("a");
        caches.register(new Refreshable() {
            @Override
            public String name() {
                return "broken";
            }


            @Override
            public int size() {
                return 7;
            }


            @Override
            public void refresh() {
                throw new IllegalStateException("db down");
            }
        });

        CacheRefresh result = caches.refresh(null);

        assertThat(result.kept()).containsExactly("broken");
        assertThat(result.caches()).containsExactly(new CacheState("broken", 7, null), new CacheState("first", 0, NOW), new CacheState("second", 0, NOW));
    }


    @Test
    @DisplayName("등록하지 않은 이름은 거절하고, 같은 이름은 두 번 등록하지 못한다")
    void rejectsUnknownAndDuplicateName() {
        assertThatThrownBy(() -> caches.refresh("nothing"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> caches.create("first", key -> 1)).isInstanceOf(IllegalStateException.class);
    }
}

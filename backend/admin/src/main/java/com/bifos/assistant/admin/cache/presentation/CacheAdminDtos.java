package com.bifos.assistant.admin.cache.presentation;

import com.bifos.assistant.shared.cache.CacheRefresh;
import com.bifos.assistant.shared.cache.CacheState;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 메모리에 둔 설정과 글을 다시 읽는 관리자 경로의 응답이다. 칸의 뜻은 계약의 {@code admin/cache.yaml} 이 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class CacheAdminDtos {

    public record CacheView(String name, int size, @Nullable Instant refreshedAt) {

        static List<CacheView> of(List<CacheState> states) {
            return states.stream().map(state -> new CacheView(state.name(), state.size(), state.refreshedAt())).toList();
        }
    }

    public record CacheListView(List<CacheView> caches) {

        static CacheListView of(List<CacheState> states) {
            return new CacheListView(CacheView.of(states));
        }
    }

    public record CacheRefreshView(List<CacheView> caches, List<String> kept) {

        static CacheRefreshView of(CacheRefresh result) {
            return new CacheRefreshView(CacheView.of(result.caches()), result.kept());
        }
    }
}

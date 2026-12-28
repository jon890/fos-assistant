package com.bifos.assistant.shared.cache;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * 캐시 하나의 상태다. 담은 값과 열쇠는 없다.
 *
 * @param refreshedAt {@link RefreshableCaches#refresh} 가 마지막으로 다시 읽게 한 때. 서버가 뜬 뒤 없으면 null. 저장이 값 하나를 비운 것은 넣지 않는다
 */
public record CacheState(String name, int size, @Nullable Instant refreshedAt) {
}

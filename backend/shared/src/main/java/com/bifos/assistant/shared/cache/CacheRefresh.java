package com.bifos.assistant.shared.cache;

import java.util.List;

/**
 * 다시 읽게 한 결과다.
 *
 * @param caches 등록한 모든 캐시의 지금 상태
 * @param kept 다시 읽지 못해 옛 값을 계속 쓰는 캐시의 이름
 */
public record CacheRefresh(List<CacheState> caches, List<String> kept) {
}

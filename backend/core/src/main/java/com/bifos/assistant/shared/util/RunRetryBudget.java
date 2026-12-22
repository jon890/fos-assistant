package com.bifos.assistant.shared.util;

import java.util.Map;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;

/** 실행별로 같은 사유의 재시도 안내를 한 번만 허용한다. 오래된 실행은 순서대로 비운다. */
public final class RunRetryBudget {
    private static final int TRACKED_RUNS = 1024;
    private final Map<Long, Set<String>> offered = trackedRuns();


    /** 접근을 동기화하는 호출자가 실행별 상태를 등록 순으로 보관한다. */
    public static <T> Map<Long, T> trackedRuns() {
        return new LinkedHashMap<>() {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, T> eldest) {
                return size() > TRACKED_RUNS;
            }
        };
    }


    public synchronized boolean take(Long executionId, String key) {
        if (executionId == null) {
            return false;
        }
        return offered.computeIfAbsent(executionId, ignored -> new HashSet<>()).add(key);
    }
}

package com.bifos.assistant.shared.util;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;

/** 실행별로 같은 사유의 재시도 안내를 한 번만 허용한다. 오래된 실행은 순서대로 비운다. */
public final class RunRetryBudget {
    private static final int TRACKED_RUNS = 1024;
    private final LinkedHashMap<Long, Set<String>> offered = new LinkedHashMap<>();


    public synchronized boolean take(Long executionId, String key) {
        if (executionId == null) {
            return false;
        }
        boolean first = offered.computeIfAbsent(executionId, ignored -> new HashSet<>()).add(key);
        if (offered.size() > TRACKED_RUNS) {
            offered.pollFirstEntry();
        }
        return first;
    }
}

package com.bifos.assistant.memory.application.port;

import com.bifos.assistant.memory.application.dto.MemoryContextBudget;

/**
 * 기억 조립 예산을 낸다. 운영 구현은 {@code MemoryContextSettings} 이고, 조립기를 직접 만드는 테스트는 람다로 넘긴다.
 */
@FunctionalInterface
public interface MemoryContextBudgets {

    MemoryContextBudget budget();
}

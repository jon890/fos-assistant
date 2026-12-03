package com.bifos.assistant.subscription.application;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * 에이전트마다 개인 구독 토큰 반영의 차례를 정하는 메모리 잠금이다(Claude 구독 설계 「토큰 반영」).
 *
 * <p>잠금 차례는 「메모리 잠금, 그다음 행 잠금」 하나다. 트랜잭션 안에서 이 잠금을 기다리지 않는다. 트랜잭션 안에서는 {@link #tryWith} 만 쓴다.
 * Control Plane 한 대 전제다.
 */
@Component
public class AgentCredentialLocks {

    private final Map<Long, ReentrantLock> locks = new ConcurrentHashMap<>();


    /** 그 에이전트의 잠금을 쥐고 일을 한다. 다른 쪽이 쥐고 있으면 기다린다. 트랜잭션 밖에서만 부른다. */
    public <T> T with(Long agentId, Supplier<T> work) {
        ReentrantLock lock = locks.computeIfAbsent(agentId, id -> new ReentrantLock());
        lock.lock();
        try {
            return work.get();
        } finally {
            lock.unlock();
        }
    }


    /** 그 에이전트의 잠금을 기다리지 않고 잡아 일을 한다. 잡지 못하면 비어 있다. 트랜잭션 안에서 부를 수 있다. */
    public <T> Optional<T> tryWith(Long agentId, Supplier<T> work) {
        ReentrantLock lock = locks.computeIfAbsent(agentId, id -> new ReentrantLock());
        if (!lock.tryLock()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(work.get());
        } finally {
            lock.unlock();
        }
    }
}

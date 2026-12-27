package com.bifos.assistant.subscription.application.support;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 에이전트마다 개인 구독 토큰 반영의 차례를 정하는 메모리 잠금이다(Claude 구독 설계 「토큰 반영」).
 *
 * <p>잠금 차례는 「메모리 잠금, 그다음 행 잠금」 하나다. 트랜잭션 안에서 이 잠금을 기다리지 않는다. 트랜잭션 안에서는 {@link #tryHoldUntilTransactionEnds} 만 쓴다.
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


    /**
     * 그 에이전트의 잠금을 기다리지 않고 잡아 지금 트랜잭션이 끝날 때까지 쥔다. 잡지 못하면 거짓이다.
     *
     * <p>트랜잭션 안의 쓰기가 커밋되기 전에 다른 쪽이 옛 값을 읽고 반영하지 못하게 할 때 쓴다. 사용자 정리가 profile 사본을 지운 뒤 칸을 비우는
     * 커밋까지 맞추기 주기가 그 에이전트에 다시 쓰지 못한다. 트랜잭션 동기화가 켜진 곳에서만 부른다.
     */
    public boolean tryHoldUntilTransactionEnds(Long agentId) {
        ReentrantLock lock = locks.computeIfAbsent(agentId, id -> new ReentrantLock());
        if (!lock.tryLock()) {
            return false;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                lock.unlock();
            }
        });
        return true;
    }
}

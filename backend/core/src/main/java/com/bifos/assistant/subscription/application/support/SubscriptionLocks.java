package com.bifos.assistant.subscription.application.support;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/**
 * 사용자와 선언마다 회사에 보내는 요청의 차례를 정하는 메모리 잠금이다(ChatGPT 와 Grok 구독 연결 설계 「갱신의 차례와 경합」).
 *
 * <p>잠금 차례는 이 잠금, 에이전트 잠금({@link AgentCredentialLocks}), 행 잠금이다. 에이전트 잠금이나 트랜잭션 안에서 이 잠금을 기다리지 않는다.
 * Control Plane 한 대 전제다.
 */
@Component
public class SubscriptionLocks {

    private final Map<Key, ReentrantLock> locks = new ConcurrentHashMap<>();


    private record Key(Long userId, String provider) {
    }


    /** 그 구독의 잠금을 쥐고 일을 한다. 다른 쪽이 쥐고 있으면 기다린다. */
    public <T> T with(Long userId, String provider, Supplier<T> work) {
        ReentrantLock lock = locks.computeIfAbsent(new Key(userId, provider), key -> new ReentrantLock());
        lock.lock();
        try {
            return work.get();
        } finally {
            lock.unlock();
        }
    }
}

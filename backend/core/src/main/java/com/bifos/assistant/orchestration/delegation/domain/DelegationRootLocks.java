package com.bifos.assistant.orchestration.delegation.domain;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 위임 서비스 가 같은 호출 확인과 자리 판정부터 실행 줄 저장까지 한 프로세스에서 루트별로 거는 잠금이다.
 *
 * <p>루트 번호로 정해 둔 수의 잠금 가운데 하나를 고른다. 다른 루트가 같은 잠금을 쓰면 줄을 한 번 더 설 뿐 판정은 틀리지 않는다.
 * 루트마다 잠금을 만들어 두면 루트 수만큼 쌓이고, 다 쓴 잠금을 지우면 지우는 순간 다른 스레드가 옛 잠금을 쥐는 경합이 생긴다.
 */
public final class DelegationRootLocks {

    private static final int STRIPES = 64;

    private final ReentrantLock[] locks = new ReentrantLock[STRIPES];


    public DelegationRootLocks() {
        for (int i = 0; i < STRIPES; i++) {
            locks[i] = new ReentrantLock();
        }
    }


    public ReentrantLock of(Long rootId) {
        return locks[Math.floorMod(rootId.hashCode(), STRIPES)];
    }


    /** 마감 시각까지 잠금을 기다린다. 끊기면 잡지 못한 것과 같게 보고 끊긴 표시는 되살린다. */
    public static boolean tryLock(ReentrantLock lock, long deadline) {
        try {
            return lock.tryLock(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}

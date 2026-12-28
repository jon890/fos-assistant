package com.bifos.assistant.shared.cache;

import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 캐시의 변경마다 하나씩 오르는 번호다. 읽기가 언제의 DB 를 봤는지를 이 번호로 견준다.
 *
 * <p>MySQL 의 트랜잭션은 처음 읽은 때의 DB 를 끝까지 본다. 그래서 트랜잭션 안의 읽기는 캐시를 읽은 때가 아니라 트랜잭션이 시작한 때의 번호를 쓴다.
 */
final class ChangeOrder {

    private final AtomicLong last = new AtomicLong();


    /** 새 변경의 번호다. */
    long next() {
        return last.incrementAndGet();
    }


    /** 방금 시작한 트랜잭션에 지금 번호를 적어 둔다. 바깥 트랜잭션이 멈춘 동안에는 Spring 이 그 트랜잭션의 것을 함께 치워 둔다. */
    void transactionBegan() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new Began(this, last.get()));
        }
    }


    /** 지금 읽는 값이 적어도 이 번호까지의 변경을 담는다. 트랜잭션이 시작한 때를 모르면 비어 있고, 그때 읽은 값은 담지 않는다. */
    OptionalLong readingSince() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            return TransactionSynchronizationManager.getSynchronizations().stream()
                .filter(Began.class::isInstance).map(Began.class::cast).filter(began -> began.order() == this)
                .mapToLong(Began::number).min();
        }
        // 커밋이 끝난 뒤의 정리 단계에서는 앞 트랜잭션의 세션이 아직 묶여 있을 수 있다
        return TransactionSynchronizationManager.isActualTransactionActive() ? OptionalLong.empty() : OptionalLong.of(last.get());
    }


    private record Began(ChangeOrder order, long number) implements TransactionSynchronization {
    }
}

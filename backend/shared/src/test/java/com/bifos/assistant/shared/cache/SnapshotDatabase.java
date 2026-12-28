package com.bifos.assistant.shared.cache;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** MySQL 의 REPEATABLE READ 처럼, 트랜잭션이 처음 읽은 때의 값을 끝까지 보여 주는 작은 DB 다. */
final class SnapshotDatabase extends AbstractPlatformTransactionManager {

    private final Map<String, String> committed = new HashMap<>();
    private final ThreadLocal<Session> current = new ThreadLocal<>();
    private int reads;


    SnapshotDatabase(RefreshableCaches caches) {
        setTransactionExecutionListeners(List.of(caches));
    }


    synchronized Optional<String> read(String key) {
        reads++;
        Session session = current.get();
        if (session == null) {
            return Optional.ofNullable(committed.get(key));
        }
        if (session.snapshot == null) {
            session.snapshot = new HashMap<>(committed);
        }
        return Optional.ofNullable(session.written.getOrDefault(key, session.snapshot.get(key)));
    }


    synchronized void write(String key, String value) {
        Session session = current.get();
        (session == null ? committed : session.written).put(key, value);
    }


    synchronized int reads() {
        return reads;
    }


    TransactionTemplate transaction() {
        return new TransactionTemplate(this);
    }


    TransactionTemplate newTransaction() {
        TransactionTemplate template = new TransactionTemplate(this);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return template;
    }


    @Override
    protected Object doGetTransaction() {
        return current.get() == null ? new Session() : current.get();
    }


    @Override
    protected boolean isExistingTransaction(Object transaction) {
        return current.get() != null;
    }


    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        current.set((Session)transaction);
    }


    /** 바깥 트랜잭션이 있어도 새 트랜잭션은 자기 세션으로 시작한다. */
    @Override
    protected Object doSuspend(Object transaction) {
        Session outer = new Session(current.get());
        Session inner = (Session)transaction;
        inner.written = new HashMap<>();
        inner.snapshot = null;
        current.remove();
        return outer;
    }


    @Override
    protected void doResume(Object transaction, Object suspendedResources) {
        current.set((Session)suspendedResources);
    }


    @Override
    protected synchronized void doCommit(DefaultTransactionStatus status) {
        committed.putAll(current.get().written);
    }


    @Override
    protected void doRollback(DefaultTransactionStatus status) {
        current.get().written.clear();
    }


    @Override
    protected void doSetRollbackOnly(DefaultTransactionStatus status) {
        // 바깥 트랜잭션에 참여한 실패는 Spring 이 전역으로 되돌림 표시를 한다
    }


    @Override
    protected void doCleanupAfterCompletion(Object transaction) {
        current.remove();
    }


    @NoArgsConstructor(access = AccessLevel.PRIVATE)
    private static final class Session {

        private Map<String, String> snapshot;
        private Map<String, String> written = new HashMap<>();


        private Session(Session other) {
            this.snapshot = other.snapshot;
            this.written = other.written;
        }
    }
}

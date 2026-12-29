package com.bifos.assistant.shared.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.ThreadSqlCounter;
import com.bifos.assistant.testsupport.TogetherCalls;
import com.bifos.assistant.user.application.service.InstallationSettingStore;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** 메모리에 둔 설치 전체 설정이 실제 트랜잭션에서도 DB 의 지금 값과 같은지 본다. */
@BackendIntegrationTest
class InstallationSettingCacheTest {

    @Autowired
    InstallationSettingStore settings;

    @Autowired
    TransactionTemplate transactions;


    @Test
    @DisplayName("한 번 읽은 설정은 DB 를 다시 읽지 않고, 저장 바로 뒤의 읽기는 새 값을 준다")
    void readsNewValueRightAfterSave() {
        settings.write("TEST.a", "old");
        assertThat(settings.read("TEST.a")).contains("old");
        assertThat(queries(() -> settings.read("TEST.a"))).isZero();

        settings.write("TEST.a", "new");

        assertThat(settings.read("TEST.a")).contains("new");
        assertThat(queries(() -> settings.read("TEST.a"))).isZero();
    }


    @Test
    @DisplayName("줄이 없는 설정도 담아 두고, 첫 저장 바로 뒤에는 새 값을 준다")
    void readsFirstSaveOfAbsentValue() {
        assertThat(settings.read("TEST.a")).isEmpty();
        assertThat(queries(() -> settings.read("TEST.a"))).isZero();

        transactions.executeWithoutResult(status -> {
            assertThat(settings.readForUpdate("TEST.a")).isEmpty();
            settings.write("TEST.a", "first");
            assertThat(settings.read("TEST.a")).contains("first");
        });

        assertThat(settings.read("TEST.a")).contains("first");
    }


    @Test
    @DisplayName("저장한 트랜잭션 안에서는 방금 쓴 값을 읽고, 되돌리면 앞의 값을 읽는다")
    void rolledBackSaveIsNotSeen() {
        settings.write("TEST.a", "old");
        settings.read("TEST.a");

        transactions.executeWithoutResult(status -> {
            assertThat(settings.readForUpdate("TEST.a")).contains("old");
            settings.write("TEST.a", "undone");
            assertThat(settings.read("TEST.a")).contains("undone");
            inOtherThread(() -> assertThat(settings.read("TEST.a")).contains("old"));
            status.setRollbackOnly();
        });

        assertThat(settings.read("TEST.a")).contains("old");
    }


    @Test
    @DisplayName("커밋되기 전에 다른 요청이 옛 값을 읽어 담아도 커밋 뒤에는 새 값을 읽는다")
    void readOverlappingCommitDoesNotKeepOldValue() {
        settings.write("TEST.a", "old");

        transactions.executeWithoutResult(status -> {
            settings.write("TEST.a", "new");
            inOtherThread(() -> assertThat(settings.read("TEST.a")).contains("old"));
        });

        assertThat(settings.read("TEST.a")).contains("new");
    }


    @Test
    @DisplayName("서로 다른 설정의 첫 저장 둘이 겹쳐도 저장된 값이 모두 읽힌다")
    void readsBothOverlappingFirstSaves() throws Exception {
        assertThat(settings.read("TEST.a")).isEmpty();
        assertThat(settings.read("TEST.b")).isEmpty();

        assertThat(TogetherCalls.outcomes(() -> settings.write("TEST.a", "a"), () -> settings.write("TEST.b", "b")))
            .containsOnly(TogetherCalls.DONE);

        assertThat(settings.read("TEST.a")).contains("a");
        assertThat(settings.read("TEST.b")).contains("b");
    }


    @Test
    @DisplayName("설정을 읽는 서비스의 트랜잭션 안에서 처음 읽은 값도 담아 다음 요청이 DB 를 읽지 않는다")
    void holdsValueReadInsideTransaction() {
        transactions.executeWithoutResult(status -> settings.read("TEST.a"));

        assertThat(queries(() -> settings.read("TEST.a"))).isZero();
    }


    @Test
    @DisplayName("한 설정의 저장은 메모리에 담은 다른 설정을 비우지 않는다")
    void savingOneSettingKeepsOthers() {
        settings.write("TEST.b", "other");
        settings.read("TEST.b");

        settings.write("TEST.a", "mine");

        assertThat(queries(() -> settings.read("TEST.b"))).isZero();
        assertThat(settings.read("TEST.b")).contains("other");
    }


    private static long queries(Supplier<?> read) {
        ThreadSqlCounter.start();
        read.get();
        return ThreadSqlCounter.stop();
    }


    /** 다른 스레드에서 돌리고 끝나기를 기다린다. 그 스레드의 실패는 테스트의 실패로 올린다. */
    private static void inOtherThread(Runnable work) {
        FutureTask<Void> task = new FutureTask<>(work, null);
        Thread.ofVirtual().start(task);
        try {
            task.get();
        } catch (ExecutionException ex) {
            throw new AssertionError("다른 스레드의 일이 실패했다", ex.getCause());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AssertionError("다른 스레드를 기다리다 끊겼다", ex);
        }
    }
}

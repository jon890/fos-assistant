package com.bifos.assistant.user.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.notification.infra.repository.PushDeviceRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.user.application.ThemePackService;
import com.bifos.assistant.user.domain.AppUser;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 사용자 줄의 칸을 {@code @Lock} 으로 읽으면 줄이 잠기고, 기다린 쪽이 앞서 커밋된 값을 읽는지 두 트랜잭션으로 본다. */
@BackendIntegrationTest
class AppUserColumnLockTest {

    @Autowired
    AppUserRepository users;
    @Autowired
    PushDeviceRepository devices;
    @Autowired
    ThemePackService themePacks;
    @Autowired
    PlatformTransactionManager transactionManager;

    private TransactionTemplate transactions;
    private Long userId;


    @BeforeEach
    void setUp() {
        transactions = new TransactionTemplate(transactionManager);
        userId = users.save(AppUser.of("column-lock-" + UUID.randomUUID() + "@example.com", "column-lock", 1L, UserRole.MEMBER)).id();
    }


    @AfterEach
    void tearDown() {
        users.deleteById(userId);
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("기기 칸을 잠그고 읽으면 뒤 트랜잭션이 기다리고, 먼저 사용자를 읽어 두었어도 앞서 커밋된 기기를 읽는다")
    void lockedDeviceReadWaitsAndSeesCommitted() throws Exception {
        CountDownLatch stored = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch loaded = new CountDownLatch(1);
        CompletableFuture<?> first = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            await(loaded);
            assertThat(devices.lockAndReadDevicesJson(userId)).containsExactly((String)null);
            devices.storeDevices(userId, "{\"first\":true}");
            stored.countDown();
            await(release);
        }));
        CompletableFuture<List<String>> second = CompletableFuture.supplyAsync(() -> transactions.execute(status -> {
            // 영속성 문맥과 MySQL 스냅샷이 옛 값을 쥔 상태를 만든다
            users.findById(userId).orElseThrow();
            loaded.countDown();
            await(stored);
            return devices.lockAndReadDevicesJson(userId);
        }));
        try {
            await(stored);
            Thread.sleep(300);
            assertThat(second).as("앞 트랜잭션이 줄을 쥔 동안 끝나지 않는다").isNotDone();
        } finally {
            release.countDown();
        }
        first.get(10, TimeUnit.SECONDS);
        assertThat(second.get(10, TimeUnit.SECONDS)).containsExactly("{\"first\":true}");
    }


    @Test
    @MysqlCase(MysqlCase.Reason.ROW_LOCK)
    @DisplayName("비어 있을 때만 고르는 저장은 다른 기기의 저장을 기다린 뒤 그 이름을 돌려주고 덮지 않는다")
    void chooseIfUnsetWaitsAndReturnsCommitted() throws Exception {
        CountDownLatch chosen = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<?> first = CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            themePacks.choose(userId, "apricot");
            chosen.countDown();
            await(release);
        }));
        await(chosen);
        CompletableFuture<String> second = CompletableFuture.supplyAsync(() -> themePacks.chooseIfUnset(userId, "large-text"));
        try {
            Thread.sleep(300);
            assertThat(second).as("앞 트랜잭션이 줄을 쥔 동안 끝나지 않는다").isNotDone();
        } finally {
            release.countDown();
        }
        first.get(10, TimeUnit.SECONDS);
        assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo("apricot");
        assertThat(themePacks.find(userId)).isEqualTo("apricot");
    }


    @Test
    @DisplayName("한 트랜잭션에서 읽어 둔 사용자의 이름을 고쳐 커밋해도 그 사이 고른 팩과 등록한 기기가 남는다")
    void managedUserFlushKeepsColumns() {
        transactions.executeWithoutResult(status -> {
            AppUser loaded = users.findById(userId).orElseThrow();
            CompletableFuture.runAsync(() -> {
                themePacks.choose(userId, "apricot");
                transactions.executeWithoutResult(other -> devices.storeDevices(userId, "{\"later\":true}"));
            }).join();
            loaded.rename("새 이름");
        });

        AppUser saved = users.findById(userId).orElseThrow();
        assertThat(saved.displayName()).isEqualTo("새 이름");
        assertThat(saved.themePack()).isEqualTo("apricot");
        String json = transactions.execute(status -> devices.findDevicesJson(userId).orElseThrow());
        assertThat(json).isEqualTo("{\"later\":true}");
    }


    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}

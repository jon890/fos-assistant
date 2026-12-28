package com.bifos.assistant.chat.artifact.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.chat.artifact.application.dto.VaultDocumentPlace;
import com.bifos.assistant.chat.artifact.application.service.VaultDocumentCopies;
import com.bifos.assistant.chat.artifact.domain.entity.ChatArtifact;
import com.bifos.assistant.chat.artifact.domain.type.VaultOrigin;
import com.bifos.assistant.chat.artifact.infra.ArtifactVaultWriter;
import com.bifos.assistant.chat.artifact.infra.repository.ChatArtifactRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.crypto.application.DataKeyService;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 「내 파일」 지우기가 비서의 문서 사본 놓기와 겹쳐도 서로를 기다리지 않는지, 지우기가 대화와 사용자 행을 잠그지 않는지 실제 MySQL 의 행
 * 잠금으로 확인한다. H2 는 이 잠금을 재현하지 않는다.
 */
@BackendIntegrationTest
@MysqlIntegrationTest
class ArtifactVaultDeleteLockMysqlTest {

    private static final Duration WAIT = Duration.ofSeconds(5);

    @Autowired
    ArtifactVaultService vault;

    @Autowired
    VaultDocumentCopies documentCopies;

    @Autowired
    ArtifactVaultWriter writer;

    @Autowired
    ChatArtifactRepository rows;

    @Autowired
    AppUserRepository users;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    DataKeyService dataKeys;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    private final ExecutorService threads = Executors.newFixedThreadPool(4);


    @AfterEach
    void tearDown() {
        threads.shutdownNow();
        dataKeys.forgetCachedKeys();
    }


    @Test
    @DisplayName("파일을 지우는 중에 비서가 같은 문서를 읽어도 지우기와 읽기가 교착 없이 둘 다 끝난다")
    void deleteAndPlaceBothFinish() throws Exception {
        AppUser owner = owner();
        Conversation chat = conversations.save(Conversation.startedBy(owner.id(), "가계부", null, Instant.now()));
        long root = keepDocument(owner, chat);
        // 지우기를 뿌리 행을 바꾼 자리에서 멈추려고 묶음 안 파일 행 하나를 넣고 먼저 잠근다
        Long part = new TransactionTemplate(transactions).execute(status -> writer.insertDetached(ChatArtifact.vaultedPart(
            chat.id(), "budget.part", 1, owner.id(), rows.findById(root).orElseThrow().vaultKeyId(), "sealed",
            "part-" + root, root)));
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = holdLock("select id from chat_artifact where id = ? for update", part, release);

        CompletableFuture<Void> deleting = CompletableFuture.runAsync(() -> vault.delete(owner.id(), root), threads);
        assertThatThrownBy(() -> deleting.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
        CompletableFuture<VaultDocumentPlace> placing = CompletableFuture
            .supplyAsync(() -> documentCopies.place(owner.id(), root, chat.id()), threads);
        assertThatThrownBy(() -> placing.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
        release.countDown();

        holder.get(10, TimeUnit.SECONDS);
        deleting.get(20, TimeUnit.SECONDS);
        assertThat(placing.get(20, TimeUnit.SECONDS).status()).isEqualTo(VaultDocumentPlace.Status.NOT_FOUND);
    }


    @Test
    @DisplayName("파일을 지우는 일은 그 파일이 나온 대화와 사용자 행이 잠겨 있어도 기다리지 않고 끝난다")
    void deleteDoesNotWaitForConversationOrUser() throws Exception {
        AppUser owner = owner();
        Conversation chat = conversations.save(Conversation.startedBy(owner.id(), "가계부", null, Instant.now()));
        long root = keepDocument(owner, chat);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> conversationHolder = holdLock("select id from conversation where id = ? for update", chat.id(), release);
        CompletableFuture<Void> userHolder = holdLock("select id from app_user where id = ? for update", owner.id(), release);

        CompletableFuture<Void> deleting = CompletableFuture.runAsync(() -> vault.delete(owner.id(), root), threads);
        deleting.get(10, TimeUnit.SECONDS);
        release.countDown();

        conversationHolder.get(10, TimeUnit.SECONDS);
        userHolder.get(10, TimeUnit.SECONDS);
    }


    private AppUser owner() {
        return users.save(AppUser.of("lock-" + UUID.randomUUID() + "@example.com", "아빠", 1L, UserRole.MEMBER));
    }


    private long keepDocument(AppUser owner, Conversation conversation) {
        return vault
            .keep(
                owner.id(), conversation.id(), null, VaultOrigin.PUT, "budget.pdf",
                "%PDF-1.4\n".getBytes(StandardCharsets.UTF_8), "예산", null, WAIT)
            .item()
            .id();
    }


    /** 그 행을 잠근 트랜잭션을 열고 {@code release} 까지 쥔다. 잠근 뒤에 돌아온다. */
    private CompletableFuture<Void> holdLock(String select, Long id, CountDownLatch release) throws InterruptedException {
        CountDownLatch locked = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(
            () -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForList(select, id);
                locked.countDown();
                await(release);
            }), threads);
        assertThat(locked.await(10, TimeUnit.SECONDS)).isTrue();
        return holder;
    }


    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the test never released the lock");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }
}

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
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.type.ModelSelectionMode;
import com.bifos.assistant.chat.modelchoice.application.ModelSettingStore;
import com.bifos.assistant.chat.turn.application.ChatService;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.ConversationTierChoice;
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
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 「내 파일」 지우기가 비서의 문서 사본 놓기, 대화의 모델 바꾸기와 겹쳐도 서로를 기다리지 않는지 실제 MySQL 의 행 잠금으로 확인한다. H2 는
 * 이 잠금 순서를 재현하지 않는다.
 *
 * <p>지우기를 중간에 멈추려고 검사가 묶음 안 파일 행 하나를 먼저 잠근다. 지우기는 뿌리 행을 바꾼 뒤 그 행에서 멈추고, 그 사이에 다른 쪽을
 * 시작한다.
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
    AgentRepository agents;

    @Autowired
    ChatService chat;

    @Autowired
    ModelSettingStore modelSettings;

    @Autowired
    DataKeyService dataKeys;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    private final ExecutorService threads = Executors.newFixedThreadPool(3);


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

        VaultDocumentPlace placed = overlapWithDelete(owner, chat, root, () -> documentCopies.place(owner.id(), root, chat.id()));

        assertThat(placed.status()).isEqualTo(VaultDocumentPlace.Status.NOT_FOUND);
    }


    @Test
    @DisplayName("파일을 지우는 중에 그 파일이 나온 대화의 모델을 바꿔도 지우기와 바꾸기가 교착 없이 둘 다 끝난다")
    void deleteAndModelChoiceBothFinish() throws Exception {
        AppUser owner = owner();
        String code = "lock-" + UUID.randomUUID();
        Agent agent = agents.save(Agent.of(
            code, code, code, "http://agent-runtime.test/p/" + code, CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            owner.id()));
        Conversation conversation = conversations.save(Conversation.startedBy(owner.id(), "가계부", agent.id(), Instant.now()));
        long root = keepDocument(owner, conversation);
        ConversationTierChoice.define(modelSettings, ModelTier.HIGH, ModelChoice.of("example-provider", "example-model", null));
        CurrentUser user = new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());

        Conversation chosen = overlapWithDelete(
            owner, conversation, root,
            () -> chat.chooseModelTier(user, conversation.id(), ModelSelectionMode.TIER, ModelTier.HIGH, null));

        assertThat(chosen.modelSelectionMode()).isEqualTo(ModelSelectionMode.TIER);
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


    /** 지우기를 뿌리 행을 바꾼 자리에서 멈춰 두고 {@code other} 를 시작한 뒤 풀어 준다. 둘 다 끝나야 하고 {@code other} 의 결과를 준다. */
    private <T> T overlapWithDelete(AppUser owner, Conversation conversation, long root, Supplier<T> other) throws Exception {
        Long part = new TransactionTemplate(transactions).execute(status -> writer.insertDetached(ChatArtifact.vaultedPart(
            conversation.id(), "budget.part", 1, owner.id(), rows.findById(root).orElseThrow().vaultKeyId(), "sealed",
            "part-" + root, root)));

        CountDownLatch partLocked = new CountDownLatch(1);
        CountDownLatch releasePart = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(
            () -> new TransactionTemplate(transactions).executeWithoutResult(status -> {
                jdbc.queryForList("select id from chat_artifact where id = ? for update", part);
                partLocked.countDown();
                await(releasePart);
            }), threads);
        assertThat(partLocked.await(10, TimeUnit.SECONDS)).isTrue();

        CompletableFuture<Void> deleting = CompletableFuture.runAsync(() -> vault.delete(owner.id(), root), threads);
        assertThatThrownBy(() -> deleting.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
        CompletableFuture<T> overlapping = CompletableFuture.supplyAsync(other, threads);
        assertThatThrownBy(() -> overlapping.get(2, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
        releasePart.countDown();

        holder.get(10, TimeUnit.SECONDS);
        deleting.get(20, TimeUnit.SECONDS);
        return overlapping.get(20, TimeUnit.SECONDS);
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

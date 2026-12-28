package com.bifos.assistant.instruction.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.instruction.application.dto.InstructionConfirmation;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.instruction.domain.InstructionId;
import com.bifos.assistant.instruction.infra.repository.InstructionRepository;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.infra.repository.MemoryRepository;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 지시문과 사용자의 기억이 같은 표에 있어도 서로의 잠금을 기다리지 않는지 본다. 색인과 줄 잠금의 범위는 실제 MySQL 에만 있다. */
@BackendIntegrationTest
@MysqlIntegrationTest
class InstructionLockMysqlTest {

    private static final long GROUP = 7_514_000_001L;

    /** 기다리지 않는 일이 끝나기에 넉넉하고, MySQL 의 잠금 대기 한도보다 짧다. */
    private static final int WAIT_SECONDS = 15;

    private final ExecutorService other = Executors.newSingleThreadExecutor();

    @Autowired
    InstructionStartup startup;

    @Autowired
    InstructionCatalog catalog;

    @Autowired
    InstructionChanges changes;

    @Autowired
    PlatformTransactionManager manager;

    @Autowired
    InstructionDocuments documents;

    @Autowired
    InstructionStore store;

    @Autowired
    InstructionRepository instructions;

    @Autowired
    MemoryRepository memories;

    @Autowired
    AppUserRepository users;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    private Long userId;
    private Long memoryId;


    @BeforeEach
    void setUp() {
        userId = users.save(AppUser.of("instruction-lock@example.com", "기억 주인", GROUP, UserRole.MEMBER)).id();
        memoryId = memories.save(memory("lock-first")).id();
    }


    @AfterEach
    void tearDown() throws InterruptedException {
        other.shutdownNow();
        other.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS);
    }


    @Test
    @DisplayName("다른 사용자의 기억 한 줄이 잠겨 있어도 지시문 저장과 되돌리기, 줄이 있는 DB 의 기동이 기다리지 않는다")
    void instructionsDoNotWaitForLockedMemory() {
        String body = documents.history(InstructionCatalog.CONNECTED_FACTS).versions().getFirst().body();
        int edition = instructions.edition().orElseThrow();
        transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT id FROM memory WHERE id = ? FOR UPDATE", Long.class, memoryId);

            withoutWaiting(() -> documents.save(InstructionCatalog.CONNECTED_FACTS, body + "\n더한 문장.", 1, userId, InstructionConfirmation.NONE));
            withoutWaiting(() -> documents.restore(InstructionCatalog.CONNECTED_FACTS, 1, 2, userId, InstructionConfirmation.NONE));
            withoutWaiting(startup::afterSingletonsInstantiated);
        });

        assertThat(instructions.edition()).contains(edition + 2);
    }


    @Test
    @DisplayName("다른 사용자의 기억 한 줄이 잠겨 있어도 빈 DB 의 첫 채우기가 기다리지 않는다")
    void seedingDoesNotWaitForLockedMemory() {
        // 이 지우기는 표를 훑어 잠근 줄을 기다리므로 기억을 잠그기 전에 한다
        InstructionTestSupport.clear(jdbc);
        transactions.executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT id FROM memory WHERE id = ? FOR UPDATE", Long.class, memoryId);

            withoutWaiting(startup::afterSingletonsInstantiated);
        });

        assertThat(instructions.edition()).contains(seeded());
    }


    @Test
    @DisplayName("지시문과 판 번호 문서를 잠근 동안 다른 사용자의 기억을 고치고 넣을 수 있다")
    void memoryDoesNotWaitForLockedInstructions() {
        transactions.executeWithoutResult(status -> {
            assertThat(store.lockEdition()).isPresent();
            assertThat(instructions.lockDocument(InstructionCatalog.CONNECTED_FACTS.id().documentKey())).isPresent();

            withoutWaiting(() -> jdbc.update("UPDATE memory SET title = '고친 제목' WHERE id = ?", memoryId));
            withoutWaiting(() -> memories.save(memory("lock-second")));
        });

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM memory WHERE owner_user_id = ?", Integer.class, userId)).isEqualTo(2);
    }


    @Test
    @DisplayName("지시문이 없는 DB 에 새 서버 둘이 동시에 처음 떠도 둘 다 뜨고 지시문은 한 번만 채워진다")
    void twoServersSeedEmptyDatabaseTogether() throws Exception {
        InstructionTestSupport.clear(jdbc);
        CyclicBarrier bothSawEmpty = new CyclicBarrier(2);
        Callable<Integer> server = () -> {
            InstructionCopies copies = mock(InstructionCopies.class);
            when(copies.read()).thenAnswer(call -> {
                // 두 서버가 모두 빈 DB 를 본 뒤에 넣기 시작한다
                bothSawEmpty.await(WAIT_SECONDS, TimeUnit.SECONDS);
                return new InstructionCopies().read();
            });
            InstructionSets sets = new InstructionSets(catalog, instructions);
            new InstructionStartup(catalog, copies, changes, store, instructions, sets, manager).afterSingletonsInstantiated();
            return sets.current().edition();
        };
        try (ExecutorService servers = Executors.newFixedThreadPool(2)) {
            List<Integer> editions = new ArrayList<>();
            for (Future<Integer> started : servers.invokeAll(List.of(server, server))) {
                editions.add(started.get());
            }
            assertThat(editions).containsExactly(seeded(), seeded());
        }

        assertThat(jdbc.queryForList("SELECT document_key FROM memory WHERE collection = 'instructions'", String.class))
            .as("선언, 사본, 변경 파일의 서로 다른 지시문마다 한 줄과 판 번호 문서. 옛 모양 번호의 글도 남는다")
            .containsExactlyInAnyOrderElementsOf(seededKeys());
    }


    /** 첫 채우기 뒤의 판 번호다. 사본이 아직 없는 새 지시문은 변경 파일마다 판을 하나 올린다. */
    private int seeded() {
        return 1 + changes.read().size();
    }


    private Set<String> seededKeys() {
        Set<String> keys = new TreeSet<>(Set.of(InstructionId.EDITION_DOCUMENT));
        Stream.of(catalog.declarations().stream().map(InstructionDeclaration::id), new InstructionCopies().read().keySet().stream(), changes.read().keySet().stream())
            .flatMap(ids -> ids).map(InstructionId::documentKey).forEach(keys::add);
        return keys;
    }


    private void withoutWaiting(Runnable work) {
        assertThat(other.submit(work)).as("다른 연결의 일").succeedsWithin(WAIT_SECONDS, TimeUnit.SECONDS);
    }


    private Memory memory(String key) {
        return Memory.document(userId, "core", key, "제목", "본문", Instant.parse("2026-12-26T00:00:00Z"));
    }
}

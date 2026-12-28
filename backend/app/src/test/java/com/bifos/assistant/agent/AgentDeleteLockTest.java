package com.bifos.assistant.agent;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentLifecycleService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.domain.ConnectionFields;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.hermes.infra.HermesProfileKeyStore;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.MysqlCase;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 붙이기와 지우기가 같은 에이전트에 함께 올 때 지우기가 잠금을 기다린 뒤 커밋된 바인딩을 떼는지 본다(ADR-20261204 / connector-binding).
 *
 * <p>{@link AgentDeleteMysqlLockTest} 가 같은 검사를 MySQL 에서 돌린다. 테스트 클래스에 트랜잭션을 두지 않는다. 서비스의
 * 트랜잭션과 행 잠금이 실제로 돌아야 동시 요청의 차례를 볼 수 있다. Hermes 대시보드와 커넥터, 도구 목록 경로만 대역이다.
 */
@BackendIntegrationTest
@MysqlCase(MysqlCase.Reason.ROW_LOCK)
class AgentDeleteLockTest {

    private static final String DEMO = "demo-notes";

    @Autowired
    AgentLifecycleService lifecycle;

    @Autowired
    AgentRepository agents;

    @Autowired
    AppUserRepository users;

    @Autowired
    HermesProfileKeyStore keyStore;

    @Autowired
    ConnectorBindingRepository bindingRows;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    HermesToolsetClient toolsets;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    TransactionTemplate transactions;

    /** 이 테스트가 실제 key 디렉터리에 남긴 파일을 지우려고 적어 둔다. */
    private String createdProfile;


    @AfterEach
    void tearDown() {
        if (createdProfile != null) {
            keyStore.delete(createdProfile);
        }
        // 바인딩 줄이 에이전트를 가리켜 남으면 같은 컨텍스트의 다른 검사가 에이전트를 지우지 못한다.
        bindingRows.deleteAll();
        connections.deleteAll();
    }


    /**
     * 붙이기처럼 사용자와 에이전트 행을 잠근 트랜잭션이 바인딩을 적고 커밋 전에 멈춘다.
     *
     * <p>지우기의 트랜잭션이 잠금 없는 읽기로 시작하면 MySQL 에서는 잠금을 기다린 뒤에도 그 바인딩을 보지 못해, 연결을 떼지 않고
     * 에이전트를 지운다.
     */
    @Test
    @DisplayName("붙이기의 잠금을 기다린 지우기는 그 사이 커밋된 바인딩을 보고 연결을 뗀 뒤 지운다")
    void deleteWaitsForBindingAndDetachesIt() throws Exception {
        when(toolsets.readEnabled(anyString(), anyString())).thenReturn(List.of("web", "skills", "todo"));
        CurrentUser kid = member();
        Agent created = lifecycle.create(kid, "숙제 도우미");
        createdProfile = created.hermesProfile();
        ConnectorConnection connection = readyConnection(kid);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> binding = pool.submit(() -> transactions.executeWithoutResult(status -> {
                users.findByIdForUpdate(kid.id()).orElseThrow();
                jdbc.queryForObject("SELECT id FROM agent WHERE id = ? FOR UPDATE", Long.class, created.id());
                ConnectorBinding row = ConnectorBinding.pending(created, connection, "demo", Instant.now());
                row.installed(false, Instant.now());
                bindingRows.saveAndFlush(row);
                locked.countDown();
                await(release);
            }));
            assertThat(locked.await(10, TimeUnit.SECONDS)).as("붙이기가 잠금을 쥐었다").isTrue();
            CountDownLatch waiting = new CountDownLatch(1);
            doAnswer(invocation -> {
                waiting.countDown();
                jdbc.queryForObject("SELECT id FROM app_user WHERE id = ? FOR UPDATE", Long.class, kid.id());
                return users.findById(kid.id());
            }).when(users).findByIdForUpdate(kid.id());

            Future<?> deleting = pool.submit(() -> lifecycle.delete(kid, created.code()));
            assertThat(waiting.await(10, TimeUnit.SECONDS)).isTrue();
            assertThat(deleting.isDone()).as("지우기가 사용자 행 잠금을 기다린다").isFalse();

            release.countDown();

            binding.get(10, TimeUnit.SECONDS);
            deleting.get(10, TimeUnit.SECONDS);
            verify(connector).unbindConnector(created.hermesProfile(), DEMO, created.sandboxOwner());
            assertThat(bindingRows.existsByAgentId(created.id())).isFalse();
            assertThat(agents.findByCode(created.code()).orElseThrow().isDeleted()).isTrue();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }


    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }


    /** 값을 보관 파일에 둔 그 사용자의 READY 연결이다. */
    private ConnectorConnection readyConnection(CurrentUser owner) {
        ConnectorConnection connection = ConnectorConnection.pending(owner.id(), DEMO, Instant.now());
        connection.connected(ConnectionFields.empty(), Instant.now());
        return connections.save(connection);
    }


    private CurrentUser member() {
        String email = "delete-lock-" + UUID.randomUUID() + "@example.com";
        AppUser saved = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        return new CurrentUser(saved.id(), email, email, 1L, UserRole.MEMBER);
    }
}

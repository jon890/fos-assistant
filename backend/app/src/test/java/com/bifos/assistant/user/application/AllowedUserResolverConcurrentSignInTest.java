package com.bifos.assistant.user.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 처음 로그인한 사람의 요청 둘이 함께 사용자를 만들 때, 둘 다 같은 사용자로 이어 가는지 본다.
 *
 * <p>두 요청이 모두 「사용자가 없다」 고 읽은 뒤에 저장하도록, 조회 뒤 저장 앞에 부르는 {@code existsByGroupId} 에서 서로를 기다리게 한다. 그 뒤 늦은 쪽은 먼저 온 쪽의 트랜잭션이 끝날 때까지 한 번 더 기다리므로, 늦은 쪽의 저장은 언제나 커밋된 줄의
 * {@code uk_app_user_email} 에 걸린다. 테스트 클래스에 트랜잭션을 두지 않는다. 두 요청이 각자 트랜잭션을 열어야 한다.
 */
@BackendIntegrationTest
class AllowedUserResolverConcurrentSignInTest {

    private static final String EMAIL = "cousin@example.com";
    private static final String NAME = "사촌";

    @Autowired
    AllowedUserResolver resolver;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AllowedPersonRepository people;


    @BeforeEach
    void setUp() {
        agents.deleteAll();
        users.deleteAll();
        people.deleteAll();
        people.save(AllowedPerson.of(EMAIL, NAME, "cousin"));
    }


    @Test
    @DisplayName("같은 사람의 첫 요청 둘이 함께 사용자를 만들면 둘 다 같은 사용자를 받고 첫 로그인 일은 한 번만 돈다")
    void concurrentFirstSignInsResolveToOneUser() throws Exception {
        CountDownLatch bothRead = new CountDownLatch(2);
        CountDownLatch firstCommitted = new CountDownLatch(1);
        AtomicInteger arrivals = new AtomicInteger();
        // findByEmail 은 실제 쿼리로 둔다. 저장소 spy 는 인터페이스라 실제 메서드를 부를 수 없어, 기다리는 자리의 답은 다른 조회로 만든다.
        // 이 검사의 사용자는 모두 기본 그룹이다.
        // 먼저 온 요청은 바로 저장하고, 늦은 요청은 먼저 온 쪽의 트랜잭션이 끝난 뒤에 저장한다. 순서를 정해 두지 않으면 늦은 쪽의 INSERT 가
        // 커밋 전 줄의 잠금을 기다리는 경로와 바로 중복 키를 만나는 경로가 실행마다 달라진다.
        doAnswer(invocation -> {
            bothRead.countDown();
            assertThat(bothRead.await(10, TimeUnit.SECONDS)).as("두 요청이 모두 사용자가 없다고 읽어야 경합이 생긴다").isTrue();
            if (arrivals.getAndIncrement() == 0) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCompletion(int status) {
                        firstCommitted.countDown();
                    }
                });
            } else {
                assertThat(firstCommitted.await(10, TimeUnit.SECONDS)).as("먼저 온 요청의 트랜잭션이 끝나야 한다").isTrue();
            }
            return users.count() > 0;
        }).when(users).existsByGroupId(UserProvisioningService.DEFAULT_GROUP_ID);

        ExecutorService requests = Executors.newFixedThreadPool(2);
        try {
            Future<Optional<CurrentUser>> first = requests.submit(() -> resolver.resolveCurrentUser(EMAIL, NAME));
            Future<Optional<CurrentUser>> second = requests.submit(() -> resolver.resolveCurrentUser(EMAIL, NAME));

            Long firstId = first.get(30, TimeUnit.SECONDS).orElseThrow().id();
            Long secondId = second.get(30, TimeUnit.SECONDS).orElseThrow().id();

            assertThat(secondId).as("두 요청은 같은 사용자를 받아야 한다").isEqualTo(firstId);
        } finally {
            requests.shutdownNow();
        }

        verify(users, times(2).description("두 요청이 모두 저장을 시도해야 경합을 재현한 것이다")).save(any(AppUser.class));
        List<AppUser> saved = users.findAll();
        assertThat(saved).extracting(AppUser::email).containsExactly(EMAIL);
        assertThat(agents.findAll())
            .as("첫 로그인 리스너는 실제로 저장한 쪽에서만 한 번 돌아 에이전트를 하나만 만든다")
            .hasSize(1)
            .allSatisfy(agent -> assertThat(agent.ownerUserId()).isEqualTo(saved.getFirst().id()));
    }
}

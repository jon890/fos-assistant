package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.service.BrowserSeats;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.config.BrowserSeatProperties;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** 일에 자리를 배정하고 돌려받는 규칙을 실제 DB 로 본다. 규칙은 {@code docs/features/browser/browser-per-subtask/spec.md} 의 REQ3 이다. */
@BackendIntegrationTest
class BrowserSeatsTest {

    private static final Long OWNER = 71_001L;
    private static final BrowserKey OTHERS_WORK = new BrowserKey(71_002L, "subtask:9");
    private static final Instant NOW = Instant.parse("2026-12-24T03:00:00Z");

    @Autowired
    UserBrowserRepository repository;

    @Autowired
    AppUserRepository users;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    private final TestClock clock = new TestClock();


    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM user_browser");
        clock.set(NOW);
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM user_browser");
        jdbc.update("DELETE FROM app_user WHERE email LIKE 'browser-seats-%'");
    }


    @Test
    @DisplayName("상한이 둘이면 한 사람의 일 둘이 저마다 다른 자리와 프로필을 받고, 셋째 일은 받지 못하며, 다른 사람은 받는다")
    void assignsUpToTheUserLimit() {
        BrowserSeats seats = seats(2, 8);

        assertThat(seats.assign(work(1))).isPresent();
        assertThat(seats.assign(work(2))).isPresent();
        assertThat(seats.assign(work(3))).isEmpty();

        assertThat(rows()).extracting(UserBrowser::seatNo).containsExactly(1, 2);
        assertThat(rows()).extracting(UserBrowser::profileKey).doesNotHaveDuplicates();
        assertThat(seats.assign(OTHERS_WORK)).isPresent();
    }


    @Test
    @DisplayName("상한이 하나이면 지금처럼 한 사람이 자리 하나를 돌려 쓰고, 프로필도 나누기 전에 쓰던 것 그대로다")
    void singleSeatKeepsTheOldProfile() {
        BrowserSeats seats = seats(1, 8);
        repository.saveAndFlush(UserBrowser.create(OWNER, UserBrowserService.profileKey(OWNER), NOW));

        assertThat(seats.assign(work(1))).isPresent();
        assertThat(seats.assign(work(2))).isEmpty();
        seats.release(work(1));
        assertThat(seats.assign(work(2))).isPresent();

        assertThat(rows()).singleElement().satisfies(seat -> {
            assertThat(seat.workKey()).isEqualTo(work(2).work());
            assertThat(seat.profileKey()).isEqualTo(UserBrowserService.profileKey(OWNER));
        });
    }


    @Test
    @DisplayName("이미 자리를 받은 일이 다시 청하면 자리가 꽉 찼어도 쓰던 자리를 그대로 준다")
    void sameWorkKeepsItsSeat() {
        BrowserSeats seats = seats(2, 2);
        Long first = seats.assign(work(1)).orElseThrow().id();
        seats.assign(work(2));

        assertThat(seats.assign(work(1)).orElseThrow().id()).isEqualTo(first);
        assertThat(rows()).hasSize(2);
    }


    @Test
    @DisplayName("전체 상한이 차면 자기 몫이 남은 사람도 받지 못하고, 다른 사람이 돌려주면 받는다")
    void serverLimitIsShared() {
        BrowserSeats seats = seats(2, 2);
        seats.assign(work(1));
        seats.assign(OTHERS_WORK);

        assertThat(seats.assign(work(2))).isEmpty();

        seats.release(OTHERS_WORK);
        assertThat(seats.assign(work(2))).isPresent();
    }


    @Test
    @DisplayName("평가 전용 사용자는 모두 합쳐 하나만 받고, 가족의 상한을 줄이지 않는다")
    void evaluationHasItsOwnLimit() {
        BrowserSeats seats = seats(2, 1);

        assertThat(seats.assign(new BrowserKey(evaluationUser(), "turn:1"))).isPresent();
        assertThat(seats.assign(new BrowserKey(evaluationUser(), "turn:2"))).isEmpty();
        assertThat(seats.assign(work(1))).isPresent();
    }


    @Test
    @DisplayName("끄는 중이거나 끄지 못해 컨테이너가 남은 자리는 돌려줬어도 상한에 세고, 사라지면 다시 준다")
    void leftoverContainerCounts() {
        BrowserSeats seats = seats(1, 8);
        seats.assign(work(1));
        for (String status : List.of("STOPPING", "FAILED")) {
            jdbc.update("UPDATE user_browser SET work_key = NULL, assigned_at = NULL, status = ?, container_id = 'left' WHERE user_id = ?", status, OWNER);
            assertThat(seats.assign(work(2))).as(status).isEmpty();
        }

        jdbc.update("UPDATE user_browser SET container_id = NULL WHERE user_id = ?", OWNER);
        assertThat(seats.assign(work(2))).isPresent();
    }


    @Test
    @DisplayName("앞 일이 돌려준 뒤 아직 켜져 있는 자리는 상한이 찼어도 다음 일이 이어 쓴다")
    void reusesRunningSeat() {
        BrowserSeats seats = seats(1, 1);
        seats.assign(work(1));
        jdbc.update("UPDATE user_browser SET work_key = NULL, assigned_at = NULL, status = 'RUNNING', container_id = 'c1' WHERE user_id = ?", OWNER);

        assertThat(seats.assign(work(2))).isPresent();
        assertThat(rows()).hasSize(1);
    }


    @Test
    @DisplayName("한 사람의 일 여덟이 동시에 청해도 상한만큼만 받는다")
    void concurrentRequestsStayWithinLimit() throws Exception {
        BrowserSeats seats = seats(2, 8);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<Boolean>> requests = IntStream.rangeClosed(1, 8)
                .<Callable<Boolean>>mapToObj(no -> () -> seats.assign(work(no)).isPresent())
                .toList();
            int given = 0;
            for (Future<Boolean> answer : pool.invokeAll(requests)) {
                given += answer.get() ? 1 : 0;
            }
            assertThat(given).isEqualTo(2);
        }
        assertThat(rows()).hasSize(2);
    }


    @Test
    @DisplayName("서버가 다시 뜨면 자리를 받은 일을 먼저 받은 순서로 되찾고, 자리가 없는 일을 돌려줘도 아무 일도 없다")
    void listsAssignedInOrder() {
        BrowserSeats seats = seats(2, 8);
        seats.assign(work(2));
        clock.set(NOW.plusSeconds(1));
        seats.assign(OTHERS_WORK);
        clock.set(NOW.plusSeconds(2));
        seats.assign(work(1));

        seats.release(work(7));

        assertThat(seats(2, 8).assigned()).containsExactly(work(2), OTHERS_WORK, work(1));
    }


    @Test
    @DisplayName("열린 트랜잭션 안에서 자리를 청하면 잠금 순서가 뒤집히므로 바로 거절한다")
    void refusesInsideTransaction() {
        BrowserSeats seats = seats(2, 8);
        TransactionTemplate outer = new TransactionTemplate(transactions);

        assertThatThrownBy(() -> outer.executeWithoutResult(status -> seats.assign(work(1)))).isInstanceOf(IllegalStateException.class);
        assertThat(rows()).isEmpty();
    }


    private BrowserSeats seats(int perUser, int serverMax) {
        BrowserProperties settings = mock(BrowserProperties.class);
        when(settings.maxRunning()).thenReturn(serverMax);
        return new BrowserSeats(repository, LiveProperties.fixed(BrowserSeatProperties.class, new BrowserSeatProperties(perUser)),
            LiveProperties.fixed(BrowserProperties.class, settings), new TransactionTemplate(transactions), clock);
    }


    private Long evaluationUser() {
        AppUser user = users.saveAndFlush(AppUser.of("browser-seats-" + UUID.randomUUID() + "@example.com", "평가", 1L, UserRole.MEMBER));
        jdbc.update("UPDATE app_user SET evaluation = TRUE WHERE id = ?", user.id());
        return user.id();
    }


    private List<UserBrowser> rows() {
        return repository.findByUserIdOrderBySeatNoAsc(OWNER);
    }


    private static BrowserKey work(int no) {
        return new BrowserKey(OWNER, "subtask:" + no);
    }
}

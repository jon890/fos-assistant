package com.bifos.assistant.browser.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import com.bifos.assistant.browser.application.dto.BrowserSeatVacated;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.service.application.BrowserImageVersions;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.shared.concurrent.VirtualThreadBackgroundTasks;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeBrowserRuntime;
import com.bifos.assistant.testsupport.FakeBrowserService;
import com.bifos.assistant.testsupport.NoopBrowserProfileStore;
import com.bifos.assistant.testsupport.TestClock;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 일마다 브라우저 자리를 배정하고 비우는 규칙을 실제 DB 로 본다. 규칙은 {@code docs/features/browser/browser-per-subtask/spec.md} 의 REQ3, REQ4, REQ11
 * 이다.
 */
@BackendIntegrationTest
class BrowserSeatsTest {

    private static final Long OWNER = 71_001L;
    private static final Long OTHER = 71_002L;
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
    private final FakeBrowserRuntime runtime = new FakeBrowserRuntime();
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final List<String> deletedProfiles = new ArrayList<>();
    private boolean profileFails;
    private BrowserSeats seats;
    private UserBrowserService service;


    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM user_browser");
        clock.set(NOW);
        seats = seats(BrowserSeats.PER_USER * 2);
        service = service();
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM user_browser");
        jdbc.update("DELETE FROM app_user WHERE email LIKE 'browser-seats-%'");
    }


    @Test
    @DisplayName("한 사용자의 일 넷이 저마다 다른 자리와 프로필을 받고, 다섯째 일은 받지 못하며, 다른 사용자의 몫은 줄지 않는다")
    void fourWorksPerUser() {
        for (int work = 1; work <= BrowserSeats.PER_USER; work++) {
            assertThat(seats.assign(work(work))).isTrue();
        }

        assertThat(seats.assign(work(5))).isFalse();

        assertThat(rows()).extracting(UserBrowser::seatNo).containsExactly(1, 2, 3, 4);
        assertThat(rows()).extracting(UserBrowser::profileKey).doesNotHaveDuplicates();
        assertThat(seats.holds(work(5))).isFalse();
        assertThat(seats.assign(browser(OTHER, "subtask:9"))).isTrue();
    }


    @Test
    @DisplayName("이미 자리를 받은 일이 다시 청하면 자리가 꽉 찼어도 쓰던 자리와 프로필을 그대로 쓴다")
    void sameWorkKeepsItsSeat() {
        for (int work = 1; work <= BrowserSeats.PER_USER; work++) {
            seats.assign(work(work));
        }
        String profile = row(work(2)).profileKey();

        assertThat(seats.assign(work(2))).isTrue();

        assertThat(row(work(2)).profileKey()).isEqualTo(profile);
        assertThat(rows()).hasSize(BrowserSeats.PER_USER);
    }


    @Test
    @DisplayName("가족 전체의 상한이 차면 자기 몫이 남은 사용자도 받지 못하고, 한 자리가 비면 받는다")
    void familyLimitIsShared() {
        seats = seats(2);
        assertThat(seats.assign(work(1))).isTrue();
        assertThat(seats.assign(browser(OTHER, "subtask:9"))).isTrue();

        assertThat(seats.assign(work(2))).isFalse();

        service.vacate(browser(OTHER, "subtask:9"));
        assertThat(seats.assign(work(2))).isTrue();
    }


    @Test
    @DisplayName("평가 전용 사용자는 모두 합쳐 하나만 받고, 가족의 상한을 줄이지 않는다")
    void evaluationHasItsOwnLimit() {
        seats = seats(1);
        Long first = evaluationUser();
        Long second = evaluationUser();

        assertThat(seats.assign(browser(first))).isTrue();
        assertThat(seats.assign(browser(second))).isFalse();
        assertThat(seats.assign(work(1))).as("평가가 쓰는 브라우저는 가족의 상한에 들지 않는다").isTrue();
    }


    @Test
    @DisplayName("끄지 못해 컨테이너가 남은 자리는 상한에 세고, 컨테이너 없이 실패한 빈 자리는 세지 않는다")
    void leftoverContainerCounts() {
        seats = seats(1);
        seats.assign(work(1));
        jdbc.update("UPDATE user_browser SET work_key = NULL, assigned_at = NULL, status = 'FAILED', container_id = 'left' WHERE user_id = ?", OWNER);

        assertThat(seats.assign(work(2))).isFalse();

        jdbc.update("UPDATE user_browser SET container_id = NULL WHERE user_id = ?", OWNER);
        assertThat(seats.assign(work(2))).isTrue();
    }


    @Test
    @DisplayName("끝난 일이 비운 자리는 다음 일이 다시 쓰되, 앞 일의 로그인이 남지 않게 프로필은 새로 만든다")
    void reusesVacatedSeatWithFreshProfile() {
        seats.assign(work(1));
        UserBrowser before = row(work(1));

        service.vacate(work(1));
        seats.assign(work(2));

        UserBrowser after = row(work(2));
        assertThat(after.id()).isEqualTo(before.id());
        assertThat(after.profileKey()).isNotEqualTo(before.profileKey());
        assertThat(deletedProfiles).containsExactly(before.profileKey());
    }


    @Test
    @DisplayName("일마다 나누기 전에 쓰던 0번 자리에는 일을 배정하지 않는다")
    void neverAssignsSeatZero() {
        repository.saveAndFlush(UserBrowser.seat(OWNER, 0, "0".repeat(64), NOW));

        seats.assign(work(1));

        assertThat(row(work(1)).seatNo()).isEqualTo(1);
        assertThat(rows().getFirst().workKey()).isNull();
        assertThat(rows().getFirst().profileKey()).isEqualTo("0".repeat(64));
    }


    @Test
    @DisplayName("서버가 다시 뜨면 배정한 일을 먼저 받은 순서로 돌려준다")
    void listsAssignedInOrder() {
        seats.assign(work(2));
        clock.set(NOW.plusSeconds(1));
        seats.assign(browser(OTHER, "subtask:9"));
        clock.set(NOW.plusSeconds(2));
        seats.assign(work(1));

        assertThat(seats.assigned()).containsExactly(work(2), browser(OTHER, "subtask:9"), work(1));
    }


    @Test
    @DisplayName("켜진 자리를 비우면 컨테이너를 끄고 프로필을 지운 뒤 일의 키를 비우고 자리가 비었다고 알린다")
    void vacateStopsAndClears() {
        seats.assign(work(1));
        service.start(work(1));
        String profile = row(work(1)).profileKey();

        service.vacate(work(1));

        assertThat(runtime.containers()).isEmpty();
        assertThat(deletedProfiles).containsExactly(profile);
        assertThat(rows()).singleElement().satisfies(seat -> {
            assertThat(seat.workKey()).isNull();
            assertThat(seat.assignedAt()).isNull();
            assertThat(seat.status()).isEqualTo(UserBrowserStatus.STOPPED);
        });
        verify(events).publishEvent(new BrowserSeatVacated(work(1)));
    }


    @Test
    @DisplayName("프로필을 지우지 못하면 자리는 그 일의 것으로 남아 다른 일이 쓰지 못하고, 다시 비우면 지운다")
    void keepsSeatWhenProfileRemains() {
        seats = seats(1);
        seats.assign(work(1));
        profileFails = true;

        assertThatThrownBy(() -> service.vacate(work(1))).isInstanceOf(IllegalStateException.class);
        assertThat(seats.holds(work(1))).isTrue();
        assertThat(seats.assign(work(2))).isFalse();
        verify(events, never()).publishEvent(new BrowserSeatVacated(work(1)));

        profileFails = false;
        service.vacate(work(1));
        assertThat(seats.assign(work(2))).isTrue();
    }


    @Test
    @DisplayName("사람을 기다리는 자리는 정한 시간 동안 쓰지 않았을 때만 비운다")
    void vacatesOnlyIdleSeat() {
        seats.assign(work(1));
        service.start(work(1));

        assertThat(service.vacateIfIdle(work(1), NOW.minusSeconds(1))).isFalse();
        assertThat(seats.holds(work(1))).isTrue();

        assertThat(service.vacateIfIdle(work(1), NOW.plusSeconds(1))).isTrue();
        assertThat(seats.holds(work(1))).isFalse();
    }


    @Test
    @DisplayName("다른 정리 트랜잭션 안에서 비우면 되돌릴 수 있으므로 자리가 비었다고 알리지 않는다")
    void doesNotAnnounceInsideTransaction() {
        seats.assign(work(1));

        new TransactionTemplate(transactions).executeWithoutResult(status -> service.vacate(work(1)));

        assertThat(seats.holds(work(1))).isFalse();
        verify(events, never()).publishEvent(new BrowserSeatVacated(work(1)));
    }


    private static BrowserKey work(int number) {
        return browser(OWNER, "subtask:" + number);
    }


    private List<UserBrowser> rows() {
        return repository.findByUserIdOrderBySeatNoAsc(OWNER);
    }


    private UserBrowser row(BrowserKey work) {
        return repository.find(work).orElseThrow();
    }


    private Long evaluationUser() {
        AppUser user = users.saveAndFlush(AppUser.of("browser-seats-" + UUID.randomUUID() + "@example.com", "평가", 1L, UserRole.MEMBER));
        jdbc.update("UPDATE app_user SET evaluation = TRUE WHERE id = ?", user.id());
        return user.id();
    }


    private BrowserSeats seats(int familyLimit) {
        return new BrowserSeats(repository, LiveProperties.fixed(BrowserProperties.class, properties(familyLimit)),
            new TransactionTemplate(transactions), clock);
    }


    private UserBrowserService service() {
        LiveProperties<BrowserProperties> properties = LiveProperties.fixed(BrowserProperties.class, properties(BrowserSeats.PER_USER));
        FakeBrowserService link = FakeBrowserService.ready();
        BrowserScreens screens = new BrowserScreens(new FakeRemoteScreen(), new VirtualThreadBackgroundTasks(), new BrowserUsage(),
            new BrowserAgentTabs(), TestBrowserOwners.nobody(), () -> Duration.ofMinutes(30), Duration.ofSeconds(2));
        return new UserBrowserService(repository, runtime, new RecordingProfiles(), link, properties, clock, screens,
            new BrowserActivityTracker(repository, clock), events, new BrowserLoginHold(), new BrowserImageVersions(properties, runtime, link));
    }


    private static BrowserProperties properties(int maxRunning) {
        return new BrowserProperties(true, "https://browser-proxy.example.test", "example/browser:test", "example-browser", 9999, "build/unused",
            "/example/browser-profiles", "/example/profile", 512, 1.0, 256, 128, maxRunning, Duration.ofMinutes(10), Duration.ofMillis(100),
            Duration.ofMinutes(30), Duration.ofMinutes(30), null, Duration.ofSeconds(10), 4, null);
    }


    /** 지운 프로필을 적고, 실패를 켜 두면 지우지 못한다. */
    private final class RecordingProfiles extends NoopBrowserProfileStore {

        @Override
        public void delete(String profileKey) {
            if (profileFails) {
                throw new IllegalStateException("profile is in use");
            }
            deletedProfiles.add(profileKey);
        }
    }
}

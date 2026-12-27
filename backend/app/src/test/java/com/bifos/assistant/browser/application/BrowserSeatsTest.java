package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.service.BrowserSeats;
import com.bifos.assistant.browser.config.BrowserProperties;
import com.bifos.assistant.browser.config.BrowserSeatProperties;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 자리를 몇 개까지 주고 켜는지 세는 규칙을 실제 DB 로 본다. 규칙은 {@code docs/features/browser/browser-per-subtask/spec.md} 의 REQ3 이다. */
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


    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM user_browser");
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM user_browser");
        jdbc.update("DELETE FROM app_user WHERE email LIKE 'browser-seats-%'");
    }


    @Test
    @DisplayName("상한이 둘이면 둘째 자리까지 주고 셋째는 주지 않으며, 비어 있는 번호 가운데 가장 앞선 번호를 준다")
    void givesUpToTheUserLimit() {
        BrowserSeats seats = seats(2, 8);

        assertThat(seats.next(OWNER, Set.of(1))).contains(2);
        assertThat(seats.next(OWNER, Set.of(2))).contains(1);
        assertThat(seats.next(OWNER, Set.of(1, 2))).isEmpty();
    }


    @Test
    @DisplayName("상한이 하나이면 켜진 브라우저가 없어도 둘째 자리를 주지 않고 DB 도 읽지 않는다")
    void singleSeatNeverOpensAnother() {
        UserBrowserRepository unread = mock(UserBrowserRepository.class);

        assertThat(seats(unread, 1, 8).next(OWNER, Set.of(1))).isEmpty();
        verifyNoInteractions(unread);
    }


    @Test
    @DisplayName("전체 상한이 차면 자기 몫이 남은 사람도 켜지 못하고 둘째 자리도 받지 못하며, 다른 사람이 끄면 받는다")
    void serverLimitIsShared() {
        BrowserSeats seats = seats(2, 2);
        browser(OWNER, "RUNNING", "c1");
        browser(OTHER, "STARTING", null);

        assertThat(seats.next(OWNER, Set.of(1))).isEmpty();
        assertThatThrownBy(() -> seats.requireRoom(OWNER)).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.BROWSER_CAPACITY));

        jdbc.update("UPDATE user_browser SET status = 'STOPPED' WHERE user_id = ?", OTHER);
        assertThat(seats.next(OWNER, Set.of(1))).contains(2);
        assertThatCode(() -> seats.requireRoom(OWNER)).doesNotThrowAnyException();
    }


    @Test
    @DisplayName("평가 전용 사용자는 모두 합쳐 하나만 켜고, 가족의 상한을 줄이지 않는다")
    void evaluationHasItsOwnLimit() {
        BrowserSeats seats = seats(2, 1);
        browser(evaluationUser(), "RUNNING", "c1");

        assertThatThrownBy(() -> seats.requireRoom(evaluationUser())).isInstanceOf(ApiException.class);
        assertThatCode(() -> seats.requireRoom(OWNER)).doesNotThrowAnyException();
    }


    @Test
    @DisplayName("끄지 못해 컨테이너가 남은 브라우저는 상한에 세고, 컨테이너가 사라지면 세지 않는다")
    void leftoverContainerCounts() {
        BrowserSeats seats = seats(2, 1);
        browser(OTHER, "FAILED", "left");
        assertThatThrownBy(() -> seats.requireRoom(OWNER)).isInstanceOf(ApiException.class);

        jdbc.update("UPDATE user_browser SET container_id = NULL WHERE user_id = ?", OTHER);
        assertThatCode(() -> seats.requireRoom(OWNER)).doesNotThrowAnyException();
    }


    private void browser(Long userId, String status, String container) {
        repository.saveAndFlush(UserBrowser.create(userId, UserBrowserService.profileKey(userId), NOW));
        jdbc.update("UPDATE user_browser SET status = ?, container_id = ? WHERE user_id = ?", status, container, userId);
    }


    private BrowserSeats seats(int perUser, int serverMax) {
        return seats(repository, perUser, serverMax);
    }


    private static BrowserSeats seats(UserBrowserRepository browsers, int perUser, int serverMax) {
        BrowserProperties settings = mock(BrowserProperties.class);
        when(settings.maxRunning()).thenReturn(serverMax);
        return new BrowserSeats(browsers, LiveProperties.fixed(BrowserSeatProperties.class, new BrowserSeatProperties(perUser)),
            LiveProperties.fixed(BrowserProperties.class, settings));
    }


    private Long evaluationUser() {
        AppUser user = users.saveAndFlush(AppUser.of("browser-seats-" + UUID.randomUUID() + "@example.com", "평가", 1L, UserRole.MEMBER));
        jdbc.update("UPDATE app_user SET evaluation = TRUE WHERE id = ?", user.id());
        return user.id();
    }
}

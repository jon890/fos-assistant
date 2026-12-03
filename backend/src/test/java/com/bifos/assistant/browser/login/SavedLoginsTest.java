package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.application.UserBrowserPurge;
import com.bifos.assistant.browser.login.application.SavedLoginAccessLog;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.login.infra.BrowserSavedLoginRepository;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 저장한 로그인의 저장 판정, 암호화, 기록을 실제 DB(H2)와 실제 데이터 key 로 본다. 근거는 docs/features/browser/in-chat-login/design.md 의
 * 「PR2 저장 표」, 「PR2 저장」, 「PR2 사용 기록」 이다.
 */
@BackendIntegrationTest
class SavedLoginsTest {

    /** 합성 비밀값이다. 실제 계정과 상관없다. */
    private static final String PASSWORD = "synthetic-pw-" + UUID.randomUUID();
    private static final String USERNAME = "synthetic-id-" + UUID.randomUUID();
    private static final String NAVER_LABEL = "네이버로 로그인";
    private static final LoginMethod KAKAO = LoginMethod.provider("카카오로 로그인", "카카오",
        List.of(new LoginMethod.Option("카카오", "카카오로 로그인"), new LoginMethod.Option("네이버", NAVER_LABEL)));

    @Autowired
    SavedLogins savedLogins;

    @Autowired
    BrowserSavedLoginRepository repository;

    @Autowired
    AppUserRepository users;

    @Autowired
    BinaryCipher cipher;

    @Autowired
    BrowserSiteBlocks siteBlocks;

    @Autowired
    Clock clock;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserBrowserPurge browserPurge;

    @Autowired
    SavedLoginAccessLog accessLog;

    private final List<Long> userIds = new ArrayList<>();


    @BeforeEach
    void setUp() {
        jdbc.update("DELETE FROM group_setting WHERE setting_key = 'BROWSER_BLOCKED_SITES'");
    }


    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM group_setting WHERE setting_key = 'BROWSER_BLOCKED_SITES'");
        for (Long id : userIds) {
            jdbc.update("DELETE FROM browser_saved_login WHERE user_id = ?", id);
            jdbc.update("DELETE FROM user_browser WHERE user_id = ?", id);
        }
        userIds.clear();
    }


    @Test
    @DisplayName("저장하면 아이디와 비밀번호의 원문이 어느 테이블의 문자열 칸에도 없고, 그 줄의 AAD 로만 풀린다")
    void storesOnlySealedValues() {
        Long owner = user();
        Long other = user();

        assertThat(savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD)))
            .isEqualTo(SaveOutcome.SAVED);
        savedLogins.save(other, "naver.com", "nid.naver.com", credentials("other-id", "other-pw"));

        assertThat(columnsContaining(PASSWORD)).isEmpty();
        assertThat(columnsContaining(USERNAME)).isEmpty();
        BrowserSavedLogin row = repository.findByUserIdAndSite(owner, "naver.com").orElseThrow();
        BrowserSavedLogin otherRow = repository.findByUserIdAndSite(other, "naver.com").orElseThrow();
        assertThat(row.hasValues()).isTrue();
        assertThat(open(row, row, "password_sealed")).contains(PASSWORD);
        assertThat(open(row, row, "username_sealed")).contains(USERNAME);
        // 다른 줄이나 다른 칸의 자리로 옮긴 암호문은 열리지 않는다
        assertThat(open(row, otherRow, "password_sealed")).isEmpty();
        assertThat(cipher.openBytes(row.contentKeyId(), row.userId(),
            "browser_saved_login:" + row.id() + ":column:username_sealed:user:" + row.userId(), row.passwordSealed()))
                .isEmpty();
        assertThat(row.history()).doesNotContain(PASSWORD).doesNotContain(USERNAME);
    }


    @Test
    @DisplayName("같은 사이트에 다시 저장하면 한 줄의 값과 로그인 호스트를 바꾸고 다시 확인 필요를 쓸 수 있음으로 둔다")
    void replacesSameSite() {
        Long owner = user();
        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));
        jdbc.update("UPDATE browser_saved_login SET status = 'RECHECK' WHERE user_id = ?", owner);

        assertThat(savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, "new-" + PASSWORD)))
            .isEqualTo(SaveOutcome.REPLACED);

        assertThat(repository.findByUserIdOrderBySiteAsc(owner)).hasSize(1);
        BrowserSavedLogin row = repository.findByUserIdAndSite(owner, "naver.com").orElseThrow();
        assertThat(row.status()).isEqualTo(SavedLoginStatus.READY);
        assertThat(open(row, row, "password_sealed")).contains("new-" + PASSWORD);
        assertThat(kinds(row)).containsExactlyInAnyOrder(SavedLoginEvent.SAVED, SavedLoginEvent.REPLACED);
    }


    @Test
    @DisplayName("막는 사이트와 관리자가 더한 사이트, 사이트 밖의 로그인 호스트는 저장하지 않고 계정 로그인 화면은 저장한다")
    void blocksLoginBlockedSites() {
        Long owner = user();
        siteBlocks.replace(1L, List.of("example-blocked.test"));

        assertThat(savedLogins.save(owner, "kbstar.com", "obank.kbstar.com", credentials(USERNAME, PASSWORD)))
            .isEqualTo(SaveOutcome.BLOCKED);
        assertThat(savedLogins.save(owner, "example-blocked.test", "login.example-blocked.test",
            credentials(USERNAME, PASSWORD))).isEqualTo(SaveOutcome.BLOCKED);
        assertThat(savedLogins.save(owner, "myaccount.google.com", "myaccount.google.com",
            credentials(USERNAME, PASSWORD))).isEqualTo(SaveOutcome.BLOCKED);
        assertThat(savedLogins.save(owner, "naver.com", "evil.example", credentials(USERNAME, PASSWORD)))
            .isEqualTo(SaveOutcome.BLOCKED);
        assertThat(repository.findByUserIdOrderBySiteAsc(owner)).isEmpty();

        assertThat(savedLogins.save(owner, "google.com", "accounts.google.com", credentials(USERNAME, PASSWORD)))
            .isEqualTo(SaveOutcome.SAVED);
        assertThat(savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD)))
            .isEqualTo(SaveOutcome.SAVED);
    }


    @Test
    @DisplayName("스위치를 끈 사이트는 값을 바꾸지 않고, 아이디를 모르면 줄을 만들지 않는다. 받은 바이트는 끝나면 지운다")
    void skipsDisabledAndUnknownUsername() {
        Long owner = user();
        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));
        savedLogins.setEnabled(owner, "naver.com", false);
        String before = repository.findByUserIdAndSite(owner, "naver.com").orElseThrow().passwordSealed();

        LoginCredentials next = credentials(USERNAME, "new-" + PASSWORD);
        assertThat(savedLogins.save(owner, "naver.com", "nid.naver.com", next)).isEqualTo(SaveOutcome.DISABLED);
        assertThat(repository.findByUserIdAndSite(owner, "naver.com").orElseThrow().passwordSealed()).isEqualTo(before);
        assertThat(next.password()).containsOnly((byte)0);

        assertThat(savedLogins.save(owner, "wanted.jobs", "id.wanted.jobs", credentials("", PASSWORD)))
            .isEqualTo(SaveOutcome.SKIPPED);
        assertThat(repository.findByUserIdAndSite(owner, "wanted.jobs")).isEmpty();
    }


    @Test
    @DisplayName("설정 값이 꺼졌거나 암호화를 쓸 수 없으면 줄을 만들지 않고 저장할 수 없다고 답한다")
    void refusesWithoutEncryptionOrSetting() {
        Long owner = user();
        SavedLogins off = new SavedLogins(
            new SavedLoginProperties(false), cipher, repository, siteBlocks, clock, new TransactionTemplate(transactions), accessLog);
        SavedLogins noKek = new SavedLogins(
            new SavedLoginProperties(true), new DisabledCipher(), repository, siteBlocks, clock, new TransactionTemplate(transactions), accessLog);

        assertThat(off.available()).isFalse();
        assertThat(off.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD)))
            .isEqualTo(SaveOutcome.UNAVAILABLE);
        assertThat(noKek.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD)))
            .isEqualTo(SaveOutcome.UNAVAILABLE);
        assertThat(repository.findByUserIdOrderBySiteAsc(owner)).isEmpty();
        assertThat(SaveOutcome.UNAVAILABLE.notice()).contains("save_unavailable");
    }


    @Test
    @DisplayName("KEK 는 있어도 데이터 key 를 쓰지 못하면 빈 줄도 남기지 않고, KEK 가 없어도 목록과 지우기, 스위치는 되며 아이디는 빈 값이다")
    void keyFailureLeavesNoRowAndListStillWorks() {
        Long owner = user();
        SavedLogins brokenKey = new SavedLogins(
            new SavedLoginProperties(true), new BrokenKeyCipher(), repository, siteBlocks, clock, new TransactionTemplate(transactions), accessLog);
        assertThat(brokenKey.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD)))
            .isEqualTo(SaveOutcome.UNAVAILABLE);
        assertThat(repository.findByUserIdOrderBySiteAsc(owner)).isEmpty();

        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));
        savedLogins.save(owner, "wanted.jobs", "id.wanted.jobs", credentials(USERNAME, PASSWORD));
        SavedLogins noKek = new SavedLogins(
            new SavedLoginProperties(true), new DisabledCipher(), repository, siteBlocks, clock, new TransactionTemplate(transactions), accessLog);
        SavedLoginList list = noKek.list(owner);
        assertThat(list.available()).isFalse();
        assertThat(list.items()).extracting(SavedLoginList.Item::username).containsOnly("");
        noKek.setEnabled(owner, "naver.com", false);
        noKek.delete(owner, "wanted.jobs");
        assertThat(savedLogins.list(owner).items()).singleElement().satisfies(item -> {
            assertThat(item.site()).isEqualTo("naver.com");
            assertThat(item.enabled()).isFalse();
            assertThat(item.username()).isEqualTo(USERNAME);
        });
    }


    @Test
    @DisplayName("저장 뒤 관리자가 그 사이트를 막으면 값은 남고 목록에서 막힌 사이트로 보인다")
    void listsBlockedAfterAdminBlocks() {
        Long owner = user();
        savedLogins.save(owner, "shop.example", "login.shop.example", credentials(USERNAME, PASSWORD));
        assertThat(savedLogins.list(owner).items()).singleElement().satisfies(item -> assertThat(item.blocked()).isFalse());

        siteBlocks.replace(1L, List.of("shop.example"));

        assertThat(savedLogins.list(owner).items()).singleElement().satisfies(item -> {
            assertThat(item.blocked()).isTrue();
            assertThat(item.siteName()).isEqualTo("shop.example");
        });
    }


    @Test
    @DisplayName("같은 사이트의 첫 저장 둘이 겹쳐도 한 줄이고, 스위치와 지우기가 겹쳐도 어느 변경도 잃지 않는다")
    void concurrentWritesKeepOneRow() throws Exception {
        Long owner = user();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CyclicBarrier barrier = new CyclicBarrier(2);
            Callable<SaveOutcome> save = () -> {
                barrier.await(5, TimeUnit.SECONDS);
                return savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));
            };
            Future<SaveOutcome> first = pool.submit(save);
            Future<SaveOutcome> second = pool.submit(save);
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(SaveOutcome.SAVED, SaveOutcome.REPLACED);
            assertThat(repository.findByUserIdOrderBySiteAsc(owner)).hasSize(1);

            CyclicBarrier both = new CyclicBarrier(2);
            Future<?> toggle = pool.submit(() -> {
                both.await(5, TimeUnit.SECONDS);
                savedLogins.setEnabled(owner, "naver.com", false);
                return null;
            });
            Future<?> delete = pool.submit(() -> {
                both.await(5, TimeUnit.SECONDS);
                savedLogins.delete(owner, "naver.com");
                return null;
            });
            toggle.get(10, TimeUnit.SECONDS);
            delete.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        BrowserSavedLogin row = repository.findByUserIdAndSite(owner, "naver.com").orElseThrow();
        assertThat(row.hasValues()).isFalse();
        assertThat(row.enabled()).isFalse();
        assertThat(kinds(row)).contains(SavedLoginEvent.SAVED, SavedLoginEvent.DELETED);
    }


    @Test
    @DisplayName("지우면 값만 비우고 스위치와 기록은 남고, 다시 저장하면 새로 저장으로 남는다. 브라우저 줄을 지워도 저장한 줄은 남는다")
    void deleteKeepsSwitchAndHistory() {
        Long owner = user();
        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));
        savedLogins.setEnabled(owner, "naver.com", false);
        savedLogins.delete(owner, "naver.com");
        savedLogins.delete(owner, "naver.com");

        BrowserSavedLogin row = repository.findByUserIdAndSite(owner, "naver.com").orElseThrow();
        assertThat(row.hasValues()).isFalse();
        assertThat(row.usernameSealed()).isNull();
        assertThat(row.contentKeyId()).isNull();
        assertThat(row.enabled()).isFalse();
        assertThat(kinds(row)).containsExactlyInAnyOrder(SavedLoginEvent.SAVED, SavedLoginEvent.DELETED);

        savedLogins.setEnabled(owner, "naver.com", true);
        assertThat(savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD)))
            .isEqualTo(SaveOutcome.SAVED);

        jdbc.update("""
            INSERT INTO user_browser (user_id, status, profile_key, created_at, updated_at, version)
            VALUES (?, 'STOPPED', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 0)
            """, owner, String.format("%064x", owner));
        new TransactionTemplate(transactions).executeWithoutResult(status -> browserPurge.purgeUser(owner));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM user_browser WHERE user_id = ?", Integer.class, owner)).isZero();
        assertThat(repository.findByUserIdAndSite(owner, "naver.com").orElseThrow().hasValues()).isTrue();
    }


    @Test
    @DisplayName("정리는 90일이 지난 항목을 빼고 값도 기록도 없는 켜진 줄을 지우며, 꺼진 줄과 값이 있는 줄은 남긴다")
    void recordsAndSweeps() {
        Long owner = user();
        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));

        Instant old = clock.instant().minus(Duration.ofDays(120));
        String oldHistory = SavedLoginHistory.empty().add(SavedLoginEvent.SAVED, null, old).toJson();
        savedLogins.save(owner, "wanted.jobs", "id.wanted.jobs", credentials(USERNAME, PASSWORD));
        savedLogins.delete(owner, "wanted.jobs");
        savedLogins.save(owner, "kakao.com", "accounts.kakao.com", credentials(USERNAME, PASSWORD));
        savedLogins.setEnabled(owner, "kakao.com", false);
        savedLogins.delete(owner, "kakao.com");
        jdbc.update("UPDATE browser_saved_login SET history = ? WHERE user_id = ? AND site IN ('wanted.jobs', 'kakao.com')",
            oldHistory, owner);

        savedLogins.sweep();

        assertThat(repository.findByUserIdAndSite(owner, "wanted.jobs")).isEmpty();
        BrowserSavedLogin kept = repository.findByUserIdAndSite(owner, "kakao.com").orElseThrow();
        assertThat(kept.enabled()).isFalse();
        assertThat(kept.readHistory().isEmpty()).isTrue();
        assertThat(repository.findByUserIdAndSite(owner, "naver.com")).isPresent();
    }


    @Test
    @DisplayName("다시 로그인은 값이 있고 켜진 READY 줄만 쓰고, 시도와 사용, 확실히 틀린 비밀번호를 기록한다")
    void reloginTargetAndRecords() {
        Long owner = user();
        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));

        assertThat(savedLogins.target(owner, "naver.com")).hasValueSatisfying(target -> {
            assertThat(target.loginHost()).isEqualTo("nid.naver.com");
            assertThat(target.recentAttempts()).isZero();
        });
        LoginCredentials opened = savedLogins.open(owner, "naver.com", 7L, Set.of("username", "password")).orElseThrow();
        assertThat(new String(opened.password(), StandardCharsets.UTF_8)).isEqualTo(PASSWORD);
        assertThat(new String(opened.username(), StandardCharsets.UTF_8)).isEqualTo(USERNAME);

        savedLogins.markAttempt(owner, "naver.com");
        savedLogins.record(owner, "naver.com", SavedLoginEvent.USED, null);
        BrowserSavedLogin used = repository.findByUserIdAndSite(owner, "naver.com").orElseThrow();
        assertThat(used.lastUsedAt()).isNotNull();
        assertThat(savedLogins.target(owner, "naver.com").orElseThrow().recentAttempts()).isEqualTo(1);

        savedLogins.record(owner, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.WRONG_UNSURE);
        assertThat(savedLogins.target(owner, "naver.com")).isPresent();
        savedLogins.record(owner, "naver.com", SavedLoginEvent.FAILED, SavedLoginReason.WRONG_PASSWORD);
        BrowserSavedLogin recheck = repository.findByUserIdAndSite(owner, "naver.com").orElseThrow();
        assertThat(recheck.status()).isEqualTo(SavedLoginStatus.RECHECK);
        assertThat(savedLogins.target(owner, "naver.com")).isEmpty();
        assertThat(kinds(recheck)).contains(SavedLoginEvent.USED, SavedLoginEvent.FAILED);
        assertThat(recheck.history()).doesNotContain(PASSWORD).doesNotContain(USERNAME);

        savedLogins.save(owner, "kakao.com", "accounts.kakao.com", credentials(USERNAME, PASSWORD));
        savedLogins.setEnabled(owner, "kakao.com", false);
        assertThat(savedLogins.target(owner, "kakao.com")).isEmpty();
        // 줄이 없는 사이트의 기록은 줄을 만들지 않는다
        savedLogins.record(owner, "linkedin.com", SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE);
        assertThat(savedLogins.exists(owner, "linkedin.com")).isFalse();
    }


    @Test
    @DisplayName("간편 로그인을 마친 사이트는 줄이 없으면 값 없이 방식만 있는 줄이 생겨 목록에 보이고 다시 로그인에 쓰이며, 기록에 단추 글이 없다")
    void remembersProviderWithoutValues() {
        Long owner = user();

        savedLogins.rememberProvider(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr", KAKAO);

        BrowserSavedLogin row = repository.findByUserIdAndSite(owner, "oliveyoung.co.kr").orElseThrow();
        assertThat(row.hasValues()).isFalse();
        assertThat(row.loginHost()).isEqualTo("www.oliveyoung.co.kr");
        assertThat(row.history()).doesNotContain("카카오");
        assertThat(row.readHistory().days()).singleElement().satisfies(day -> {
            assertThat(day.kind()).isEqualTo(SavedLoginEvent.SAVED);
            assertThat(day.result()).isEqualTo(SavedLoginReason.METHOD);
        });
        assertThat(savedLogins.method(owner, "oliveyoung.co.kr")).contains(KAKAO);
        assertThat(savedLogins.target(owner, "oliveyoung.co.kr")).hasValueSatisfying(target -> {
            assertThat(target.method()).isEqualTo(KAKAO);
            assertThat(target.loginHost()).isEqualTo("www.oliveyoung.co.kr");
        });
        assertThat(savedLogins.anyReady(owner)).isTrue();
        assertThat(savedLogins.open(owner, "oliveyoung.co.kr", null, Set.of("username", "password"))).isEmpty();
        SavedLoginList list = savedLogins.list(owner);
        assertThat(list.items()).singleElement().satisfies(item -> {
            assertThat(item.username()).isEmpty();
            assertThat(item.method()).isEqualTo(KAKAO);
        });
        assertThat(list.deleted()).isEmpty();

        // 같은 단추로 다시 마치면 기록을 더하지 않고, 다른 단추면 바꾼 것으로 남는다
        savedLogins.rememberProvider(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr", KAKAO);
        assertThat(kinds(repository.findByUserIdAndSite(owner, "oliveyoung.co.kr").orElseThrow())).containsExactly(SavedLoginEvent.SAVED);
        savedLogins.rememberProvider(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr", KAKAO.choose(NAVER_LABEL).orElseThrow());
        assertThat(savedLogins.method(owner, "oliveyoung.co.kr").orElseThrow().name()).isEqualTo("네이버");
        assertThat(kinds(repository.findByUserIdAndSite(owner, "oliveyoung.co.kr").orElseThrow()))
            .containsExactlyInAnyOrder(SavedLoginEvent.SAVED, SavedLoginEvent.REPLACED);

        // 정리는 방식만 있는 줄을 지우지 않는다
        jdbc.update("UPDATE browser_saved_login SET history = ? WHERE user_id = ?", SavedLoginHistory.empty().toJson(), owner);
        savedLogins.sweep();
        assertThat(repository.findByUserIdAndSite(owner, "oliveyoung.co.kr")).isPresent();
    }


    @Test
    @DisplayName("비밀번호가 틀려 다시 확인을 기다리던 줄의 값을 지운 뒤 간편 로그인을 마치면 방식으로 다시 로그인에 쓰인다")
    void providerAfterRecheckIsReady() {
        Long owner = user();
        savedLogins.save(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr", credentials(USERNAME, PASSWORD));
        savedLogins.record(owner, "oliveyoung.co.kr", SavedLoginEvent.FAILED, SavedLoginReason.WRONG_PASSWORD);
        savedLogins.delete(owner, "oliveyoung.co.kr");

        savedLogins.rememberProvider(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr", KAKAO);

        assertThat(repository.findByUserIdAndSite(owner, "oliveyoung.co.kr").orElseThrow().status()).isEqualTo(SavedLoginStatus.READY);
        assertThat(savedLogins.target(owner, "oliveyoung.co.kr")).hasValueSatisfying(target -> assertThat(target.method()).isEqualTo(KAKAO));
        assertThat(savedLogins.anyReady(owner)).isTrue();
    }


    @Test
    @DisplayName("스위치를 끈 사이트는 방식을 기록하지 않고 방식을 몰라 선택지가 다시 보이며, 남아 있던 방식은 지우지 않고 목록에 남는다")
    void disabledSiteDoesNotRememberMethod() {
        Long owner = user();
        savedLogins.rememberProvider(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr", KAKAO);
        savedLogins.setEnabled(owner, "oliveyoung.co.kr", false);

        savedLogins.rememberProvider(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr", KAKAO.choose(NAVER_LABEL).orElseThrow());

        BrowserSavedLogin row = repository.findByUserIdAndSite(owner, "oliveyoung.co.kr").orElseThrow();
        assertThat(LoginMethod.parse(row.loginMethod())).contains(KAKAO);
        assertThat(kinds(row)).containsExactly(SavedLoginEvent.SAVED);
        assertThat(savedLogins.method(owner, "oliveyoung.co.kr")).isEmpty();
        assertThat(savedLogins.target(owner, "oliveyoung.co.kr")).isEmpty();
        assertThat(savedLogins.list(owner).items()).singleElement().satisfies(item -> {
            assertThat(item.enabled()).isFalse();
            assertThat(item.method()).isEqualTo(KAKAO);
        });

        // 줄 없이 스위치만 꺼 둔 사이트(지운 줄)도 기록하지 않는다
        savedLogins.save(owner, "musinsa.com", "www.musinsa.com", credentials(USERNAME, PASSWORD));
        savedLogins.setEnabled(owner, "musinsa.com", false);
        savedLogins.delete(owner, "musinsa.com");
        savedLogins.rememberProvider(owner, "musinsa.com", "www.musinsa.com", KAKAO);
        assertThat(repository.findByUserIdAndSite(owner, "musinsa.com").orElseThrow().hasMethod()).isFalse();
        assertThat(savedLogins.method(owner, "musinsa.com")).isEmpty();

        // 스위치를 다시 켜면 남아 있던 방식을 쓴다
        savedLogins.setEnabled(owner, "oliveyoung.co.kr", true);
        assertThat(savedLogins.method(owner, "oliveyoung.co.kr")).contains(KAKAO);

        // 카카오 줄의 스위치는 그 값만 정하고 다른 사이트의 방식을 바꾸지 않는다
        savedLogins.save(owner, "kakao.com", "accounts.kakao.com", credentials(USERNAME, PASSWORD));
        savedLogins.setEnabled(owner, "kakao.com", false);
        assertThat(savedLogins.method(owner, "oliveyoung.co.kr")).contains(KAKAO);
        assertThat(savedLogins.target(owner, "oliveyoung.co.kr")).isPresent();
    }


    @Test
    @DisplayName("방식은 고를 거리 안에서만 바꾸고, 사이트 아이디는 값이 있는 줄에만 받으며, 지우면 방식을 몰라 다음에 선택지가 보인다")
    void changesAndClearsMethod() {
        Long owner = user();
        savedLogins.rememberProvider(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr", KAKAO);

        savedLogins.setMethod(owner, "oliveyoung.co.kr", NAVER_LABEL);
        assertThat(savedLogins.method(owner, "oliveyoung.co.kr").orElseThrow().label()).isEqualTo(NAVER_LABEL);
        assertThatThrownBy(() -> savedLogins.setMethod(owner, "oliveyoung.co.kr", "다른 단추로 로그인"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));
        assertThatThrownBy(() -> savedLogins.setMethod(owner, "oliveyoung.co.kr", "SITE"))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED));

        savedLogins.setMethod(owner, "oliveyoung.co.kr", null);
        BrowserSavedLogin cleared = repository.findByUserIdAndSite(owner, "oliveyoung.co.kr").orElseThrow();
        assertThat(cleared.hasMethod()).isFalse();
        assertThat(savedLogins.method(owner, "oliveyoung.co.kr")).isEmpty();
        assertThat(savedLogins.list(owner).deleted()).extracting(SavedLoginList.Deleted::site).containsExactly("oliveyoung.co.kr");
        assertThat(kinds(cleared)).contains(SavedLoginEvent.DELETED);

        // 자기 아이디로 저장하면 그 사이트의 방식은 사이트 아이디이고, 지우기는 값과 방식을 함께 비운다
        savedLogins.rememberProvider(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr", KAKAO);
        savedLogins.save(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr", credentials(USERNAME, PASSWORD));
        assertThat(savedLogins.method(owner, "oliveyoung.co.kr")).contains(LoginMethod.site());
        assertThat(savedLogins.target(owner, "oliveyoung.co.kr").orElseThrow().method()).isNull();
        savedLogins.delete(owner, "oliveyoung.co.kr");
        BrowserSavedLogin deleted = repository.findByUserIdAndSite(owner, "oliveyoung.co.kr").orElseThrow();
        assertThat(deleted.hasValues()).isFalse();
        assertThat(deleted.hasMethod()).isFalse();
        assertThat(savedLogins.list(owner).items()).isEmpty();

        // 방식만 있는 줄도 지우기 하나로 목록에서 빠진다
        savedLogins.rememberProvider(owner, "musinsa.com", "www.musinsa.com", KAKAO);
        savedLogins.delete(owner, "musinsa.com");
        assertThat(savedLogins.list(owner).deleted()).extracting(SavedLoginList.Deleted::site).contains("musinsa.com");
    }


    private Long user() {
        String email = "saved-login-" + UUID.randomUUID() + "@example.com";
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
        userIds.add(user.id());
        return user.id();
    }


    private static LoginCredentials credentials(String username, String password) {
        return new LoginCredentials(username.getBytes(StandardCharsets.UTF_8), password.getBytes(StandardCharsets.UTF_8));
    }


    /** {@code sealedRow} 의 그 칸 암호문을 {@code placeRow} 자리의 AAD 로 푼다. */
    private Optional<String> open(BrowserSavedLogin sealedRow, BrowserSavedLogin placeRow, String column) {
        String sealed = column.equals("password_sealed") ? sealedRow.passwordSealed() : sealedRow.usernameSealed();
        String aad = "browser_saved_login:" + placeRow.id() + ":column:" + column + ":user:" + placeRow.userId();
        return cipher.openBytes(sealedRow.contentKeyId(), placeRow.userId(), aad, sealed)
            .map(bytes -> new String(bytes, StandardCharsets.UTF_8));
    }


    private static List<SavedLoginEvent> kinds(BrowserSavedLogin row) {
        return row.readHistory().days().stream().map(SavedLoginHistory.Day::kind).toList();
    }


    /** 모든 테이블의 문자열 칸에서 그 글을 품은 칸을 찾는다. */
    private List<String> columnsContaining(String value) {
        List<Map<String, Object>> columns = jdbc.queryForList("""
            SELECT TABLE_NAME, COLUMN_NAME FROM INFORMATION_SCHEMA.COLUMNS
            WHERE TABLE_SCHEMA = SCHEMA()
              AND DATA_TYPE IN ('CHARACTER VARYING', 'CHARACTER', 'CHARACTER LARGE OBJECT', 'JSON')
            """);
        assertThat(columns).isNotEmpty();
        List<String> found = new ArrayList<>();
        for (Map<String, Object> column : columns) {
            String table = (String)column.get("TABLE_NAME");
            String name = (String)column.get("COLUMN_NAME");
            Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM \"" + table + "\" WHERE CAST(\"" + name + "\" AS VARCHAR) LIKE ?",
                Integer.class, "%" + value + "%");
            if (count != null && count > 0) {
                found.add(table + "." + name);
            }
        }
        return found;
    }


    /** KEK 는 있지만 데이터 key 를 풀지 못하는 설치다. 실제 {@code DataKeyService} 처럼 예외를 던진다. */
    @Test
    @DisplayName("값을 풀기 전에 접근 사건이 남고, 그 단계가 쓰는 칸만 풀며, 결과가 같은 사건에 붙는다. 기록에 값과 암호문이 없다")
    void recordsEachAccessBeforeOpening() {
        Long owner = user();
        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));

        LoginCredentials first = savedLogins.open(owner, "naver.com", 11L, Set.of("username")).orElseThrow();
        assertThat(new String(first.username(), StandardCharsets.UTF_8)).isEqualTo(USERNAME);
        assertThat(first.password()).isEmpty();
        LoginCredentials second = savedLogins.open(owner, "naver.com", 11L, Set.of("password")).orElseThrow();
        assertThat(second.username()).isEmpty();
        assertThat(new String(second.password(), StandardCharsets.UTF_8)).isEqualTo(PASSWORD);
        savedLogins.list(owner);

        BrowserSavedLogin row = repository.findByUserIdAndSite(owner, "naver.com").orElseThrow();
        assertThat(row.readHistory().accesses()).satisfiesExactly(
            access -> {
                assertThat(access.purpose()).isEqualTo("relogin");
                assertThat(access.fields()).containsExactly("username");
                assertThat(access.execution()).isEqualTo(11L);
                assertThat(access.result()).isEqualTo("ok");
            },
            access -> assertThat(access.fields()).containsExactly("password"),
            access -> {
                assertThat(access.purpose()).isEqualTo("owner_view");
                assertThat(access.execution()).isNull();
                assertThat(access.result()).isEqualTo("ok");
            });
        assertThat(row.history()).doesNotContain(USERNAME).doesNotContain(PASSWORD)
            .doesNotContain(row.usernameSealed());
    }


    @Test
    @DisplayName("부르는 쪽 트랜잭션이 되돌아가도 접근 사건은 남는다")
    void accessSurvivesCallerRollback() {
        Long owner = user();
        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            savedLogins.open(owner, "naver.com", null, Set.of("username", "password")).orElseThrow().wipe();
            status.setRollbackOnly();
        });

        assertThat(repository.findByUserIdAndSite(owner, "naver.com").orElseThrow().readHistory().accesses()).hasSize(1);
    }


    @Test
    @DisplayName("접근 사건을 남기지 못하면 값을 풀지 않고, 목록의 아이디도 빈 값이다")
    void refusesToOpenWhenAccessCannotBeRecorded() {
        Long owner = user();
        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));
        CountingCipher counting = new CountingCipher(cipher);
        SavedLoginAccessLog failing = new SavedLoginAccessLog(repository, clock, transactions) {
            @Override
            public Optional<String> begin(Long rowId, String purpose, List<String> fields, Long executionId) {
                return Optional.empty();
            }
        };
        SavedLogins refusing = new SavedLogins(
            new SavedLoginProperties(true), counting, repository, siteBlocks, clock, new TransactionTemplate(transactions), failing);

        assertThat(refusing.open(owner, "naver.com", 3L, Set.of("username", "password"))).isEmpty();
        assertThat(refusing.list(owner).items()).extracting(SavedLoginList.Item::username).containsOnly("");
        assertThat(counting.opened).isZero();
    }


    @Test
    @DisplayName("값이 없고 스위치가 켜진 줄이라도 접근 기록이 있으면 정리가 지우지 않는다")
    void sweepKeepsRowsWithAccesses() {
        Long owner = user();
        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));
        savedLogins.delete(owner, "naver.com");
        // 90일이 지나 사건 기록은 모두 빠지고 꺼내기 항목만 남은 줄이다
        SavedLoginHistory.Access access = new SavedLoginHistory.Access(
            "access-1", clock.instant(), "relogin", List.of("username"), null, "ok", clock.instant());
        jdbc.update("UPDATE browser_saved_login SET history = ? WHERE user_id = ?", SavedLoginHistory.empty().access(access).toJson(), owner);

        savedLogins.sweep();

        assertThat(repository.findByUserIdAndSite(owner, "naver.com")).isPresent();
    }


    /** 복호화 횟수를 세는 대역이다. 접근을 남기지 못하면 한 번도 불리지 않아야 한다. */
    private static final class CountingCipher implements BinaryCipher {
        private final BinaryCipher inner;
        private int opened;


        CountingCipher(BinaryCipher inner) {
            this.inner = inner;
        }


        @Override
        public boolean enabled() {
            return inner.enabled();
        }


        @Override
        public Optional<SealedText> sealBytes(Long userId, String aad, byte[] plain) {
            return inner.sealBytes(userId, aad, plain);
        }


        @Override
        public Optional<byte[]> openBytes(Long keyId, Long userId, String aad, String sealed) {
            opened++;
            return inner.openBytes(keyId, userId, aad, sealed);
        }
    }

    private static final class BrokenKeyCipher implements BinaryCipher {

        @Override
        public boolean enabled() {
            return true;
        }


        @Override
        public Optional<SealedText> sealBytes(Long ownerUserId, String aad, byte[] plain) {
            throw new IllegalStateException("data key cannot be unwrapped");
        }


        @Override
        public Optional<byte[]> openBytes(Long keyId, Long ownerUserId, String aad, String sealed) {
            return Optional.empty();
        }
    }

    /** KEK 가 없는 설치의 암호화다. */
    private static final class DisabledCipher implements BinaryCipher {

        @Override
        public boolean enabled() {
            return false;
        }


        @Override
        public Optional<SealedText> sealBytes(Long ownerUserId, String aad, byte[] plain) {
            return Optional.empty();
        }


        @Override
        public Optional<byte[]> openBytes(Long keyId, Long ownerUserId, String aad, String sealed) {
            return Optional.empty();
        }
    }
}

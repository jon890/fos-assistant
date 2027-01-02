package com.bifos.assistant.browser.login;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.UserBrowserPurge;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.login.application.SavedLoginWorkLogs;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList;
import com.bifos.assistant.browser.login.application.dto.ValueFillRequest;
import com.bifos.assistant.browser.login.application.service.SavedValueFills;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.ReloginOrder;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.login.domain.type.ValueFillStatus;
import com.bifos.assistant.browser.login.infra.BrowserSiteCookies;
import com.bifos.assistant.browser.login.infra.repository.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.browser.login.infra.repository.BrowserSavedLoginRepository;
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
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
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
        List.of(new LoginMethod.Option("카카오", "카카오로 로그인"), new LoginMethod.Option("네이버", NAVER_LABEL))).confirmedByUser();

    @Autowired
    SavedLogins savedLogins;

    @Autowired
    SavedLoginWorkLogs workLogs;

    @Autowired
    UserBrowserRepository browsers;

    @Autowired
    BrowserLoginHold loginHold;

    @Autowired
    BrowserSiteCookies cookies;

    @Autowired
    ObjectProvider<UserBrowserService> browserService;

    @Autowired
    BrowserSavedLoginRepository repository;

    @Autowired
    AppUserRepository users;

    @Autowired
    BinaryCipher cipher;

    @Autowired
    Clock clock;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    UserBrowserPurge browserPurge;


    @Test
    @DisplayName("저장한 사이트 이름이 다른 등록 도메인의 하위 주소에 들어 있어도 그 화면으로 로그인 값을 보내지 않는다")
    void refusesAnotherRegisteredDomainBeforeSendingValues() {
        Long owner = user();
        savedLogins.save(owner, "example.com", "login.example.com", credentials(USERNAME, PASSWORD));
        BrowserLoginLink browser = mock(BrowserLoginLink.class);
        var fills = new SavedValueFills(savedLogins, workLogs, null, browser, null, null);
        var screen = new ScreenRead("T1", null, null, "https://login.example.com.example.org/sign-in", "D1");
        var request = new ValueFillRequest(BrowserKeys.browser(owner), "turn:1", 1L, screen,
            List.of(new ValueFillRequest.Field("e1", "password")), null, null, false);

        assertThat(fills.fill(request)).isEqualTo(ValueFillStatus.NO_SAVED_VALUE);
        verifyNoInteractions(browser);
    }


    @Test
    @DisplayName("비서가 값을 넣은 뒤 결과가 오기 전에 사용자가 값을 바꾸면, 앞 값의 성공이나 거절이 새 값의 상태를 바꾸지 않는다")
    void resultOfOldValuesDoesNotTouchNewValues() {
        Long owner = user();
        savedLogins.save(owner, "example.com", "login.example.com", credentials("old-id", "old-pw"), SavedLoginStatus.UNVERIFIED);
        Instant filled = savedLogins.valuesSavedAt(owner, "example.com").orElseThrow();

        savedLogins.save(owner, "example.com", "login.example.com", credentials(USERNAME, PASSWORD), SavedLoginStatus.UNVERIFIED);
        savedLogins.signedIn(owner, "example.com", "turn:1", filled, false);
        assertThat(savedLogins.valueStatus(owner, "example.com")).as("확인하지 않은 새 값").contains(SavedLoginStatus.UNVERIFIED);

        savedLogins.rejected(owner, "example.com", filled, false);
        assertThat(savedLogins.valueStatus(owner, "example.com")).as("거절된 것은 앞 값이다").contains(SavedLoginStatus.UNVERIFIED);

        savedLogins.neededPerson(owner, "example.com");
        assertThat(savedLogins.hint(owner, "example.com", "turn:2").orElseThrow().neededHuman()).as("지난번에 사람 승인이 필요했다").isTrue();
        savedLogins.signedIn(owner, "example.com", "turn:2", filled, true);
        assertThat(savedLogins.hint(owner, "example.com", "turn:3").orElseThrow().neededHuman()).as("사람이 승인해 마쳤으면 남는다").isTrue();
        savedLogins.signedIn(owner, "example.com", "turn:3", filled, false);
        assertThat(savedLogins.hint(owner, "example.com", "turn:4").orElseThrow().neededHuman()).as("사람 없이 마치면 지운다").isFalse();

        assertThat(savedLogins.markUnattended(owner, "example.com")).as("사용자가 없는 실행이 값을 내기 전에 남긴다").isTrue();
        assertThat(savedLogins.markUnattended(owner, "example.com")).as("이미 있으면 값을 내지 않는다").isFalse();
        savedLogins.recordValuesUsed(owner, "example.com");
        assertThat(savedLogins.markUnattended(owner, "example.com")).as("사람이 카드로 마친 로그인에는 인증이 있었을 수 있어 남긴다").isFalse();
        savedLogins.clearUnattended(owner, "example.com");
        assertThat(savedLogins.markUnattended(owner, "example.com")).as("지운 뒤에는 다시 낸다").isTrue();
        assertThat(savedLogins.markUnattended(owner, "none.example")).as("저장한 줄이 없는 사이트").isFalse();

        savedLogins.rejected(owner, "example.com", savedLogins.valuesSavedAt(owner, "example.com").orElseThrow(), true);
        assertThat(savedLogins.hint(owner, "example.com", "turn:5").orElseThrow().neededHuman()).as("틀린 값의 표시는 함께 지운다").isFalse();
        assertThat(savedLogins.valueStatus(owner, "example.com")).as("새 값을 넣었다가 거절되면 다시 확인").contains(SavedLoginStatus.RECHECK);
    }


    @Test
    @DisplayName("비서에게 알리는 저장한 로그인은 값 없이 상태와 남은 횟수, 기억한 간편 로그인만 있고, 스위치를 끈 사이트는 알리지 않는다")
    void hintHasNoValuesAndHidesDisabledSite() {
        Long owner = user();
        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));
        savedLogins.rememberProvider(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr", KAKAO);
        savedLogins.attempt(owner, "naver.com", "turn:1").orElseThrow();

        assertThat(savedLogins.hint(owner, "naver.com", "turn:1")).hasValueSatisfying(hint -> {
            assertThat(hint.status()).isEqualTo(SavedLoginStatus.READY);
            assertThat(hint.attemptsLeft()).isEqualTo(2);
            assertThat(hint.toString()).doesNotContain(USERNAME, PASSWORD);
        });
        assertThat(savedLogins.hint(owner, "oliveyoung.co.kr", "turn:1")).hasValueSatisfying(hint -> {
            assertThat(hint.status()).isNull();
            assertThat(hint.method()).isEqualTo(KAKAO.label());
        });

        savedLogins.setEnabled(owner, "naver.com", false);
        assertThat(savedLogins.hint(owner, "naver.com", "turn:1")).isEmpty();
        assertThat(savedLogins.valueStatus(owner, "naver.com")).isEmpty();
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
    @DisplayName("바로 로그인의 줄 요약은 값 없이 스위치, 쓸 수 있는가, 방식, 시도 수를 주고, 여러 사이트가 함께 쓰는 제공자 줄의 시도가 한 줄에 쌓여 3번째에 쓸 수 없게 된다")
    void rowSummariesShareProviderAttempts() {
        Long owner = user();
        savedLogins.save(owner, "google.com", "accounts.google.com", credentials(USERNAME, PASSWORD));
        savedLogins.rememberProvider(owner, "linkedin.com", "www.linkedin.com", KAKAO);

        Map<String, ReloginOrder.Row> rows = savedLogins.rows(owner, List.of("google.com", "linkedin.com", "kakao.com"));

        assertThat(rows).containsOnlyKeys("google.com", "linkedin.com");
        assertThat(rows.get("google.com").valuesUsable()).isTrue();
        assertThat(rows.get("google.com").method().kind()).isEqualTo(LoginMethod.Kind.SITE);
        assertThat(rows.get("linkedin.com").valuesUsable()).isFalse();
        assertThat(rows.get("linkedin.com").method().label()).isEqualTo("카카오로 로그인");
        assertThat(String.valueOf(rows)).doesNotContain(USERNAME, PASSWORD);

        // LinkedIn 과 다른 사이트가 같은 Google 줄을 꺼내 시도를 센다
        for (int i = 0; i < 3; i++) {
            savedLogins.markAttempt(owner, "google.com");
        }
        ReloginOrder.Row google = savedLogins.rows(owner, List.of("google.com")).get("google.com");
        assertThat(google.recentAttempts()).isEqualTo(3);
        assertThat(google.valuesUsable()).isFalse();
    }


    @Test
    @DisplayName("고른 계정의 시도 예약이 겹쳐도 시간당 세 번째 시도는 한 번만 받는다")
    void concurrentPickedAccountAttemptsRespectLimit() throws Exception {
        Long owner = user();
        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));
        savedLogins.markAttempt(owner, "naver.com");
        savedLogins.markAttempt(owner, "naver.com");
        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> attempt = () -> {
                start.await(5, TimeUnit.SECONDS);
                return savedLogins.markAttemptIfAllowed(owner, "naver.com");
            };
            Future<Boolean> first = pool.submit(attempt);
            Future<Boolean> second = pool.submit(attempt);
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(true, false);
        }
        assertThat(savedLogins.target(owner, "naver.com").orElseThrow().recentAttempts()).isEqualTo(3);
        assertThat(savedLogins.markAttemptIfAllowed(owner, "naver.com")).isFalse();
        assertThat(savedLogins.markAttemptIfAllowed(user(), "naver.com")).isFalse();
    }


    @Test
    @DisplayName("공용 글에 저장한 아이디가 들어 있는지 주인 기준으로 대소문자를 무시하고 확인한다")
    void detectsOnlyTheOwnersAccountInPublicText() {
        Long owner = user();
        Long other = user();
        assertThat(savedLogins.save(owner, "naver.com", "nid.naver.com", credentials("Synthetic-Account", PASSWORD)))
            .isEqualTo(SaveOutcome.SAVED);

        assertThat(savedLogins.containsAccount(owner, "공용 글의 SYNTHETIC-ACCOUNT 확인")).isTrue();
        assertThat(savedLogins.containsAccount(owner, "공용 글의 SYNTHETIC 확인")).isFalse();
        assertThat(savedLogins.containsAccount(other, "공용 글의 SYNTHETIC-ACCOUNT 확인")).isFalse();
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
    @DisplayName("합성 은행의 로그인은 같은 사이트의 공개 호스트에서 저장하고 다른 사이트와 내부 주소에서는 거절하며, 저장 스위치를 끄면 저장하지 않는다")
    void savesOnlyForPublicHostsOfSite() {
        Long owner = user();
        assertThat(savedLogins.save(owner, "bank.example", "login.bank.example", credentials(USERNAME, PASSWORD)))
            .isEqualTo(SaveOutcome.SAVED);
        assertThat(savedLogins.save(owner, "bank.example", "other.example", credentials(USERNAME, PASSWORD)))
            .isEqualTo(SaveOutcome.BLOCKED);
        assertThat(savedLogins.save(owner, "office.internal", "login.office.internal", credentials(USERNAME, PASSWORD)))
            .isEqualTo(SaveOutcome.BLOCKED);

        // 금융 사이트도 저장 스위치를 끄면 값을 바꾸지 않는다
        savedLogins.setEnabled(owner, "bank.example", false);
        assertThat(savedLogins.save(owner, "bank.example", "login.bank.example", credentials(USERNAME, "new-" + PASSWORD)))
            .isEqualTo(SaveOutcome.DISABLED);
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
            new SavedLoginProperties(false, false), cipher, repository, clock, new TransactionTemplate(transactions), workLogs, browsers, loginHold, cookies, browserService, new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class)));
        SavedLogins noKek = new SavedLogins(
            new SavedLoginProperties(true, false), new DisabledCipher(), repository, clock, new TransactionTemplate(transactions), workLogs,
            browsers, loginHold, cookies, browserService, new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class)));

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
            new SavedLoginProperties(true, false), new BrokenKeyCipher(), repository, clock, new TransactionTemplate(transactions), workLogs,
            browsers, loginHold, cookies, browserService, new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class)));
        assertThat(brokenKey.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD)))
            .isEqualTo(SaveOutcome.UNAVAILABLE);
        assertThat(repository.findByUserIdOrderBySiteAsc(owner)).isEmpty();

        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));
        savedLogins.save(owner, "wanted.jobs", "id.wanted.jobs", credentials(USERNAME, PASSWORD));
        SavedLogins noKek = new SavedLogins(
            new SavedLoginProperties(true, false), new DisabledCipher(), repository, clock, new TransactionTemplate(transactions), workLogs,
            browsers, loginHold, cookies, browserService, new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class)));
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
    @DisplayName("정리는 90일이 지난 기록도 남기고 값도 기록도 없는 켜진 줄만 지우며, 꺼진 줄과 값이 있는 줄은 남긴다")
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
        savedLogins.save(owner, "coupang.com", "login.coupang.com", credentials(USERNAME, PASSWORD));
        savedLogins.delete(owner, "coupang.com");
        jdbc.update("UPDATE browser_saved_login SET history = ? WHERE user_id = ? AND site = 'coupang.com'",
            SavedLoginHistory.empty().toJson(), owner);

        savedLogins.sweep();

        assertThat(repository.findByUserIdAndSite(owner, "coupang.com")).isEmpty();
        assertThat(repository.findByUserIdAndSite(owner, "wanted.jobs").orElseThrow().readHistory().days())
            .as("사용 기록은 사용자를 지울 때까지 남는다(스펙 open-agent-tools REQ13)").hasSize(1);
        BrowserSavedLogin kept = repository.findByUserIdAndSite(owner, "kakao.com").orElseThrow();
        assertThat(kept.enabled()).isFalse();
        assertThat(kept.readHistory().days()).hasSize(1);
        assertThat(repository.findByUserIdAndSite(owner, "naver.com")).isPresent();
    }


    @Test
    @DisplayName("목록이 아이디를 풀 때마다 값 없는 작업 기록 한 줄을 남기고, 값이 있는 줄이 없으면 남기지 않는다")
    void listingUsernamesIsLogged() {
        Long owner = user();
        savedLogins.list(owner);
        assertThat(jdbc.queryForList("SELECT id FROM work_log WHERE user_id = ?", owner)).isEmpty();

        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));
        SavedLoginList list = savedLogins.list(owner);

        assertThat(list.items()).extracting(SavedLoginList.Item::username).containsExactly(USERNAME);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT * FROM work_log WHERE user_id = ?", owner);
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().get("kind")).isEqualTo("SECRET");
        assertThat(rows.getFirst().get("summary")).isEqualTo("저장한 로그인 목록에서 아이디를 보였다");
        assertThat(rows.getFirst().get("raw_sealed")).isNull();
        assertThat(rows.getFirst().get("result")).isEqualTo("DONE");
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
        LoginCredentials opened = savedLogins.open(owner, "naver.com", Set.of("username", "password")).orElseThrow();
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
    @DisplayName("확인 안 됨으로 저장한 값은 줄을 새 값으로 바꾸고 다시 로그인과 바로 로그인에 쓰이며, 간편 로그인 방식의 성공으로는 그대로이고 그 값을 넣은 로그인이 끝나야 쓸 수 있음이 되며, 틀린 비밀번호면 다시 확인 필요다")
    void unverifiedIsUsableAndPromotedByUse() {
        Long owner = user();
        savedLogins.save(owner, "coupang.com", "login.coupang.com", credentials(USERNAME, PASSWORD));

        assertThat(savedLogins.save(owner, "coupang.com", "login.coupang.com", credentials(USERNAME, "new-" + PASSWORD), SavedLoginStatus.UNVERIFIED))
            .as("이미 있던 줄은 새 값으로 바꾼다").isEqualTo(SaveOutcome.REPLACED);
        BrowserSavedLogin row = repository.findByUserIdAndSite(owner, "coupang.com").orElseThrow();
        assertThat(row.status()).isEqualTo(SavedLoginStatus.UNVERIFIED);
        assertThat(savedLogins.list(owner).items()).singleElement().satisfies(item -> assertThat(item.status()).isEqualTo(SavedLoginStatus.UNVERIFIED));

        assertThat(savedLogins.target(owner, "coupang.com")).as("DECISION111: 자동 로그인에 쓴다").isPresent();
        assertThat(savedLogins.anyReady(owner)).isTrue();
        assertThat(savedLogins.rows(owner, List.of("coupang.com")).get("coupang.com").valuesUsable()).isTrue();
        LoginCredentials opened = savedLogins.open(owner, "coupang.com", Set.of("username", "password")).orElseThrow();
        assertThat(new String(opened.password(), StandardCharsets.UTF_8)).isEqualTo("new-" + PASSWORD);

        savedLogins.record(owner, "coupang.com", SavedLoginEvent.FAILED, SavedLoginReason.WRONG_UNSURE);
        assertThat(repository.findByUserIdAndSite(owner, "coupang.com").orElseThrow().status()).as("확실하지 않은 실패는 상태를 바꾸지 않는다")
            .isEqualTo(SavedLoginStatus.UNVERIFIED);
        savedLogins.rememberProvider(owner, "coupang.com", "login.coupang.com", KAKAO);
        savedLogins.record(owner, "coupang.com", SavedLoginEvent.USED, null);
        BrowserSavedLogin viaProvider = repository.findByUserIdAndSite(owner, "coupang.com").orElseThrow();
        assertThat(viaProvider.status()).as("간편 로그인 방식으로 끝난 로그인은 저장한 값을 쓰지 않아 확인 안 됨 그대로").isEqualTo(SavedLoginStatus.UNVERIFIED);
        assertThat(viaProvider.lastUsedAt()).isNotNull();
        Instant used = viaProvider.lastUsedAt();
        assertThat(savedLogins.usedSince(owner, "coupang.com", used.minusSeconds(1))).as("간편 로그인으로 끝난 로그인도 그 사이트의 성공이다").isTrue();
        assertThat(savedLogins.usedSince(owner, "coupang.com", used.plusSeconds(60))).isFalse();
        assertThat(savedLogins.usedSince(owner, used.minusSeconds(1))).as("어느 사이트든 마친 로그인이 있다").isTrue();
        assertThat(savedLogins.usedSince(owner, used.plusSeconds(60))).isFalse();
        assertThat(savedLogins.usedSince(owner, "wanted.co.kr", used.minusSeconds(1))).as("저장한 로그인이 없는 사이트").isFalse();
        savedLogins.recordValuesUsed(owner, "coupang.com");
        assertThat(repository.findByUserIdAndSite(owner, "coupang.com").orElseThrow().status()).as("REQ39: 그 값으로 로그인이 되면 쓸 수 있음")
            .isEqualTo(SavedLoginStatus.READY);

        savedLogins.save(owner, "wanted.co.kr", "id.wanted.co.kr", credentials(USERNAME, PASSWORD), SavedLoginStatus.UNVERIFIED);
        savedLogins.record(owner, "wanted.co.kr", SavedLoginEvent.FAILED, SavedLoginReason.WRONG_PASSWORD);
        assertThat(repository.findByUserIdAndSite(owner, "wanted.co.kr").orElseThrow().status()).isEqualTo(SavedLoginStatus.RECHECK);
        assertThat(savedLogins.open(owner, "wanted.co.kr", Set.of("username", "password"))).as("다시 확인 필요는 꺼내지 않는다").isEmpty();
    }


    @Test
    @DisplayName("사이트 거부는 확인 안 됨 줄의 상태를 바꾸지 않고, 사람의 다시 시도는 다시 확인 줄도 연다")
    void siteRejectionAndHumanRetry() {
        Long owner = user();
        savedLogins.save(owner, "coupang.com", "login.coupang.com", credentials(USERNAME, PASSWORD), SavedLoginStatus.UNVERIFIED);

        savedLogins.record(owner, "coupang.com", SavedLoginEvent.FAILED, SavedLoginReason.SITE_REJECTED);
        assertThat(repository.findByUserIdAndSite(owner, "coupang.com").orElseThrow().status()).as("사이트 거부는 상태를 바꾸지 않는다")
            .isEqualTo(SavedLoginStatus.UNVERIFIED);
        savedLogins.record(owner, "coupang.com", SavedLoginEvent.FAILED, SavedLoginReason.WRONG_PASSWORD);
        assertThat(repository.findByUserIdAndSite(owner, "coupang.com").orElseThrow().status()).isEqualTo(SavedLoginStatus.RECHECK);

        assertThat(savedLogins.open(owner, "coupang.com", Set.of("username", "password"))).isEmpty();
        assertThat(savedLogins.target(owner, "coupang.com")).isEmpty();
        assertThat(savedLogins.target(owner, "coupang.com", true)).as("사람의 다시 시도는 다시 확인 줄도 연다").isPresent();
        LoginCredentials opened = savedLogins.open(owner, "coupang.com", Set.of("username", "password"), true).orElseThrow();
        assertThat(new String(opened.password(), StandardCharsets.UTF_8)).isEqualTo(PASSWORD);
    }


    @Test
    @DisplayName("다른 사이트가 간편 로그인으로 쓰거나 그 화면에 단추가 있던 제공자를 알아보고, 스위치를 꺼도 알아보며, 쓰지 않은 사이트와 남의 기록은 제공자가 아니다")
    void knowsProvidersOfOtherSites() {
        Long owner = user();
        savedLogins.save(owner, "naver.com", "nid.naver.com", credentials(USERNAME, PASSWORD));
        savedLogins.rememberProvider(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr", LoginMethod.provider("Google 로 계속", "Google", "google.com",
            List.of(new LoginMethod.Option("Google", "Google 로 계속", "google.com"), new LoginMethod.Option("Apple", "Apple 로 계속", "apple.com"))).confirmedByUser());
        savedLogins.rememberProvider(owner, "coupang.com", "login.coupang.com", LoginMethod.provider("카카오로 로그인", "카카오", List.of()).confirmedByUser());
        savedLogins.setEnabled(owner, "oliveyoung.co.kr", false);

        assertThat(List.of("google.com", "apple.com", "kakao.com")).allMatch(site -> savedLogins.usedAsProvider(owner, site));
        assertThat(List.of("naver.com", "oliveyoung.co.kr", "coupang.com")).noneMatch(site -> savedLogins.usedAsProvider(owner, site));
        assertThat(savedLogins.usedAsProvider(user(), "google.com")).isFalse();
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
        assertThat(savedLogins.open(owner, "oliveyoung.co.kr", Set.of("username"))).isEmpty();
        SavedLoginList list = savedLogins.list(owner);
        assertThat(list.items()).singleElement().satisfies(item -> {
            assertThat(item.username()).isEmpty();
            assertThat(item.method()).isEqualTo(KAKAO.forList());
        });
        assertThat(list.deleted()).isEmpty();

        // 같은 단추로 다시 마치면 기록을 더하지 않고, 다른 단추면 바꾼 것으로 남는다
        savedLogins.rememberProvider(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr", KAKAO);
        assertThat(kinds(repository.findByUserIdAndSite(owner, "oliveyoung.co.kr").orElseThrow())).containsExactly(SavedLoginEvent.SAVED);
        // site 가 없던 옛 기록에 같은 글의 단추로 제공자 등록 도메인을 채워도 기록을 더하지 않는다
        savedLogins.rememberProvider(owner, "oliveyoung.co.kr", "www.oliveyoung.co.kr",
            LoginMethod.provider(KAKAO.label(), KAKAO.name(), "kakao.com", KAKAO.options()));
        assertThat(savedLogins.method(owner, "oliveyoung.co.kr").orElseThrow().providerSite()).isEqualTo("kakao.com");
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
    @DisplayName("옛 제공자 방식은 목록에 남지만 카드의 자동 방식에 쓰이지 않고, 사용자가 고른 뒤에만 쓸 수 있다")
    void legacyProviderRequiresUserChoice() {
        Long owner = user();
        String site = "oliveyoung.co.kr";
        String host = "www.oliveyoung.co.kr";
        LoginMethod legacy = LoginMethod.provider(KAKAO.label(), KAKAO.name(), KAKAO.options());
        savedLogins.rememberProvider(owner, site, host, KAKAO);
        jdbc.update("UPDATE browser_saved_login SET login_method = ? WHERE user_id = ? AND site = ?", legacy.toJson(), owner, site);

        assertThat(savedLogins.method(owner, site)).isEmpty();
        assertThat(savedLogins.anyReady(owner)).isFalse();
        assertThat(savedLogins.list(owner).items()).singleElement().satisfies(item -> assertThat(item.method()).isEqualTo(legacy));
        savedLogins.rememberProvider(owner, site, host, legacy);
        assertThat(savedLogins.method(owner, site)).isEmpty();

        savedLogins.rememberProvider(owner, site, host, legacy.confirmedByUser());
        assertThat(savedLogins.method(owner, site)).contains(KAKAO);
        assertThat(savedLogins.anyReady(owner)).isTrue();
    }


    @Test
    @DisplayName("자동 로그인이 끝나기 전에 사용자가 방식을 바꾸거나 지우면 이전 제공자 기록이 덮어쓰지 않는다")
    void automaticProviderCompletionKeepsNewUserChoice() {
        Long owner = user();
        String site = "oliveyoung.co.kr";
        String host = "www.oliveyoung.co.kr";
        LoginMethod oldAttempt = LoginMethod.provider(KAKAO.label(), KAKAO.name(), "kakao.com", KAKAO.options());
        savedLogins.rememberProvider(owner, site, host, KAKAO);

        savedLogins.setMethod(owner, site, NAVER_LABEL);
        savedLogins.rememberProvider(owner, site, host, oldAttempt);
        assertThat(savedLogins.method(owner, site)).contains(KAKAO.choose(NAVER_LABEL).orElseThrow());

        savedLogins.setMethod(owner, site, null);
        savedLogins.rememberProvider(owner, site, host, oldAttempt);
        assertThat(savedLogins.method(owner, site)).isEmpty();
        assertThat(repository.findByUserIdAndSite(owner, site).orElseThrow().loginMethod()).isNull();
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
            assertThat(item.method()).isEqualTo(KAKAO.forList());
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


    @ParameterizedTest
    @ValueSource(strings = {"none", "values", "method"})
    @DisplayName("값을 받은 뒤 로그인 방식만 기록됐으면 저장값이 바뀐 것이 아니다. 줄이 없던 사이트와 값이 있던 사이트, 방식만 있던 사이트 모두 늦은 저장이 값을 넣고 기록한 방식을 남긴다")
    void lateSaveIgnoresMethodRecord(String before) {
        Long owner = user();
        if ("values".equals(before)) {
            savedLogins.save(owner, "example.com", "login.example.com", credentials("old-id", "old-pw"));
        } else if ("method".equals(before)) {
            savedLogins.rememberProvider(owner, "example.com", "login.example.com", LoginMethod.provider(NAVER_LABEL, "네이버", KAKAO.options()).confirmedByUser());
        }
        Instant received = clock.instant();
        savedLogins.rememberProvider(owner, "example.com", "login.example.com", KAKAO);

        assertThat(savedLogins.changedSince(owner, "example.com", received)).isFalse();
        assertThat(savedLogins.saveUnfinished(owner, "example.com", "login.example.com", credentials(USERNAME, PASSWORD), received))
            .isEqualTo("values".equals(before) ? SaveOutcome.REPLACED : SaveOutcome.SAVED);

        BrowserSavedLogin row = repository.findByUserIdAndSite(owner, "example.com").orElseThrow();
        assertThat(row.status()).isEqualTo(SavedLoginStatus.UNVERIFIED);
        assertThat(open(row, row, "password_sealed")).contains(PASSWORD);
        assertThat(savedLogins.method(owner, "example.com")).hasValueSatisfying(method -> assertThat(method.kind()).isEqualTo(LoginMethod.Kind.PROVIDER));
        assertThat(savedLogins.changedSince(owner, "example.com", received)).isTrue();
    }


    @Test
    @DisplayName("값을 받은 뒤 다른 카드가 저장했거나 사용자가 지웠으면 늦은 저장이 덮지 않고, 그 앞에 저장한 값은 바꾼다")
    void lateSaveKeepsNewerValues() {
        Long owner = user();
        Instant received = clock.instant();
        savedLogins.save(owner, "example.com", "login.example.com", credentials("new-id", "new-pw"));

        assertThat(savedLogins.saveUnfinished(owner, "example.com", "login.example.com", credentials(USERNAME, PASSWORD), received))
            .isEqualTo(SaveOutcome.CHANGED);
        BrowserSavedLogin row = repository.findByUserIdAndSite(owner, "example.com").orElseThrow();
        assertThat(open(row, row, "password_sealed")).contains("new-pw");
        assertThat(row.status()).isEqualTo(SavedLoginStatus.READY);

        assertThat(savedLogins.saveUnfinished(owner, "example.com", "login.example.com", credentials(USERNAME, PASSWORD), clock.instant()))
            .isEqualTo(SaveOutcome.REPLACED);
        Instant beforeDelete = clock.instant();
        savedLogins.delete(owner, "example.com");
        assertThat(savedLogins.saveUnfinished(owner, "example.com", "login.example.com", credentials(USERNAME, PASSWORD), beforeDelete))
            .isEqualTo(SaveOutcome.CHANGED);
        assertThat(repository.findByUserIdAndSite(owner, "example.com").orElseThrow().hasValues()).isFalse();
    }


    @Test
    @DisplayName("늦은 저장과 다른 카드의 저장이 겹치면 어느 쪽이 먼저 끝나든 다른 카드가 저장한 값이 남는다")
    void lateSaveLosesRace() throws Exception {
        Long owner = user();
        savedLogins.save(owner, "example.com", "login.example.com", credentials("old-id", "old-pw"));
        Instant received = clock.instant();
        CyclicBarrier start = new CyclicBarrier(2);
        try (ExecutorService pool = Executors.newFixedThreadPool(2)) {
            Future<SaveOutcome> late = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return savedLogins.saveUnfinished(owner, "example.com", "login.example.com", credentials(USERNAME, PASSWORD), received);
            });
            Future<SaveOutcome> other = pool.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                return savedLogins.save(owner, "example.com", "login.example.com", credentials("new-id", "new-pw"));
            });
            late.get(20, TimeUnit.SECONDS);
            assertThat(other.get(20, TimeUnit.SECONDS)).isEqualTo(SaveOutcome.REPLACED);
        }

        BrowserSavedLogin row = repository.findByUserIdAndSite(owner, "example.com").orElseThrow();
        assertThat(open(row, row, "password_sealed")).contains("new-pw");
    }


    private Long user() {
        String email = "saved-login-" + UUID.randomUUID() + "@example.com";
        AppUser user = users.save(AppUser.of(email, email, 1L, UserRole.MEMBER));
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

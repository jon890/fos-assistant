package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.domain.BrowserRuntime;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.login.infra.BrowserSavedLoginRepository;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사이트마다 저장한 로그인 정보와 그 사용 기록이다(docs/features/browser/in-chat-login/design.md 의 「PR2 저장」, 「PR2 사용 기록」, 「PR2 목록 API」).
 *
 * <p>아이디와 비밀번호는 주인의 데이터 key 로 감싼 암호문만 {@code browser_saved_login} 에 둔다. 암호화를 쓸 수 없으면 줄을 만들지 않고
 * 원문으로 두는 길은 없다(스펙 DECISION6). 값은 글로 만들지 않고 바이트로만 다룬다. 목록 응답의 아이디만 예외다(스펙 DECISION8).
 *
 * <p>줄 갱신은 짧은 트랜잭션에서 새로 읽은 줄로 하고 버전으로 조건을 건다. 버전이 어긋나거나 첫 저장 둘이 유일 키에서 부딪치면 한 번 다시
 * 읽어 한다. 줄은 늘 주인 번호로 고르고, 관리자 경로는 이 서비스를 쓰지 않는다(스펙 DECISION12).
 *
 * <p>사이트의 로그인 방식({@code login_method})도 같은 줄에 둔다(설계 「PR7 로그인 방식 저장」, 스펙 DECISION56, DECISION59). 값 없이 방식만 있는
 * 줄이 있고, 스위치가 꺼진 줄은 방식을 쓰지도 새로 기록하지도 않는다(스펙 DECISION60).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SavedLogins implements BrowserStartupCookies {

    /** 아이디와 비밀번호 한 칸의 바이트 상한이다. 넘으면 저장하지 않는다. */
    static final int MAX_VALUE_BYTES = 512;
    private static final String USERNAME = "username_sealed";
    private static final String PASSWORD = "password_sealed";
    /** 경합에서 다시 해 볼 횟수다. */
    private static final int TRIES = 2;

    private final SavedLoginProperties properties;
    private final BinaryCipher cipher;
    private final BrowserSavedLoginRepository repository;
    private final BrowserSiteBlocks siteBlocks;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final SavedLoginWorkLogs workLogs;
    private final UserBrowserRepository browsers;
    private final BrowserRuntime runtime;
    private final BrowserLoginHold loginHold;
    private final BrowserSiteCookies cookies;
    private final SavedLoginCookieFailure failures;


    /** 저장과 다시 로그인을 할 수 있는가. 설정 값이 켜져 있고 KEK 를 쓸 수 있어야 한다(스펙 DECISION24). */
    public boolean available() {
        return properties.savedLoginEnabled() && cipher.enabled();
    }


    /**
     * 로그인을 마친 값을 묻지 않고 저장하고, 끝나면 넘겨받은 바이트를 지운다. 판정 순서(설정과 key, 막는 사이트, 아이디, 스위치)는 설계의
     * 「PR2 저장」 이 갖는다. 새 비밀번호 화면을 거친 흐름은 부르는 쪽이 부르지 않는다.
     *
     * @param site 로그인 화면의 등록 도메인
     * @param loginHost 로그인 화면의 최상위 호스트. 저장한 값은 이 호스트에만 넣는다
     */
    public SaveOutcome save(Long userId, String site, String loginHost, LoginCredentials credentials) {
        try {
            if (!available()) {
                return SaveOutcome.UNAVAILABLE;
            }
            String siteKey = lower(site);
            String host = lower(loginHost);
            if (!LoginSites.belongs(host, siteKey) || siteBlocks.loginForUser(userId).test(url(host))) {
                return SaveOutcome.BLOCKED;
            }
            if (!fits(credentials.username()) || !fits(credentials.password())) {
                return SaveOutcome.SKIPPED;
            }
            return retrying(() -> transactions.execute(status -> write(userId, siteKey, host, credentials)));
        } catch (IllegalStateException e) {
            // 데이터 key 를 풀거나 만들지 못했다. 트랜잭션이 되돌려져 줄이 생기지 않는다. 메시지에 값은 없다
            log.warn("저장한 로그인을 암호화하지 못해 저장하지 않았다 userId={} reason={}", userId, e.getMessage());
            return SaveOutcome.UNAVAILABLE;
        } finally {
            credentials.wipe();
        }
    }


    /**
     * 다시 로그인에 쓸 수 있는 줄이다. 스위치가 켜져 있고 {@code READY} 이며 값이나 간편 로그인 방식이 있어야 한다(설계 「PR3 꺼내기 전 확인」 의 2,
     * 「PR7 기억한 방식으로 다시 로그인」). 간편 로그인 방식이 있으면 결과에 그 방식이 든다. 값은 풀지 않는다.
     */
    public Optional<SavedLoginTarget> target(Long userId, String site) {
        Instant now = clock.instant();
        return repository.findByUserIdAndSite(userId, lower(site))
            .filter(SavedLogins::ready)
            .map(row -> new SavedLoginTarget(row.loginHost(), row.readHistory().recentAttempts(now), providerMethod(row).orElse(null)));
    }


    /**
     * 그 사이트의 로그인 방식이다. 기록한 방식이 있으면 그것, 없고 자기 아이디 저장값이 있으면 사이트 자체 아이디, 둘 다 없거나 스위치가 꺼졌으면 빈
     * 값이다(설계 「PR7 로그인 방식 저장」 의 판정 순서, 스펙 DECISION60). 틀린 비밀번호로 다시 확인을 기다리는 줄의 값도 든다.
     */
    public Optional<LoginMethod> method(Long userId, String site) {
        return repository.findByUserIdAndSite(userId, lower(site)).filter(BrowserSavedLogin::enabled)
            .flatMap(row -> LoginMethod.parse(row.loginMethod()).or(() -> row.hasValues() ? Optional.of(LoginMethod.site()) : Optional.empty()));
    }


    /** 다시 로그인에 쓸 수 있는 줄이 하나라도 있는가. 없으면 부르는 쪽이 기다리지 않고 바로 카드를 띄운다. */
    public boolean anyReady(Long userId) {
        return available() && repository.findByUserIdOrderBySiteAsc(userId).stream().anyMatch(SavedLogins::ready);
    }


    /**
     * 간편 로그인을 마친 사이트의 방식을 기록한다(설계 「PR7 로그인 방식 저장」 의 언제 기록하나). 줄이 없으면 값 없이 방식만 있는 줄을 만들고, 스위치가
     * 꺼진 줄에는 기록하지 않는다(스펙 DECISION59, DECISION60). 같은 제공자(둘 다 제공자 등록 도메인이 있으면 그것, 아니면 단추 글)면 고를 거리와
     * 제공자 등록 도메인만 바꾸고 기록을 더하지 않는다. 단추 글은 기록에 넣지 않는다.
     *
     * @param loginHost 사이트 로그인 탭의 최상위 호스트. 다시 로그인은 이 호스트의 화면에서만 단추를 누른다
     */
    public void rememberProvider(Long userId, String site, String loginHost, LoginMethod method) {
        String siteKey = lower(site);
        String host = lower(loginHost);
        if (!available() || method.kind() != LoginMethod.Kind.PROVIDER || !LoginSites.belongs(host, siteKey)
            || siteBlocks.loginForUser(userId).test(url(host))) {
            return;
        }
        retrying(() -> transactions.execute(status -> {
            Instant now = clock.instant();
            Optional<BrowserSavedLogin> found = repository.findByUserIdAndSite(userId, siteKey);
            if (found.isPresent() && !found.get().enabled()) {
                return null;
            }
            Optional<LoginMethod> before = found.flatMap(row -> LoginMethod.parse(row.loginMethod()));
            BrowserSavedLogin row = found.orElseGet(() -> repository.save(BrowserSavedLogin.empty(userId, siteKey, host, now)));
            row.rememberMethod(method.toJson(), host);
            if (before.filter(old -> old.kind() == method.kind() && old.sameProvider(method.providerSite(), method.label())).isEmpty()) {
                row.replaceHistory(row.readHistory().add(before.isPresent() ? SavedLoginEvent.REPLACED : SavedLoginEvent.SAVED, SavedLoginReason.METHOD, now));
            }
            return null;
        }));
    }


    /**
     * 목록에서 사이트의 로그인 방식을 바꾸거나 지운다. {@code null} 은 지우기이고, {@code "SITE"} 는 자기 아이디 저장값이 있는 줄에만, 그 밖의 글은 그 줄의
     * 고를 거리에 있는 단추 글만 받는다. 스위치가 꺼진 줄은 지우기만 받는다(설계 「PR7 로그인 방식 저장」 의 목록 API). 기능이 꺼져도 된다.
     *
     * @throws ApiException 줄이 없으면 {@code SAVED_LOGIN_NOT_FOUND}, 받을 수 없는 글이면 {@code VALIDATION_FAILED}
     */
    public void setMethod(Long userId, String site, String choice) {
        Instant now = clock.instant();
        change(userId, site, row -> {
            boolean had = row.hasMethod();
            if (choice == null) {
                if (had) {
                    row.clearMethod();
                    row.replaceHistory(row.readHistory().add(SavedLoginEvent.DELETED, SavedLoginReason.METHOD, now));
                }
                return;
            }
            Optional<LoginMethod> next = !row.enabled() ? Optional.empty()
                : "SITE".equals(choice) ? Optional.of(LoginMethod.site()).filter(ignored -> row.hasValues())
                    : LoginMethod.parse(row.loginMethod()).flatMap(current -> current.choose(choice));
            String json = next.orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "this login method cannot be chosen")).toJson();
            if (!json.equals(row.loginMethod())) {
                row.rememberMethod(json, row.loginHost());
                row.replaceHistory(row.readHistory().add(had ? SavedLoginEvent.REPLACED : SavedLoginEvent.SAVED, SavedLoginReason.METHOD, now));
            }
        });
    }


    /** 그 사이트의 줄이 있는가. 줄이 없는 사이트의 막은 꺼내기는 기록하지 않는다. */
    public boolean exists(Long userId, String site) {
        return repository.findByUserIdAndSite(userId, lower(site)).isPresent();
    }


    /** 다시 로그인 화면에서 필요한 칸만 바이트로 푼다. 풀지 못하면 빈 값이다. 받은 쪽이 넣은 뒤 바로 지운다. */
    public Optional<LoginCredentials> open(Long userId, String site, Set<String> fields) {
        Optional<BrowserSavedLogin> found = repository.findByUserIdAndSite(userId, lower(site))
            .filter(row -> row.hasValues() && row.enabled() && row.status() == SavedLoginStatus.READY);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        BrowserSavedLogin row = found.get();
        Optional<byte[]> username = fields.contains("username")
            ? cipher.openBytes(row.contentKeyId(), userId, aad(row, USERNAME), row.usernameSealed()) : Optional.of(new byte[0]);
        Optional<byte[]> password = fields.contains("password")
            ? cipher.openBytes(row.contentKeyId(), userId, aad(row, PASSWORD), row.passwordSealed()) : Optional.of(new byte[0]);
        if (username.isEmpty() || password.isEmpty()) {
            username.ifPresent(value -> Arrays.fill(value, (byte)0));
            password.ifPresent(value -> Arrays.fill(value, (byte)0));
            return Optional.empty();
        }
        return Optional.of(new LoginCredentials(username.get(), password.get()));
    }


    /** 실제로 운전기를 돌리기 전에 시도 시각을 더한다. 상한 판정이 이것만 센다(설계 DECISION12). 줄이 없으면 하지 않는다. */
    public void markAttempt(Long userId, String site) {
        Instant now = clock.instant();
        edit(userId, site, row -> row.replaceHistory(row.readHistory().attempt(now)));
    }


    /**
     * 다시 로그인의 사건을 기록한다. {@code USED} 면 마지막 사용 시각을, 확실히 틀린 비밀번호({@code wrong_password})면 상태를 {@code RECHECK} 로
     * 바꾼다(설계 「PR3 꺼내기 전 확인」 의 결과 표). 줄이 없으면 하지 않는다.
     */
    public void record(Long userId, String site, SavedLoginEvent kind, SavedLoginReason reason) {
        Instant now = clock.instant();
        edit(userId, site, row -> {
            row.replaceHistory(row.readHistory().add(kind, reason, now));
            if (kind == SavedLoginEvent.USED) {
                row.markUsed(now);
            }
            if (reason == SavedLoginReason.WRONG_PASSWORD) {
                row.markRecheck();
            }
        });
    }


    /**
     * 그 사용자의 「저장한 로그인」 목록이다. 기능이 꺼져도 보인다. 아이디를 풀기 전에 요청마다 작업 기록 한 줄을 남기고, 남기지 못하면 아이디를 빈 글로
     * 보인다(ADR-20261203 / work-log).
     */
    public SavedLoginList list(Long userId) {
        Instant now = clock.instant();
        Predicate<String> blocked = siteBlocks.loginForUser(userId);
        List<BrowserSavedLogin> rows = repository.findByUserIdOrderBySiteAsc(userId);
        boolean showUsernames = rows.stream().anyMatch(BrowserSavedLogin::hasValues) && workLogs.listing(userId);
        List<SavedLoginList.Item> items = rows.stream()
            .filter(row -> row.hasValues() || row.hasMethod())
            .map(row -> new SavedLoginList.Item(
                row.site(),
                LoginSites.name(row.site()),
                row.hasValues() && showUsernames ? username(row) : "",
                row.savedAt(),
                row.lastUsedAt(),
                row.status(),
                blocked.test(url(row.loginHost())),
                row.enabled(),
                history(row, now),
                LoginMethod.parse(row.loginMethod()).orElse(null)))
            .toList();
        List<SavedLoginList.Deleted> deleted = rows.stream()
            .filter(row -> !row.hasValues() && !row.hasMethod())
            .map(row -> new SavedLoginList.Deleted(
                row.site(), LoginSites.name(row.site()), row.enabled(), history(row, now), row.cookieClearPending()))
            .toList();
        return new SavedLoginList(available(), items, deleted);
    }


    /**
     * 사이트의 「저장과 자동 다시 로그인」 스위치를 바꾼다. 기능이 꺼져도 된다.
     *
     * @throws ApiException 그 사용자에게 그 사이트의 줄이 없으면 {@code SAVED_LOGIN_NOT_FOUND}
     */
    public void setEnabled(Long userId, String site, boolean enabled) {
        change(userId, site, row -> row.changeEnabled(enabled));
    }

    /** 사용 중이면 거절하고, 그 밖에는 저장값을 지우고 쿠키 삭제를 예약한다. */
    public void delete(Long userId, String site) {
        loginHold.exclusive(userId, () -> {
            disconnect(userId, site);
            return null;
        });
    }


    private void disconnect(Long userId, String site) {
        Instant now = clock.instant();
        Optional<UserBrowser> browser = browsers.findByUserId(userId);
        BrowserSavedLogin saved = change(userId, site, row -> {
            if (browser.filter(UserBrowser::heldByHuman).isPresent() || loginHold.held(userId, row.site())) {
                throw new ApiException(ErrorCode.BROWSER_LOGIN_BUSY, "지금은 끊을 수 없어요. 잠시 뒤 다시 해 주세요.");
            }
            if (row.hasValues() || row.hasMethod()) {
                row.clearValues();
                row.clearMethod();
                row.replaceHistory(row.readHistory().add(SavedLoginEvent.DELETED, null, now));
                row.changeCookieClearPending(browser.isPresent());
            }
        });
        if (saved.cookieClearPending()) {
            browser.filter(row -> row.status() == UserBrowserStatus.RUNNING).ifPresent(row -> clearRunningCookies(row, saved.site()));
        }
    }


    private void clearRunningCookies(UserBrowser browser, String site) {
        try {
            clearCookies(browser.userId(), runtime.cdpAddress(browser.containerId()).orElseThrow(), site);
        } catch (RuntimeException ex) {
            loginHold.closeRelays(browser.id());
            throw failures.pending(browser.userId(), ex);
        }
    }


    @Override
    public void clearPending(Long userId, URI endpoint) {
        repository.findByUserIdAndCookieClearPendingTrue(userId).forEach(row -> clearCookies(userId, endpoint, row.site()));
    }

    @Override
    public boolean pending(Long userId) {
        return repository.existsByUserIdAndCookieClearPendingTrue(userId);
    }


    private void clearCookies(Long userId, URI endpoint, String site) {
        cookies.clear(endpoint, site);
        change(userId, site, row -> row.changeCookieClearPending(false));
    }


    /**
     * 1시간이 지난 시도 시각을 뺀다. 값도 방식도 없고 스위치가 켜져 있고 기록이 비면 줄을 지운다. 날짜별 기록은 사용자를 지울 때까지 남는다. 브라우저 점검과 같은 간격으로
     * 돈다. 한 줄이 경합으로 실패해도 다음 줄을 본다.
     */
    @Scheduled(
        fixedDelayString = "${assistant.browser.sweep-interval}",
        initialDelayString = "${assistant.browser.sweep-interval}")
    public void sweep() {
        Instant now = clock.instant();
        for (BrowserSavedLogin listed : repository.findAllByOrderByIdAsc()) {
            try {
                transactions.executeWithoutResult(status -> repository.findById(listed.id()).ifPresent(row -> prune(row, now)));
            } catch (OptimisticLockingFailureException e) {
                log.debug("저장한 로그인 기록 정리가 경합으로 다음 점검으로 미뤄졌다 id={}", listed.id());
            }
        }
    }


    private void prune(BrowserSavedLogin row, Instant now) {
        SavedLoginHistory history = row.readHistory();
        SavedLoginHistory pruned = history.pruned(now);
        if (!row.hasValues() && !row.hasMethod() && !row.cookieClearPending() && row.enabled() && pruned.isEmpty()) {
            repository.delete(row);
            return;
        }
        if (!pruned.toJson().equals(history.toJson())) {
            row.replaceHistory(pruned);
        }
    }


    private SaveOutcome write(Long userId, String site, String host, LoginCredentials credentials) {
        Instant now = clock.instant();
        Optional<BrowserSavedLogin> found = repository.findByUserIdAndSite(userId, site);
        if (found.isPresent() && !found.get().enabled()) {
            return SaveOutcome.DISABLED;
        }
        boolean replaced = found.map(BrowserSavedLogin::hasValues).orElse(false);
        BrowserSavedLogin row = found.orElseGet(() -> repository.saveAndFlush(BrowserSavedLogin.empty(userId, site, host, now)));
        SealedText username = seal(row, USERNAME, credentials.username());
        SealedText password = seal(row, PASSWORD, credentials.password());
        if (!Objects.equals(username.keyId(), password.keyId())) {
            throw new IllegalStateException("saved login columns were sealed with different data keys");
        }
        row.storeValues(host, username.content(), password.content(), username.keyId(), now);
        // 자기 아이디로 로그인했으니 그 사이트의 방식은 사이트 자체 아이디다(설계 「PR7 로그인 방식 저장」)
        row.rememberMethod(LoginMethod.site().toJson(), host);
        SavedLoginEvent kind = replaced ? SavedLoginEvent.REPLACED : SavedLoginEvent.SAVED;
        row.replaceHistory(row.readHistory().add(kind, null, now));
        return replaced ? SaveOutcome.REPLACED : SaveOutcome.SAVED;
    }


    /** 다시 로그인에 쓸 수 있는 줄인가. */
    private static boolean ready(BrowserSavedLogin row) {
        return row.enabled() && row.status() == SavedLoginStatus.READY && (row.hasValues() || providerMethod(row).isPresent());
    }


    /** 그 줄에 기록한 간편 로그인 방식이다. */
    private static Optional<LoginMethod> providerMethod(BrowserSavedLogin row) {
        return LoginMethod.parse(row.loginMethod()).filter(method -> method.kind() == LoginMethod.Kind.PROVIDER);
    }


    private SealedText seal(BrowserSavedLogin row, String column, byte[] plain) {
        return cipher.sealBytes(row.userId(), aad(row, column), plain)
            .orElseThrow(() -> new IllegalStateException("data encryption is off"));
    }


    /** 목록에 보일 기록이다. 마지막 사건이 늦은 것부터다. */
    private static List<SavedLoginList.History> history(BrowserSavedLogin row, Instant now) {
        return row.readHistory().pruned(now).days().stream()
            .map(day -> new SavedLoginList.History(
                day.day(), day.kind().name(), day.result() == null ? null : day.result().code(), day.count(), day.lastAt()))
            .toList();
    }


    /** 목록에 보일 아이디다. 풀지 못하면 빈 글이다. */
    private String username(BrowserSavedLogin row) {
        return cipher.openBytes(row.contentKeyId(), row.userId(), aad(row, USERNAME), row.usernameSealed())
            .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
            .orElse("");
    }


    private BrowserSavedLogin change(Long userId, String site, Consumer<BrowserSavedLogin> edit) {
        return retrying(() -> transactions.execute(status -> {
            BrowserSavedLogin row = repository.findByUserIdAndSite(userId, lower(site))
                .orElseThrow(() -> new ApiException(ErrorCode.SAVED_LOGIN_NOT_FOUND, "saved login not found"));
            edit.accept(row);
            return row;
        }));
    }


    /** 줄이 있으면 바꾼다. 없으면 아무것도 하지 않는다. */
    private void edit(Long userId, String site, Consumer<BrowserSavedLogin> work) {
        retrying(() -> transactions.execute(status -> {
            repository.findByUserIdAndSite(userId, lower(site)).ifPresent(work);
            return null;
        }));
    }


    /** 버전이 어긋났거나 첫 저장 둘이 유일 키에서 부딪쳤으면 새로 읽어 한 번 더 한다. */
    private static <T> T retrying(Supplier<T> work) {
        for (int attempt = 1;; attempt++) {
            try {
                return work.get();
            } catch (OptimisticLockingFailureException | DataIntegrityViolationException e) {
                if (attempt >= TRIES) {
                    throw e;
                }
            }
        }
    }


    /** 이 칸의 AAD 다. 줄 번호와 칸, 주인을 담아 다른 줄이나 칸으로 옮긴 암호문은 열리지 않는다. */
    static String aad(BrowserSavedLogin row, String column) {
        return "browser_saved_login:" + row.id() + ":column:" + column + ":user:" + row.userId();
    }


    private static boolean fits(byte[] value) {
        return value.length > 0 && value.length <= MAX_VALUE_BYTES;
    }


    private static String lower(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT).replaceAll("\\.+$", "");
    }


    private static String url(String host) {
        return "https://" + host + "/";
    }
}

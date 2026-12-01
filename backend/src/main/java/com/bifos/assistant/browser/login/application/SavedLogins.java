package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.login.infra.BrowserSavedLoginRepository;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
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
 * 사이트마다 저장한 로그인 정보와 그 사용 기록이다(docs/features/in-chat-login/design.md 의 「PR2 저장」, 「PR2 사용 기록」, 「PR2 목록 API」).
 *
 * <p>아이디와 비밀번호는 주인의 데이터 key 로 감싼 암호문만 {@code browser_saved_login} 에 둔다. 암호화를 쓸 수 없으면 줄을 만들지 않고
 * 원문으로 두는 길은 없다(스펙 DECISION6). 값은 글로 만들지 않고 바이트로만 다룬다. 목록 응답의 아이디만 예외다(스펙 DECISION8).
 *
 * <p>줄 갱신은 짧은 트랜잭션에서 새로 읽은 줄로 하고 버전으로 조건을 건다. 버전이 어긋나거나 첫 저장 둘이 유일 키에서 부딪치면 한 번 다시
 * 읽어 한다. 줄은 늘 주인 번호로 고르고, 관리자 경로는 이 서비스를 쓰지 않는다(스펙 DECISION12).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SavedLogins {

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


    /** 저장과 다시 로그인을 할 수 있는가. 설정 값이 켜져 있고 KEK 를 쓸 수 있어야 한다(스펙 DECISION24). */
    public boolean available() {
        return properties.savedLoginEnabled() && cipher.enabled();
    }


    /**
     * 로그인을 마친 값을 묻지 않고 저장한다. 아래를 모두 지날 때만 쓰고, 끝나면 넘겨받은 바이트를 지운다.
     *
     * <ol>
     * <li>설정 값이 켜져 있고 데이터 key 를 쓸 수 있다. 아니면 {@link SaveOutcome#UNAVAILABLE}</li>
     * <li>로그인 호스트가 사이트 아래이고 로그인을 막는 사이트가 아니다. 아니면 {@link SaveOutcome#BLOCKED}</li>
     * <li>아이디와 비밀번호가 있고 상한 안이다. 아니면 {@link SaveOutcome#SKIPPED}</li>
     * <li>그 사이트의 줄이 없거나 스위치가 켜져 있다. 아니면 {@link SaveOutcome#DISABLED}</li>
     * </ol>
     *
     * <p>새 비밀번호 화면을 거친 흐름은 부르는 쪽이 이 메서드를 부르지 않는다. 같은 사이트의 줄이 있으면 값과 로그인 호스트를 바꾸고 쓸 수 있는
     * 상태로 둔다(스펙 DECISION22).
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
     * 사용 기록에 사건 하나를 더한다. 그 사이트의 줄이 없으면 기록하지 않는다. 꺼낼 값이 없기 때문이다. 다시 로그인과 막은 꺼내기가 부른다.
     *
     * @param result 까닭. 까닭이 없는 사건은 비운다
     */
    public void record(Long userId, String site, SavedLoginEvent kind, SavedLoginReason result) {
        Instant now = clock.instant();
        retrying(() -> transactions.execute(status -> {
            repository.findByUserIdAndSite(userId, lower(site))
                .ifPresent(row -> row.replaceHistory(row.readHistory().add(kind, result, now)));
            return null;
        }));
    }


    /** 그 사용자의 「저장한 로그인」 목록이다. 기능이 꺼져도 보인다. */
    public SavedLoginList list(Long userId) {
        Instant now = clock.instant();
        Predicate<String> blocked = siteBlocks.loginForUser(userId);
        List<BrowserSavedLogin> rows = repository.findByUserIdOrderBySiteAsc(userId);
        List<SavedLoginList.Item> items = rows.stream()
            .filter(BrowserSavedLogin::hasValues)
            .map(row -> new SavedLoginList.Item(
                row.site(),
                LoginSites.name(row.site()),
                username(row),
                row.savedAt(),
                row.lastUsedAt(),
                row.status(),
                blocked.test(url(row.loginHost())),
                row.enabled(),
                row.readHistory().pruned(now).days()))
            .toList();
        List<SavedLoginList.Deleted> deleted = rows.stream()
            .filter(row -> !row.hasValues())
            .map(row -> new SavedLoginList.Deleted(
                row.site(), LoginSites.name(row.site()), row.enabled(), row.readHistory().pruned(now).days()))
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


    /**
     * 사이트의 아이디와 비밀번호를 지운다. 줄과 스위치, 기록은 남고 기록에 지우기가 더해진다. 이미 지운 줄이면 바꾸지 않는다. 기능이 꺼져도 된다.
     *
     * @throws ApiException 그 사용자에게 그 사이트의 줄이 없으면 {@code SAVED_LOGIN_NOT_FOUND}
     */
    public void delete(Long userId, String site) {
        Instant now = clock.instant();
        change(userId, site, row -> {
            if (row.hasValues()) {
                row.clearValues();
                row.replaceHistory(row.readHistory().add(SavedLoginEvent.DELETED, null, now));
            }
        });
    }


    /**
     * 90일이 지난 기록과 1시간이 지난 시도 시각을 뺀다. 값이 없고 스위치가 켜져 있고 기록이 비면 줄을 지운다. 브라우저 점검과 같은 간격으로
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
        if (!row.hasValues() && row.enabled() && pruned.isEmpty()) {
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
        SavedLoginEvent kind = replaced ? SavedLoginEvent.REPLACED : SavedLoginEvent.SAVED;
        row.replaceHistory(row.readHistory().add(kind, null, now));
        return replaced ? SaveOutcome.REPLACED : SaveOutcome.SAVED;
    }


    private SealedText seal(BrowserSavedLogin row, String column, byte[] plain) {
        return cipher.sealBytes(row.userId(), aad(row, column), plain)
            .orElseThrow(() -> new IllegalStateException("data encryption is off"));
    }


    /** 목록에 보일 아이디다. 풀지 못하면 빈 글이다. */
    private String username(BrowserSavedLogin row) {
        return cipher.openBytes(row.contentKeyId(), row.userId(), aad(row, USERNAME), row.usernameSealed())
            .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
            .orElse("");
    }


    private void change(Long userId, String site, Consumer<BrowserSavedLogin> edit) {
        retrying(() -> transactions.execute(status -> {
            BrowserSavedLogin row = repository.findByUserIdAndSite(userId, lower(site))
                .orElseThrow(() -> new ApiException(ErrorCode.SAVED_LOGIN_NOT_FOUND, "saved login not found"));
            edit.accept(row);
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

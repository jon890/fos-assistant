package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.CardLoginRevision;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.application.port.BrowserStartupCookies;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SavedLoginHint;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.ReloginOrder;
import com.bifos.assistant.browser.login.domain.SavedAccountMatcher;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginKind;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.login.infra.BrowserSiteCookies;
import com.bifos.assistant.browser.login.infra.repository.BrowserSavedLoginRepository;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.shared.error.FailureCause;
import java.nio.charset.StandardCharsets;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사이트마다 저장한 로그인 정보와 그 사용 기록이다(docs/features/browser/in-chat-login/design.md 의 「PR2 저장」, 「PR2 사용 기록」, 「PR2 목록 API」).
 *
 * <p>아이디와 비밀번호는 암호문으로 저장한다. 평문은 바이트로 다루고 목록 응답의 아이디만 글로 돌려준다(스펙 DECISION6, DECISION8).
 * 주인 번호로 고른 줄을 짧은 트랜잭션에서 갱신하며, 버전이나 유일 키가 충돌하면 한 번 다시 시도한다(스펙 DECISION12).
 * 브라우저 기동 때도 이 빈을 쓰므로, 중지할 때에만 브라우저 서비스를 찾는다.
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
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final SavedLoginWorkLogs workLogs;
    private final UserBrowserRepository browsers;
    private final BrowserLoginHold loginHold;
    private final BrowserSiteCookies cookies;
    private final ObjectProvider<UserBrowserService> browserService;
    private final LoginSiteDisplays displays;


    /** 저장과 다시 로그인을 할 수 있는가. 설정 값이 켜져 있고 KEK 를 쓸 수 있어야 한다(스펙 DECISION24). */
    public boolean available() {
        return properties.savedLoginEnabled() && cipher.enabled();
    }


    /**
     * 로그인을 마친 값을 쓸 수 있음으로 저장하고 넘겨받은 바이트를 지운다. 새 비밀번호 화면은 부르는 쪽에서 거른다(설계 「PR2 저장」).
     */
    public SaveOutcome save(Long userId, String site, String loginHost, LoginCredentials credentials) {
        return save(userId, site, loginHost, credentials, SavedLoginStatus.READY);
    }


    /**
     * 값을 받은 상태로 저장하고 넘겨받은 바이트를 지운다. 그 값으로 로그인한 적이 없으면 {@code UNVERIFIED} 다(설계 「PR11 확인 안 됨 저장」). 저장
     * 조건(막는 사이트, 스위치, key)은 상태와 상관없이 같다.
     */
    public SaveOutcome save(Long userId, String site, String loginHost, LoginCredentials credentials, SavedLoginStatus status) {
        return save(userId, site, loginHost, credentials, status, null);
    }


    /**
     * 로그인하지 못한 값을 늦게 확인 안 됨으로 저장한다. {@code receivedAt} 뒤에 그 사이트의 저장값이 바뀌었으면 {@code CHANGED} 이고 덮지 않는다. 저장하는
     * 트랜잭션 안에서 비교하므로 동시에 저장한 다른 카드의 값도 덮지 않는다.
     */
    public SaveOutcome saveUnfinished(Long userId, String site, String loginHost, LoginCredentials credentials, Instant receivedAt) {
        return save(userId, site, loginHost, credentials, SavedLoginStatus.UNVERIFIED, receivedAt);
    }


    private SaveOutcome save(Long userId, String site, String loginHost, LoginCredentials credentials, SavedLoginStatus status, Instant receivedAt) {
        return save(userId, site, loginHost, credentials, status, receivedAt, null);
    }


    void beginCard(LoginEntry entry) {
        entry.beginCard(this, clock.instant());
    }


    /** 카드에서 값을 내기 전, 브리핑을 멈춘 줄만 기억한다. */
    Optional<CardLoginRevision> stoppedLogin(Long userId, String site) {
        return repository.findByUserIdAndSite(userId, LoginSites.key(site))
            .filter(row -> row.enabled() && row.hasValues() && neededHuman(row))
            .map(row -> new CardLoginRevision(row.id(), row.version()));
    }


    /** 사용자가 카드에 직접 낸 두 값이 모두 저장값과 같아야 중단 표시를 지운다. */
    SaveOutcome saveCard(Long userId, String site, String host, LoginCredentials credentials, CardLoginRevision revision) {
        boolean same = sameLogin(userId, site, credentials);
        return save(userId, site, host, credentials, SavedLoginStatus.READY, null, new CardResult(revision, same));
    }


    private record CardResult(CardLoginRevision revision, boolean resume) {
    }


    private boolean sameLogin(Long userId, String site, LoginCredentials submitted) {
        try {
            Long logId = workLogs.opening(userId, null, site);
            Optional<LoginCredentials> saved = Optional.empty();
            try {
                saved = open(userId, site, Set.of("username", "password"), true);
                return saved.filter(values -> Arrays.equals(values.username(), submitted.username())
                    && MessageDigest.isEqual(values.password(), submitted.password())).isPresent();
            } finally {
                saved.ifPresent(LoginCredentials::wipe);
                workLogs.finished(logId, saved.isPresent() ? WorkLogResult.DONE : WorkLogResult.FAILED);
            }
        } catch (RuntimeException ex) {
            log.warn("카드 로그인과 저장값을 대조하지 못했다 kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    private SaveOutcome save(Long userId, String site, String loginHost, LoginCredentials credentials, SavedLoginStatus status, Instant receivedAt,
        CardResult card) {
        try {
            if (!available()) {
                return SaveOutcome.UNAVAILABLE;
            }
            String siteKey = LoginSites.key(site);
            String host = LoginSites.key(loginHost);
            if (!LoginSites.belongs(host, siteKey) || BrowserTabControl.nonPublicAddress(url(host))) {
                return SaveOutcome.BLOCKED;
            }
            if (!fits(credentials.username()) || !fits(credentials.password())) {
                return SaveOutcome.SKIPPED;
            }
            return retrying(() -> transactions.execute(tx -> write(userId, siteKey, host, credentials, status, receivedAt, card)));
        } catch (IllegalStateException e) {
            // 데이터 key 를 풀거나 만들지 못했다. 트랜잭션이 되돌려져 줄이 생기지 않는다. 메시지에 값은 없다
            log.warn("저장한 로그인을 암호화하지 못해 저장하지 않았다 userId={} reason={}", userId, e.getMessage());
            return SaveOutcome.UNAVAILABLE;
        } finally {
            credentials.wipe();
        }
    }


    /** 값을 풀지 않고 다시 로그인에 쓸 호스트와 기록을 읽는다(설계 「PR3 꺼내기 전 확인」, 「PR7 기억한 방식으로 다시 로그인」). */
    public Optional<SavedLoginTarget> target(Long userId, String site) {
        return target(userId, site, false);
    }


    /**
     * {@link #target(Long, String)} 와 같다. {@code humanRetry} 면 사람이 카드에서 누른 다시 시도라 다시 확인인 줄도 연다(설계 「PR11 다시 해 보기」).
     */
    public Optional<SavedLoginTarget> target(Long userId, String site, boolean humanRetry) {
        Instant now = clock.instant();
        return repository.findByUserIdAndSite(userId, LoginSites.key(site))
            .filter(row -> humanRetry ? row.enabled() && row.hasValues() : ready(row))
            .map(row -> new SavedLoginTarget(row.loginHost(), row.readHistory().recentAttempts(now), providerMethod(row).orElse(null), row.hasValues()));
    }


    /**
     * {@code since} 뒤에 그 사이트의 저장한 값이 새로 저장, 교체, 삭제됐는가. 값을 풀지 않고 저장 시각과 사이트 기록의 날마다 마지막 시각만 본다.
     * 평가가 저장한 로그인의 변화를 판정할 때 쓴다. 쓰기만 하고 바뀌지 않은 사용 기록과 로그인 방식만 바뀐 기록은 세지 않는다.
     */
    public boolean changedSince(Long userId, String site, Instant since) {
        return repository.findByUserIdAndSite(userId, LoginSites.key(site))
            .filter(row -> valuesChanged(row, since)).isPresent();
    }


    /** 값이 없는 줄의 저장 시각은 방식만 기록하며 줄을 만든 때라 세지 않는다. */
    private static boolean valuesChanged(BrowserSavedLogin row, Instant since) {
        return row.hasValues() && row.savedAt().isAfter(since) || changes(row, since).anyMatch(day -> day.result() != SavedLoginReason.METHOD);
    }


    /** {@code since} 뒤에 그 줄의 값이나 방식이 바뀐 기록이다. */
    private static Stream<SavedLoginHistory.Day> changes(BrowserSavedLogin row, Instant since) {
        return row.readHistory().days().stream().filter(day -> CHANGES.contains(day.kind()) && day.lastAt().isAfter(since));
    }


    /** {@code since} 뒤에 그 사이트의 저장한 로그인으로 로그인을 마쳤는가. 값을 풀지 않고 사이트 기록의 마지막 시각만 본다. */
    public boolean usedSince(Long userId, String site, Instant since) {
        return repository.findByUserIdAndSite(userId, LoginSites.key(site)).stream().anyMatch(row -> usedSince(row, since));
    }


    /** {@code since} 뒤에 어느 사이트든 저장한 로그인으로 로그인을 마쳤는가. */
    public boolean usedSince(Long userId, Instant since) {
        return repository.findByUserIdOrderBySiteAsc(userId).stream().anyMatch(row -> usedSince(row, since));
    }


    private static boolean usedSince(BrowserSavedLogin row, Instant since) {
        return row.readHistory().days().stream().anyMatch(day -> day.kind() == SavedLoginEvent.USED && day.lastAt().isAfter(since));
    }


    /** 저장한 값이나 방식이 바뀐 사건이다. 사용과 실패는 바꾸지 않는다. */
    private static final Set<SavedLoginEvent> CHANGES = Set.of(SavedLoginEvent.SAVED, SavedLoginEvent.REPLACED, SavedLoginEvent.DELETED);


    /** 스위치가 켜진 사이트의 로그인 방식이다. 사용자가 골랐는지 모르는 제공자는 카드에서 다시 고르게 한다(스펙 DECISION78). */
    public Optional<LoginMethod> method(Long userId, String site) {
        return repository.findByUserIdAndSite(userId, LoginSites.key(site)).filter(BrowserSavedLogin::enabled)
            .flatMap(row -> LoginMethod.parse(row.loginMethod()).or(() -> row.hasValues() ? Optional.of(LoginMethod.site()) : Optional.empty()))
            .filter(method -> method.kind() == LoginMethod.Kind.SITE || method.userSelected());
    }


    /**
     * 그 사이트가 이 사용자의 다른 사이트에 로그인하는 제공자인가. 저장한 줄이 기억한 간편 로그인 방식과, 그때 화면에 있던 간편 로그인 단추의 제공자로 정한다. 스위치를
     * 끈 줄도 본다. 도메인 없이 저장된 옛 기록은 이름표({@link LoginSites#siteOfName})로 찾는다.
     */
    public boolean usedAsProvider(Long userId, String site) {
        String wanted = LoginSites.key(site);
        return repository.findByUserIdOrderBySiteAsc(userId).stream().filter(row -> !row.site().equals(wanted))
            .flatMap(row -> LoginMethod.parse(row.loginMethod()).stream())
            .flatMap(method -> Stream.concat(Stream.of(new LoginMethod.Option(method.name(), method.label(), method.providerSite())), method.options().stream()))
            .map(option -> option.site() != null ? option.site() : LoginSites.siteOfName(option.name()).orElse(null))
            .anyMatch(provider -> provider != null && LoginSites.key(provider).equals(wanted));
    }


    /** 바로 로그인의 방식 차례에 쓸 줄 요약이다. 값을 풀지 않고, 줄이 없는 사이트는 빠진다(설계 「PR9 저장한 방식으로 바로 로그인」). */
    public Map<String, ReloginOrder.Row> rows(Long userId, Collection<String> sites) {
        Instant now = clock.instant();
        return sites.stream().map(LoginSites::key).distinct().flatMap(site -> repository.findByUserIdAndSite(userId, site).stream())
            .collect(Collectors.toMap(BrowserSavedLogin::site, row -> new ReloginOrder.Row(row.enabled(),
                ready(row) && row.hasValues() && row.readHistory().recentAttempts(now) < BrowserRelogin.MAX_ATTEMPTS,
                LoginMethod.parse(row.loginMethod()).orElse(row.hasValues() ? LoginMethod.site() : null),
                row.readHistory().recentAttempts(now))));
    }


    /** 그 사이트의 값을 저장할 수 있는 상태인가. 저장을 쓸 수 없거나 사용자가 그 사이트의 스위치를 껐으면 거짓이다. */
    public boolean savesFor(Long userId, String site) {
        return available() && repository.findByUserIdAndSite(userId, LoginSites.key(site)).map(BrowserSavedLogin::enabled).orElse(true);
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
        String siteKey = LoginSites.key(site);
        String host = LoginSites.key(loginHost);
        if (!available() || method.kind() != LoginMethod.Kind.PROVIDER || !LoginSites.belongs(host, siteKey)
            || BrowserTabControl.nonPublicAddress(url(host))) {
            return;
        }
        retrying(() -> transactions.execute(status -> {
            Instant now = clock.instant();
            Optional<BrowserSavedLogin> found = repository.findByUserIdAndSite(userId, siteKey);
            if (found.isPresent() && !found.get().enabled()) {
                return null;
            }
            Optional<LoginMethod> before = found.flatMap(row -> LoginMethod.parse(row.loginMethod()));
            boolean confirmed = before.filter(old -> old.kind() == method.kind() && old.userSelected()
                && old.sameProvider(method.providerSite(), method.label())).isPresent();
            if (!method.userSelected() && !confirmed) {
                // 자동 로그인 도중 사용자가 방식 기록을 지우거나 바꿨으면 그 선택을 덮지 않는다
                return null;
            }
            BrowserSavedLogin row = found.orElseGet(() -> repository.save(BrowserSavedLogin.empty(userId, siteKey, host, now)));
            row.rememberMethod(method.confirmedByUser().keepingAccountOf(before).toJson(), host);
            if (!confirmed) {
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
        change(userId, SavedLoginKind.LOGIN, site, row -> {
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


    /** 그 사이트에 값이나 로그인 방식이 있는 로그인 줄이 있는가. 「저장한 로그인」 목록에 보이는 줄이다. 값을 풀지 않는다. */
    public boolean listed(Long userId, String site) {
        return repository.findByUserIdAndSite(userId, LoginSites.key(site)).filter(row -> row.hasValues() || row.hasMethod()).isPresent();
    }


    /** 그 사이트의 줄이 있는가. 줄이 없는 사이트의 막은 꺼내기는 기록하지 않는다. */
    public boolean exists(Long userId, String site) {
        return repository.findByUserIdAndSite(userId, LoginSites.key(site)).isPresent();
    }


    /** 다시 로그인 화면에서 필요한 칸만 바이트로 푼다. 풀지 못하면 빈 값이다. 받은 쪽이 넣은 뒤 바로 지운다. */
    public Optional<LoginCredentials> open(Long userId, String site, Set<String> fields) {
        return open(userId, site, fields, false);
    }


    /**
     * {@link #open(Long, String, Set)} 와 같다. {@code humanRetry} 면 사람이 카드에서 누른 다시 시도라 다시 확인인 줄도 연다(설계 「PR11 다시 해 보기」).
     */
    public Optional<LoginCredentials> open(Long userId, String site, Set<String> fields, boolean humanRetry) {
        Optional<BrowserSavedLogin> found = repository.findByUserIdAndSite(userId, LoginSites.key(site))
            .filter(row -> row.hasValues() && row.enabled() && (humanRetry || row.status().usable()));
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


    /** 그 일이 그 사이트에 저장한 비밀번호를 더 넣어도 되는가. 세지는 않는다. */
    public boolean allows(Long userId, String site, String work) {
        return repository.findByUserIdAndSite(userId, LoginSites.key(site)).filter(row -> row.readHistory().allows(work, clock.instant())).isPresent();
    }


    /**
     * 그 일이 저장한 비밀번호를 넣기 직전에 시도를 센다. 요청 둘이 겹쳐도 상한을 넘지 않게 확인과 기록을 한 트랜잭션에서 한다.
     *
     * @return 되돌릴 때 쓰는 시도의 시각. 상한을 넘었거나 줄이 없으면 비어 있다
     */
    public Optional<Instant> attempt(Long userId, String site, String work) {
        Instant now = clock.instant();
        return retrying(() -> transactions.execute(status -> repository.findByUserIdAndSite(userId, LoginSites.key(site))
            .filter(row -> row.readHistory().allows(work, now))
            .map(row -> {
                row.replaceHistory(row.readHistory().attemptOf(work, now));
                return now;
            })));
    }


    /** 값을 넣지 않고 끝난 시도를 되돌린다. */
    public void undoAttempt(Long userId, String site, String work, Instant at) {
        edit(userId, site, row -> row.replaceHistory(row.readHistory().withoutAttempt(work, at)));
    }


    /**
     * 그 일이 넣은 값으로 로그인을 마쳤다. 사용을 적고, 그 일에서는 한 번만 더 넣게 한다. 넣은 뒤 사용자가 값을 바꿨으면 새 값은 확인됨으로 바꾸지 않는다.
     *
     * @param savedAt 넣은 값을 저장한 때({@link #valuesSavedAt})
     * @param withPerson 비밀번호를 넣은 뒤 사람이 할 단계가 있었는가. 없었으면 {@link #neededPerson} 이 남긴 표시를 지운다
     */
    public void signedIn(Long userId, String site, String work, Instant savedAt, boolean withPerson) {
        Instant now = clock.instant();
        edit(userId, site, row -> {
            row.replaceHistory(row.readHistory().add(SavedLoginEvent.USED, null, now).signedIn(work).needsPerson(withPerson));
            row.markUsed(now);
            if (row.savedAt().equals(savedAt)) {
                row.confirmValues();
            }
        });
    }


    /** 저장한 비밀번호를 넣은 뒤에도 사람이 할 단계가 나왔다. 다음 로그인 화면을 읽을 때 비서에게 알린다. */
    public void neededPerson(Long userId, String site) {
        edit(userId, site, row -> row.replaceHistory(row.readHistory().needsPerson(true)));
    }


    /**
     * 사용자가 없는 실행이 값을 내기 직전에, 사람이 필요했다는 표시를 먼저 남긴다. 결과를 듣지 못해도 다음 실행이 같은 값을 다시 내지 않는다. 확인과 기록을 한 트랜잭션에서 한다.
     *
     * @return 이번에 남겼는가. 이미 사람이 필요한 사이트이거나 줄이 없으면 거짓이고, 값을 내지 않는다
     */
    public boolean markUnattended(Long userId, String site) {
        return Boolean.TRUE.equals(retrying(() -> transactions.execute(status -> repository.findByUserIdAndSite(userId, LoginSites.key(site))
            .filter(row -> !neededHuman(row))
            .map(row -> {
                row.replaceHistory(row.readHistory().needsPerson(true));
                return true;
            }).orElse(false))));
    }


    /** 값을 내지 않았거나 사람 없이 로그인을 마쳤다. {@link #markUnattended} 가 남긴 표시를 지운다. */
    public void clearUnattended(Long userId, String site) {
        edit(userId, site, row -> row.replaceHistory(row.readHistory().needsPerson(false)));
    }


    private static boolean neededHuman(BrowserSavedLogin row) {
        return row.readHistory().needsPerson() || row.readHistory().lastNeededHuman();
    }


    /**
     * 사이트가 넣은 값을 받지 않았다. 사람이 다시 로그인할 때까지 그 값을 쓰지 않는다. 넣은 뒤 사용자가 값을 바꿨으면 새 값은 그대로 쓴다.
     *
     * @param clearMark {@link #markUnattended} 가 남긴 표시도 지운다. 틀린 값이 다시 나가지 않게 값의 상태와 한 번에 저장한다
     */
    public void rejected(Long userId, String site, Instant savedAt, boolean clearMark) {
        Instant now = clock.instant();
        edit(userId, site, row -> {
            SavedLoginHistory history = row.readHistory().add(SavedLoginEvent.FAILED, SavedLoginReason.WRONG_PASSWORD, now);
            row.replaceHistory(clearMark ? history.needsPerson(false) : history);
            if (row.savedAt().equals(savedAt)) {
                row.markRecheck();
            }
        });
    }


    /** 지금 값을 저장한 때다. 꺼내기 전에 읽어 두면 그 뒤에 값이 바뀌었는지 알 수 있다. */
    public Optional<Instant> valuesSavedAt(Long userId, String site) {
        return repository.findByUserIdAndSite(userId, LoginSites.key(site)).filter(BrowserSavedLogin::hasValues).map(BrowserSavedLogin::savedAt);
    }


    /** 화면 읽기에 붙일 그 사이트의 저장한 로그인이다. 쓸 값도 기억한 간편 로그인도 없으면 비어 있다. 값과 아이디는 없다. */
    public Optional<SavedLoginHint> hint(Long userId, String site, String work) {
        return !available() ? Optional.empty() : repository.findByUserIdAndSite(userId, LoginSites.key(site)).filter(BrowserSavedLogin::enabled)
            .map(row -> new SavedLoginHint(row.hasValues() ? row.status() : null,
                row.hasValues() && work != null ? row.readHistory().attemptsLeft(work, clock.instant()) : 0,
                neededHuman(row), providerMethod(row).map(LoginMethod::label).orElse(null)))
            .filter(hint -> hint.status() != null || hint.method() != null);
    }


    /** 그 사이트에 저장한 값의 상태다. 값이 없거나 사용자가 스위치를 껐으면 비어 있다. */
    public Optional<SavedLoginStatus> valueStatus(Long userId, String site) {
        return !available() ? Optional.empty() : repository.findByUserIdAndSite(userId, LoginSites.key(site))
            .filter(row -> row.hasValues() && row.enabled()).map(BrowserSavedLogin::status);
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
     * 저장한 아이디와 비밀번호를 넣고 제출해 다시 로그인이 끝났다. {@code USED} 를 기록하고, 그 값으로 로그인이 됐으니 확인 안 됨을 쓸 수 있음으로
     * 바꾼다(설계 「PR11 확인 안 됨 저장」). 간편 로그인 방식으로 끝난 로그인은 값을 쓰지 않았으므로 {@link #record} 를 쓴다. 줄이 없으면 하지 않는다.
     */
    public void recordValuesUsed(Long userId, String site) {
        recordValuesUsed(userId, site, null);
    }


    private static boolean unchanged(BrowserSavedLogin row, CardLoginRevision revision) {
        return row.id().equals(revision.id()) && row.version().equals(revision.version());
    }


    void recordValuesUsed(Long userId, String site, CardLoginRevision revision) {
        Instant now = clock.instant();
        edit(userId, site, row -> {
            if (revision != null && !unchanged(row, revision)) {
                return;
            }
            row.replaceHistory(row.readHistory().add(SavedLoginEvent.USED, null, now).needsPerson(revision == null && neededHuman(row)));
            row.markUsed(now);
            row.confirmValues();
        });
    }


    /**
     * 그 사용자의 「저장한 로그인」 목록이다. 기능이 꺼져도 보인다. 아이디를 풀기 전에 요청마다 작업 기록 한 줄을 남기고, 남기지 못하면 아이디를 빈 글로
     * 보인다(ADR-20261203 / work-log).
     */
    public SavedLoginList list(Long userId) {
        Instant now = clock.instant();
        List<BrowserSavedLogin> rows = repository.findByUserIdOrderBySiteAsc(userId);
        boolean showUsernames = rows.stream().anyMatch(BrowserSavedLogin::hasValues) && workLogs.listing(userId);
        List<SavedLoginList.Item> items = rows.stream()
            .filter(row -> row.hasValues() || row.hasMethod())
            .map(row -> new SavedLoginList.Item(
                row.site(),
                displays.name(row.site(), row.loginHost()),
                row.hasValues() && showUsernames ? username(row) : "",
                row.savedAt(),
                row.lastUsedAt(),
                row.status(),
                row.enabled(),
                SavedLoginList.History.of(row.readHistory(), now),
                LoginMethod.parse(row.loginMethod()).map(LoginMethod::forList).orElse(null)))
            .toList();
        List<SavedLoginList.Deleted> deleted = rows.stream()
            .filter(row -> !row.hasValues() && !row.hasMethod())
            .map(row -> new SavedLoginList.Deleted(
                row.site(), displays.name(row.site(), row.loginHost()), row.enabled(), SavedLoginList.History.of(row.readHistory(), now), row.cookieClearPending()))
            .toList();
        return new SavedLoginList(available(), items, deleted);
    }


    /** 공용 글에 저장한 계정이 들어가는지 확인한다. 일치 여부만 호출자에게 돌려준다. */
    public boolean containsAccount(Long userId, String text) {
        try (SavedAccountMatcher matcher = new SavedAccountMatcher(text)) {
            return repository.findByUserIdOrderBySiteAsc(userId).stream().filter(BrowserSavedLogin::hasValues)
                .anyMatch(row -> cipher.openBytes(row.contentKeyId(), row.userId(), aad(row, USERNAME), row.usernameSealed())
                    .map(matcher::containsAndWipe).orElse(true));
        }
    }


    /** 사이트의 로그인 줄의 「저장과 자동 다시 로그인」 스위치를 바꾼다. 기능이 꺼져도 된다. */
    public void setEnabled(Long userId, String site, boolean enabled) {
        change(userId, SavedLoginKind.LOGIN, site, row -> row.changeEnabled(enabled));
    }


    /** 해당 사이트에 로그인 중이면 거절한다. 그 밖에는 저장값을 지우고 쿠키 삭제를 예약한다. */
    public void delete(Long userId, String site) {
        loginHold.exclusive(userId, () -> {
            disconnect(userId, site);
            return null;
        });
    }


    private void disconnect(Long userId, String site) {
        Instant now = clock.instant();
        List<UserBrowser> owned = browsers.findByUserIdOrderBySeatNoAsc(userId);
        BrowserSavedLogin saved = change(userId, SavedLoginKind.LOGIN, site, row -> {
            if (loginHold.held(userId, row.site())) {
                throw new ApiException(ErrorCode.BROWSER_LOGIN_BUSY, "지금은 끊을 수 없어요. 잠시 뒤 다시 해 주세요.");
            }
            row.disconnect(now, !owned.isEmpty());
        });
        if (saved.cookieClearPending()) {
            List<UserBrowser> running = owned.stream().filter(row -> row.status() == UserBrowserStatus.RUNNING).toList();
            if (!running.isEmpty()) {
                running.forEach(row -> clearRunningCookies(row, saved));
                markCookiesCleared(saved);
            }
        }
    }


    private void clearRunningCookies(UserBrowser browser, BrowserSavedLogin saved) {
        Long userId = browser.userId();
        try {
            cookies.clearRunning(browser, saved.site());
        } catch (RuntimeException ex) {
            loginHold.closeRelays(browser.id());
            try {
                browserService.getObject().stopById(browser.id());
            } catch (RuntimeException stopFailure) {
                log.warn("쿠키 삭제를 기다리는 브라우저를 끄지 못했다 userId={} cause={}", userId, FailureCause.trace(stopFailure));
            }
            log.warn("저장한 로그인 쿠키 삭제가 대기 중이다 userId={} cause={}", userId, FailureCause.trace(ex));
            throw new ApiException(ErrorCode.INTERNAL_ERROR, "쿠키를 지금 지우지 못했어요. 잠시 뒤 다시 해 주세요.");
        }
    }


    @Override
    public void clearPending(Long userId, Target target) {
        for (BrowserSavedLogin row : repository.findByUserIdAndCookieClearPendingTrue(userId)) {
            cookies.clear(target, row.site());
            markCookiesCleared(row);
        }
    }


    @Override
    public boolean pending(Long userId) {
        return repository.existsByUserIdAndCookieClearPendingTrue(userId);
    }


    private void markCookiesCleared(BrowserSavedLogin saved) {
        change(saved.userId(), saved.kind(), saved.site(), row -> row.changeCookieClearPending(false));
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


    private SaveOutcome write(Long userId, String site, String host, LoginCredentials credentials, SavedLoginStatus status, Instant receivedAt, CardResult card) {
        Instant now = clock.instant();
        Optional<BrowserSavedLogin> found = repository.findByUserIdAndSite(userId, site);
        if (found.isPresent() && !found.get().enabled()) {
            return SaveOutcome.DISABLED;
        }
        if (receivedAt != null && found.filter(row -> valuesChanged(row, receivedAt)).isPresent()) {
            return SaveOutcome.CHANGED;
        }
        if (card != null && found.filter(row -> unchanged(row, card.revision())).isEmpty()) {
            return SaveOutcome.CHANGED;
        }
        boolean replaced = found.map(BrowserSavedLogin::hasValues).orElse(false);
        BrowserSavedLogin row = found.orElseGet(() -> repository.saveAndFlush(BrowserSavedLogin.empty(userId, site, host, now)));
        SealedText username = seal(row, USERNAME, credentials.username());
        SealedText password = seal(row, PASSWORD, credentials.password());
        if (!Objects.equals(username.keyId(), password.keyId())) {
            throw new IllegalStateException("saved login columns were sealed with different data keys");
        }
        row.storeValues(host, username.content(), password.content(), username.keyId(), status, now);
        // 자기 아이디로 로그인했으니 그 사이트의 방식은 사이트 자체 아이디다(설계 「PR7 로그인 방식 저장」). 그 값으로 로그인한 적이 없으면 방식을 바꾸지 않는다
        if (status != SavedLoginStatus.UNVERIFIED) {
            row.rememberMethod(LoginMethod.site().toJson(), host);
        }
        SavedLoginEvent kind = replaced ? SavedLoginEvent.REPLACED : SavedLoginEvent.SAVED;
        SavedLoginHistory history = row.readHistory().add(kind, null, now);
        row.replaceHistory(history.needsPerson(neededHuman(row) && (card == null || !card.resume())));
        return replaced ? SaveOutcome.REPLACED : SaveOutcome.SAVED;
    }


    private static boolean ready(BrowserSavedLogin row) {
        return row.enabled() && row.status().usable() && (row.hasValues() || providerMethod(row).isPresent());
    }


    /** 그 줄에 기록한 간편 로그인 방식이다. */
    private static Optional<LoginMethod> providerMethod(BrowserSavedLogin row) {
        return LoginMethod.parse(row.loginMethod()).filter(method -> method.kind() == LoginMethod.Kind.PROVIDER && method.userSelected());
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


    private BrowserSavedLogin change(Long userId, SavedLoginKind kind, String site, Consumer<BrowserSavedLogin> edit) {
        return retrying(() -> transactions.execute(status -> {
            BrowserSavedLogin row = repository.findByUserIdAndKindAndSite(userId, kind, LoginSites.key(site))
                .orElseThrow(() -> new ApiException(ErrorCode.SAVED_LOGIN_NOT_FOUND, "saved login not found"));
            edit.accept(row);
            return row;
        }));
    }


    /** 줄이 있으면 바꾼다. 없으면 아무것도 하지 않는다. */
    private void edit(Long userId, String site, Consumer<BrowserSavedLogin> work) {
        retrying(() -> transactions.execute(status -> {
            repository.findByUserIdAndSite(userId, LoginSites.key(site)).ifPresent(work);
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
    public static String aad(BrowserSavedLogin row, String column) {
        return "browser_saved_login:" + row.id() + ":column:" + column + ":user:" + row.userId();
    }


    private static boolean fits(byte[] value) {
        return value.length > 0 && value.length <= MAX_VALUE_BYTES;
    }


    private static String url(String host) {
        return "https://" + host + "/";
    }
}

package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityOpened;
import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityTarget;

import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.application.SavedLoginWorkLogs;
import com.bifos.assistant.browser.login.application.SavedLogins;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SavedLoginList;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginKind;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.login.infra.BrowserSavedLoginRepository;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사이트마다 저장한 간편인증 본인 정보다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 본인 정보 저장」).
 *
 * <p>{@code browser_saved_login} 의 {@link SavedLoginKind#SIMPLE_AUTH} 줄 하나에 받은 칸과 고른 인증 앱 이름의 JSON 을 암호문으로 둔다. 원문은 데이터베이스에 쓰지
 * 않고, 평문은 바이트로만 다룬다. 목록 응답에는 이름, 휴대폰 뒤 네 자리, 앱 이름만 풀고 주민등록번호 뒷자리, 생년월일, 성별 숫자는 어느 응답에도 내지 않는다.
 * 스위치, 끊기, 기록 정리는 저장한 로그인({@link SavedLogins})과 같은 줄 규칙을 쓴다. 값과 화면 글을 로그에 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SavedIdentities {

    private static final String COLUMN = "identity_sealed";
    private static final int TRIES = 2;

    private final SavedLogins savedLogins;
    private final BinaryCipher cipher;
    private final BrowserSavedLoginRepository repository;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final SavedLoginWorkLogs workLogs;
    private final LoginSiteDisplays displays;


    /**
     * 간편인증을 마친 본인 정보를 저장하고 넘겨받은 바이트를 지운다. 스위치가 꺼진 사이트는 저장하지 않는다. 로그인 저장과 같은 판정이다.
     *
     * @param identity 화면이 물은 칸과 고른 앱 이름({@link SimpleAuthValues#APP})
     */
    public SaveOutcome save(Long userId, String site, String loginHost, SimpleAuthValues identity) {
        byte[] plain = null;
        try {
            if (!savedLogins.available()) {
                return SaveOutcome.UNAVAILABLE;
            }
            String siteKey = LoginSites.key(site);
            String host = LoginSites.key(loginHost);
            if (!LoginSites.belongs(host, siteKey) || BrowserTabControl.nonPublicAddress("https://" + host + "/")) {
                return SaveOutcome.BLOCKED;
            }
            if (identity.fields().isEmpty()) {
                return SaveOutcome.SKIPPED;
            }
            byte[] json = identity.json();
            plain = json;
            return retrying(() -> transactions.execute(status -> write(userId, siteKey, host, json)));
        } catch (IllegalStateException e) {
            // 데이터 key 를 풀거나 만들지 못했다. 트랜잭션이 되돌려져 줄이 생기지 않는다. 메시지에 값은 없다
            log.warn("간편인증 본인 정보를 암호화하지 못해 저장하지 않았다 userId={} reason={}", userId, e.getMessage());
            return SaveOutcome.UNAVAILABLE;
        } finally {
            if (plain != null) {
                Arrays.fill(plain, (byte)0);
            }
            identity.wipe();
        }
    }


    /**
     * 결제 창에 넣을 휴대폰 번호와 생년월일을 저장한다. 그 사이트에 저장한 다른 칸과 로그인 호스트는 그대로 둔다. 받은 값은 부른 쪽이 지운다.
     *
     * @throws ApiException 휴대폰 번호나 생년월일 8자리가 아니면 {@code VALIDATION_FAILED}
     */
    public SaveOutcome saveForPayment(Long userId, String site, String host, SimpleAuthValues given) {
        SimpleAuthValues digits = PaymentIdentityValues.checked(given)
            .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "the phone or birth is not valid"));
        try {
            Optional<BrowserSavedLogin> row = ready(userId, site);
            Optional<SavedIdentityOpened> before = row.isEmpty() ? Optional.empty() : open(userId, null, site);
            if (row.isPresent() && before.isEmpty()) {
                // 있던 값을 풀지 못했다. 덮어쓰면 다른 칸을 잃으므로 저장하지 않는다
                return SaveOutcome.UNAVAILABLE;
            }
            SimpleAuthValues merged = digits.orElse(before.map(SavedIdentityOpened::values).orElseGet(() -> new SimpleAuthValues(Map.of())));
            before.ifPresent(opened -> {
                opened.values().wipe();
                workLogs.finished(opened.workLogId(), WorkLogResult.DONE);
            });
            return save(userId, site, row.map(BrowserSavedLogin::loginHost).orElse(host), merged);
        } finally {
            digits.wipe();
        }
    }


    /** 그 사이트에 본인 정보를 저장할 수 있는가. 기능이 꺼졌거나 사용자가 그 사이트의 저장을 껐으면 거짓이다. */
    boolean storable(Long userId, String site) {
        return savedLogins.available()
            && repository.findByUserIdAndKindAndSite(userId, SavedLoginKind.SIMPLE_AUTH, LoginSites.key(site)).map(BrowserSavedLogin::enabled).orElse(true);
    }


    private SaveOutcome write(Long userId, String site, String host, byte[] json) {
        Instant now = clock.instant();
        Optional<BrowserSavedLogin> found = repository.findByUserIdAndKindAndSite(userId, SavedLoginKind.SIMPLE_AUTH, site);
        if (found.isPresent() && !found.get().enabled()) {
            return SaveOutcome.DISABLED;
        }
        boolean replaced = found.map(BrowserSavedLogin::hasValues).orElse(false);
        BrowserSavedLogin row = found.orElseGet(() -> repository.saveAndFlush(BrowserSavedLogin.emptyIdentity(userId, site, host, now)));
        SealedText sealed = cipher.sealBytes(row.userId(), SavedLogins.aad(row, COLUMN), json)
            .orElseThrow(() -> new IllegalStateException("data encryption is off"));
        row.storeIdentity(host, sealed.content(), sealed.keyId(), now);
        row.replaceHistory(row.readHistory().add(replaced ? SavedLoginEvent.REPLACED : SavedLoginEvent.SAVED, null, now));
        return replaced ? SaveOutcome.REPLACED : SaveOutcome.SAVED;
    }


    /** 다시 쓸 수 있는 줄이면 로그인 호스트와 최근 시도 수다. 기능이 꺼졌거나, 스위치가 꺼졌거나, 값이 없으면 빈 값이다. 값을 풀지 않는다. */
    public Optional<SavedIdentityTarget> target(Long userId, String site) {
        if (!savedLogins.available()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return ready(userId, site).map(row -> new SavedIdentityTarget(row.loginHost(), row.readHistory().recentAttempts(now)));
    }


    /**
     * 넣기 직전에 본인 정보를 바이트로 푼다. 풀기 전에 값 없는 작업 기록 한 줄을 남기고, 남기지 못하면 풀지 않는다(ADR-20261203 / work-log). 받은 쪽이 넣은 뒤
     * 바로 지운다.
     *
     * @param executionId 꺼내기를 부른 실행. 사람이 카드에서 한 꺼내기는 null 이다
     */
    public Optional<SavedIdentityOpened> open(Long userId, Long executionId, String site) {
        Optional<BrowserSavedLogin> found = target(userId, site).flatMap(ignored -> ready(userId, site));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Long workLog;
        try {
            workLog = workLogs.opening(userId, executionId, LoginSites.key(site));
        } catch (RuntimeException ex) {
            log.warn("간편인증 본인 정보의 작업 기록을 남기지 못해 꺼내지 않았다 reason={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
        Optional<SimpleAuthValues> values = decrypt(found.get());
        if (values.isEmpty()) {
            workLogs.finished(workLog, WorkLogResult.FAILED);
        }
        return values.map(opened -> new SavedIdentityOpened(opened, workLog));
    }


    /**
     * 실제로 넣기 전에 시도 한 번을 잡는다. 지금도 쓸 수 있는 줄이고 최근 1시간의 시도 수가 상한 아래일 때만 시도 시각을 더하며, 확인과 더하기를 한
     * 트랜잭션에서 버전 조건으로 한다. 같은 사이트의 카드 둘이 함께 와도 상한을 넘겨 잡히지 않는다. 부르는 쪽은 인증 탭이 로그인 잠금을 쥔 뒤에 불러, 값을
     * 꺼낸 뒤 끊긴 줄의 값을 넣지 않게 한다.
     *
     * @return 잡았으면 참. 상한에 닿았거나, 꺼졌거나 끊겨 쓸 수 없는 줄이거나, 기능이 꺼졌으면 거짓이고 저장값을 쓰면 안 된다
     */
    public boolean reserveAttempt(Long userId, String site, int limit) {
        Instant now = clock.instant();
        if (!savedLogins.available()) {
            return false;
        }
        return retrying(() -> transactions.execute(status -> ready(userId, site).filter(row -> row.readHistory().recentAttempts(now) < limit).map(row -> {
            row.replaceHistory(row.readHistory().attempt(now));
            return true;
        }).orElse(false)));
    }


    /** 저장한 본인 정보를 쓴 사건을 기록한다. {@code USED} 면 마지막 사용 시각도 바꾼다. 줄이 없으면 하지 않는다. */
    public void record(Long userId, String site, SavedLoginEvent kind, SavedLoginReason reason) {
        Instant now = clock.instant();
        edit(userId, site, row -> {
            row.replaceHistory(row.readHistory().add(kind, reason, now));
            if (kind == SavedLoginEvent.USED) {
                row.markUsed(now);
            }
        });
    }


    /**
     * 저장한 로그인 목록에 간편인증 줄을 더한 목록이다. 이름과 휴대폰 뒤 네 자리, 앱 이름을 풀기 전에 작업 기록 한 줄을 남기고(앞에서 아이디를 보이며 이미
     * 남겼으면 다시 남기지 않는다), 남기지 못하면 본인 정보 없이 줄만 보인다.
     */
    public SavedLoginList listed(Long userId, SavedLoginList base) {
        Instant now = clock.instant();
        List<BrowserSavedLogin> rows = repository.findByUserIdAndKindOrderBySiteAsc(userId, SavedLoginKind.SIMPLE_AUTH);
        if (rows.isEmpty()) {
            return base;
        }
        boolean logged = base.items().stream().anyMatch(item -> !item.username().isEmpty());
        boolean show = rows.stream().anyMatch(BrowserSavedLogin::hasValues) && (logged || workLogs.listing(userId));
        List<SavedLoginList.Item> items = new ArrayList<>(base.items());
        List<SavedLoginList.Deleted> deleted = new ArrayList<>(base.deleted());
        for (BrowserSavedLogin row : rows) {
            List<SavedLoginList.History> history = SavedLoginList.History.of(row.readHistory(), now);
            if (row.hasValues()) {
                items.add(new SavedLoginList.Item(row.site(), displays.name(row.site(), row.loginHost()), SavedLoginKind.SIMPLE_AUTH, "", row.savedAt(),
                    row.lastUsedAt(), row.status(), row.enabled(), history, null, show ? shown(row) : null));
            } else {
                deleted.add(new SavedLoginList.Deleted(row.site(), displays.name(row.site(), row.loginHost()), SavedLoginKind.SIMPLE_AUTH, row.enabled(), history,
                    row.cookieClearPending()));
            }
        }
        return new SavedLoginList(base.available(), items, deleted);
    }


    /** 목록에 보일 세 칸만 글로 만든다. 나머지는 풀린 바이트째 지운다. 풀지 못하면 null 이다. */
    private SavedLoginList.Identity shown(BrowserSavedLogin row) {
        Optional<SimpleAuthValues> opened = decrypt(row);
        if (opened.isEmpty()) {
            return null;
        }
        SimpleAuthValues values = opened.get();
        try {
            String phone = values.get("phone").map(SavedIdentities::lastFourDigits).orElse("");
            return new SavedLoginList.Identity(text(values, "name"), phone, text(values, SimpleAuthValues.APP));
        } finally {
            values.wipe();
        }
    }


    private static String text(SimpleAuthValues values, String field) {
        return values.get(field).map(bytes -> new String(bytes, StandardCharsets.UTF_8)).orElse("");
    }


    /** 숫자만 센 뒤 네 자리다. 앞자리는 글로 만들지 않는다. */
    private static String lastFourDigits(byte[] phone) {
        StringBuilder digits = new StringBuilder();
        for (int i = phone.length - 1; i >= 0 && digits.length() < 4; i--) {
            if (phone[i] >= '0' && phone[i] <= '9') {
                digits.insert(0, (char)phone[i]);
            }
        }
        return digits.toString();
    }


    private Optional<SimpleAuthValues> decrypt(BrowserSavedLogin row) {
        Optional<byte[]> plain = cipher.openBytes(row.contentKeyId(), row.userId(), SavedLogins.aad(row, COLUMN), row.identitySealed());
        if (plain.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(SimpleAuthValues.read(plain.get()));
        } catch (ApiException ex) {
            log.warn("저장한 본인 정보의 모양이 달라 읽지 못했다 userId={}", row.userId());
            return Optional.empty();
        } finally {
            Arrays.fill(plain.get(), (byte)0);
        }
    }


    private Optional<BrowserSavedLogin> ready(Long userId, String site) {
        return repository.findByUserIdAndKindAndSite(userId, SavedLoginKind.SIMPLE_AUTH, LoginSites.key(site))
            .filter(row -> row.enabled() && row.status() == SavedLoginStatus.READY && row.hasValues());
    }


    private void edit(Long userId, String site, Consumer<BrowserSavedLogin> work) {
        retrying(() -> transactions.execute(status -> {
            repository.findByUserIdAndKindAndSite(userId, SavedLoginKind.SIMPLE_AUTH, LoginSites.key(site)).ifPresent(work);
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
}

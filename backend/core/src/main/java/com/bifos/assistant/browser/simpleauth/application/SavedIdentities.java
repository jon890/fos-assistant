package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.login.application.SavedLoginWorkLogs;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginKind;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.browser.login.domain.type.SavedLoginStatus;
import com.bifos.assistant.browser.login.infra.repository.BrowserSavedLoginRepository;
import com.bifos.assistant.browser.simpleauth.application.dto.MyIdentityView;
import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityOpened;
import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityTarget;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityCarrier;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityKind;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사람마다 한 벌인 본인 정보다. 어느 사이트의 간편인증과 결제 본인 확인이든 이것을 꺼내 쓴다(docs/features/connectors/chat-service-connection/design.md 의 「PR9 본인
 * 정보 한 벌과 인증 요청」 의 "저장").
 *
 * <p>{@code browser_saved_login} 의 {@link SavedLoginKind#SIMPLE_AUTH} 줄이 사용자마다 하나이고, 칸들의 JSON 을 암호문으로 둔다. 값을 푸는 곳은 여기뿐이고,
 * 풀기 전에 작업 기록을 남긴다(ADR-20261203 / work-log). 주민등록번호 뒷자리는 저장하지 않는다. 응답에는 이름, 휴대폰 뒤 네 자리, 앱 이름만 낸다. 값을 로그에 넣지 않는다.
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


    /**
     * 인증 요청이 나갔거나 정보와 상관없는 까닭으로 거절된 뒤 카드로 받은 값을 한 벌에 채우고, 넘겨받은 바이트를 지운다. 받지 않은 칸은 그대로 둔다. 스위치가 꺼졌거나, 값을 받은 뒤 사용자가 한 벌을
     * 지웠으면 저장하지 않는다. 값을 받은 뒤 사용자가 프로필에서 고친 칸도 고친 값을 남긴다.
     *
     * @param site 값을 받은 사이트. 있던 한 벌을 풀 때 작업 기록에 적는다
     * @param offered 그 화면의 통신사 선택지. 있던 통신사가 여기 없으면 고른 통신사로 바꾸지 않는다
     * @param carrierOnce 이번에만 쓸 통신사를 받아 저장할 값에서 뺐는가
     * @param receivedAt 카드로 값을 받은 때
     */
    public SaveOutcome save(Long userId, String site, SimpleAuthValues given, Set<IdentityCarrier> offered, boolean carrierOnce, Instant receivedAt) {
        SimpleAuthValues added = IdentityValues.storable(given);
        given.wipe();
        return store(userId, LoginSites.key(site), added, offered, carrierOnce, receivedAt);
    }


    /**
     * 사용자가 프로필에서 고친 본문을 읽어 온 칸만 바꾼다. 넘겨받은 본문은 부른 쪽이 지운다. 직접 저장한 것이라 스위치가 꺼져 있어도 저장한다.
     *
     * @throws ApiException 모양이 다르면 {@code VALIDATION_FAILED}, 암호화를 쓸 수 없거나 있던 값을 풀지 못했으면 {@code MEMORY_ENCRYPTION_UNAVAILABLE}
     */
    public void edit(Long userId, byte[] body) {
        SimpleAuthValues given = IdentityValues.read(body);
        SimpleAuthValues added;
        try {
            added = IdentityValues.edited(given);
        } finally {
            given.wipe();
        }
        if (!store(userId, null, added, EnumSet.allOf(IdentityCarrier.class), false, null).stored()) {
            throw new ApiException(ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE, "the identity could not be saved");
        }
    }


    /** @param receivedAt 카드로 값을 받은 때. 사용자가 프로필에서 고쳤으면 null 이고 스위치와 지운 때를 보지 않는다 */
    private SaveOutcome store(Long userId, String site, SimpleAuthValues added, Set<IdentityCarrier> offered, boolean carrierOnce, Instant receivedAt) {
        try {
            if (!savedLogins.available()) {
                return SaveOutcome.UNAVAILABLE;
            }
            if (added.fields().isEmpty()) {
                return SaveOutcome.SKIPPED;
            }
            return retrying(() -> {
                Optional<BrowserSavedLogin> found = row(userId);
                if (receivedAt != null && found.filter(row -> !row.enabled()).isPresent()) {
                    return SaveOutcome.DISABLED;
                }
                // 있던 값에 더하려면 먼저 풀어야 하므로, 풀기 전에 작업 기록을 바깥에서 커밋한다
                Long workLog = found.filter(BrowserSavedLogin::hasValues).isPresent() ? workLogs.openingIdentity(userId, null, site) : null;
                SaveOutcome outcome = SaveOutcome.UNAVAILABLE;
                try {
                    outcome = transactions.execute(status -> write(userId, added, offered, carrierOnce, receivedAt, workLog != null));
                    return outcome;
                } finally {
                    if (workLog != null) {
                        workLogs.finished(workLog, outcome == SaveOutcome.UNAVAILABLE ? WorkLogResult.FAILED : WorkLogResult.DONE);
                    }
                }
            });
        } catch (OptimisticLockingFailureException | DataIntegrityViolationException e) {
            throw e;
        } catch (RuntimeException e) {
            // 데이터 key 를 풀거나 만들지 못했거나 작업 기록을 남기지 못했다. 트랜잭션이 되돌려져 값이 바뀌지 않는다
            log.warn("본인 정보를 저장하지 못했다 userId={} kind={}", userId, e.getClass().getSimpleName());
            return SaveOutcome.UNAVAILABLE;
        } finally {
            added.wipe();
        }
    }


    private SaveOutcome write(Long userId, SimpleAuthValues added, Set<IdentityCarrier> offered, boolean carrierOnce, Instant receivedAt, boolean logged) {
        Instant now = clock.instant();
        Optional<BrowserSavedLogin> found = row(userId);
        if (receivedAt != null && found.isPresent()) {
            if (!found.get().enabled()) {
                return SaveOutcome.DISABLED;
            }
            if (deletedSince(found.get(), receivedAt)) {
                return SaveOutcome.CHANGED;
            }
        }
        Set<String> newer = receivedAt == null ? Set.of() : found.map(row -> row.readHistory().editedSince(receivedAt)).orElse(Set.of());
        if (newer.containsAll(added.fields())) {
            return SaveOutcome.CHANGED;
        }
        boolean replaced = found.filter(BrowserSavedLogin::hasValues).isPresent();
        if (replaced && !logged) {
            // 작업 기록을 정한 뒤 다른 저장이 먼저 값을 넣었다. 기록 없이 풀지 않고 처음부터 다시 한다
            throw new OptimisticLockingFailureException("identity was saved concurrently");
        }
        Optional<SimpleAuthValues> before = replaced ? decrypt(found.get()) : Optional.of(new SimpleAuthValues(Map.of()));
        if (before.isEmpty()) {
            // 덮어쓰면 다른 칸을 잃는다. 사용자가 프로필에서 지우면 다시 저장된다
            return SaveOutcome.UNAVAILABLE;
        }
        SimpleAuthValues merged = IdentityValues.merged(before.get(), added, offered, newer);
        String carrier = IdentityKind.CARRIER.field();
        boolean keptCarrier = !newer.contains(carrier)
            && (carrierOnce ? merged.get(carrier).isPresent() : IdentityValues.keptCarrier(merged, added));
        if (receivedAt != null && IdentityValues.same(before.get(), merged)) {
            // 이번에만 쓰는 칸만 받았다. 저장했다고 알리지 않고 기록도 늘리지 않는다
            merged.wipe();
            before.get().wipe();
            return keptCarrier ? SaveOutcome.UNCHANGED_KEEPING_CARRIER : SaveOutcome.UNCHANGED;
        }
        BrowserSavedLogin row = found.orElseGet(() -> repository.saveAndFlush(BrowserSavedLogin.emptyIdentity(userId, now)));
        byte[] json = merged.json();
        try {
            SealedText sealed = cipher.sealBytes(row.userId(), SavedLogins.aad(row, COLUMN), json)
                .orElseThrow(() -> new IllegalStateException("data encryption is off"));
            row.storeIdentity(sealed.content(), sealed.keyId(), now);
        } finally {
            Arrays.fill(json, (byte)0);
            merged.wipe();
            before.get().wipe();
        }
        SavedLoginHistory history = row.readHistory().add(replaced ? SavedLoginEvent.REPLACED : SavedLoginEvent.SAVED, null, now);
        row.replaceHistory(receivedAt == null ? history.edited(added.fields(), now) : history);
        if (keptCarrier) {
            return SaveOutcome.REPLACED_KEEPING_CARRIER;
        }
        return replaced ? SaveOutcome.REPLACED : SaveOutcome.SAVED;
    }


    /** 카드로 값을 받은 뒤 사용자가 한 벌을 지웠는가. 지운 값이 늦은 저장으로 되살아나지 않게 한다. */
    private static boolean deletedSince(BrowserSavedLogin row, Instant receivedAt) {
        return row.readHistory().days().stream().anyMatch(day -> day.kind() == SavedLoginEvent.DELETED && !day.lastAt().isBefore(receivedAt));
    }


    /** 카드로 받은 값을 간편인증을 마친 뒤 저장하는가. 기능이나 스위치가 꺼졌으면 거짓이다. */
    public boolean saving(Long userId) {
        return savedLogins.available() && row(userId).map(BrowserSavedLogin::enabled).orElse(true);
    }


    /** 그때 뒤로 카드나 프로필에서 본인 정보를 저장했는가. */
    public boolean storedSince(Long userId, Instant at) {
        return row(userId).stream().flatMap(row -> row.readHistory().days().stream())
            .anyMatch(day -> (day.kind() == SavedLoginEvent.SAVED || day.kind() == SavedLoginEvent.REPLACED) && day.lastAt().isAfter(at));
    }


    /** 꺼내 쓸 수 있으면 그 사이트의 최근 시도 수다. 기능이나 스위치가 꺼졌거나 값이 없으면 빈 값이다. 값을 풀지 않는다. */
    public Optional<SavedIdentityTarget> target(Long userId, String site) {
        Instant now = clock.instant();
        return ready(userId).map(row -> new SavedIdentityTarget(row.readHistory().recentAttempts(LoginSites.key(site), now)));
    }


    /**
     * 넣기 직전에 본인 정보를 바이트로 푼다. 풀기 전에 값 없는 작업 기록 한 줄을 남기고, 남기지 못하면 풀지 않는다. 받은 쪽이 넣은 뒤 바로 지운다.
     *
     * @param executionId 꺼내기를 부른 실행. 사람이 카드에서 한 꺼내기는 null 이다
     * @param site 값을 넣을 사이트
     */
    public Optional<SavedIdentityOpened> open(Long userId, Long executionId, String site) {
        Optional<BrowserSavedLogin> found = ready(userId);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        Long workLog;
        try {
            workLog = workLogs.openingIdentity(userId, executionId, LoginSites.key(site));
        } catch (RuntimeException ex) {
            log.warn("본인 정보의 작업 기록을 남기지 못해 꺼내지 않았다 reason={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
        Optional<SimpleAuthValues> values = decrypt(found.get());
        if (values.isEmpty()) {
            workLogs.finished(workLog, WorkLogResult.FAILED);
        }
        return values.map(opened -> new SavedIdentityOpened(opened, workLog));
    }


    /**
     * 실제로 넣기 전에 그 사이트의 시도 한 번을 잡는다. 지금도 쓸 수 있고 최근 1시간에 그 사이트에 넣은 횟수가 상한 아래일 때만 더하며, 확인과 더하기를 한
     * 트랜잭션에서 버전 조건으로 한다. 부르는 쪽은 넣기 바로 앞에서 불러, 값을 꺼낸 뒤 지우거나 끈 한 벌을 넣지 않게 한다.
     *
     * @return 잡았으면 참. 거짓이면 저장값을 쓰면 안 된다
     */
    public boolean reserveAttempt(Long userId, String site, int limit) {
        Instant now = clock.instant();
        String key = LoginSites.key(site);
        return retrying(() -> transactions.execute(status -> ready(userId).filter(row -> row.readHistory().recentAttempts(key, now) < limit).map(row -> {
            row.replaceHistory(row.readHistory().attempt(key, now));
            return true;
        }).orElse(false)));
    }


    /** 저장한 본인 정보를 쓴 사건을 기록한다. {@code USED} 면 마지막 사용 시각도 바꾼다. 줄이 없으면 하지 않는다. */
    public void record(Long userId, SavedLoginEvent kind, SavedLoginReason reason) {
        Instant now = clock.instant();
        change(userId, row -> {
            row.replaceHistory(row.readHistory().add(kind, reason, now));
            if (kind == SavedLoginEvent.USED) {
                row.markUsed(now);
            }
        });
    }


    /** 프로필에 보일 한 벌이다. 풀기 전에 작업 기록을 남기고, 남기지 못하면 저장한 때만 보인다. */
    public MyIdentityView view(Long userId) {
        Optional<BrowserSavedLogin> found = row(userId);
        boolean enabled = found.map(BrowserSavedLogin::enabled).orElse(true);
        Optional<BrowserSavedLogin> filled = found.filter(BrowserSavedLogin::hasValues);
        if (filled.isEmpty()) {
            return new MyIdentityView(savedLogins.available(), enabled, "", "", "", List.of(), null, null);
        }
        BrowserSavedLogin row = filled.get();
        SimpleAuthValues values = workLogs.listingIdentity(userId) ? decrypt(row).orElseGet(() -> new SimpleAuthValues(Map.of())) : new SimpleAuthValues(Map.of());
        try {
            return new MyIdentityView(savedLogins.available(), enabled, text(values, IdentityKind.NAME),
                values.get(IdentityKind.PHONE.field()).map(SavedIdentities::lastFour).orElse(""), text(values, IdentityKind.APP), IdentityKind.of(values.fields()),
                row.savedAt(), row.lastUsedAt());
        } finally {
            values.wipe();
        }
    }


    /** 저장한 본인 정보를 쓸지 바꾼다. 줄이 없어도 끈 것을 기억한다. 기능이 꺼져도 된다. */
    public void setEnabled(Long userId, boolean enabled) {
        retrying(() -> transactions.execute(status -> {
            row(userId).orElseGet(() -> repository.saveAndFlush(BrowserSavedLogin.emptyIdentity(userId, clock.instant()))).changeEnabled(enabled);
            return null;
        }));
    }


    /** 값을 지운다. 스위치와 기록은 남고 쿠키는 지우지 않는다. 풀 수 없는 값도 지운다. */
    public void delete(Long userId) {
        Instant now = clock.instant();
        change(userId, row -> row.disconnect(now, false));
    }


    private static String text(SimpleAuthValues values, IdentityKind kind) {
        return values.get(kind.field()).map(bytes -> new String(bytes, StandardCharsets.UTF_8)).orElse("");
    }


    /** 뒤 네 자리만 글로 만든다. 저장한 번호는 숫자뿐이다. */
    private static String lastFour(byte[] phone) {
        return new String(phone, phone.length - 4, 4, StandardCharsets.US_ASCII);
    }


    private Optional<SimpleAuthValues> decrypt(BrowserSavedLogin row) {
        Optional<byte[]> plain = cipher.openBytes(row.contentKeyId(), row.userId(), SavedLogins.aad(row, COLUMN), row.identitySealed());
        if (plain.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.of(IdentityValues.read(plain.get()));
        } catch (ApiException ex) {
            log.warn("저장한 본인 정보의 모양이 달라 읽지 못했다 userId={}", row.userId());
            return Optional.empty();
        } finally {
            Arrays.fill(plain.get(), (byte)0);
        }
    }


    private Optional<BrowserSavedLogin> row(Long userId) {
        return repository.findByUserIdAndKindAndSite(userId, SavedLoginKind.SIMPLE_AUTH, BrowserSavedLogin.EVERY_SITE);
    }


    private Optional<BrowserSavedLogin> ready(Long userId) {
        return savedLogins.available() ? row(userId).filter(row -> row.enabled() && row.status() == SavedLoginStatus.READY && row.hasValues()) : Optional.empty();
    }


    private void change(Long userId, Consumer<BrowserSavedLogin> work) {
        retrying(() -> transactions.execute(status -> {
            row(userId).ifPresent(work);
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

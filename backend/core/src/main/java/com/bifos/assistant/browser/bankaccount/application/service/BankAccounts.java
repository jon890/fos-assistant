package com.bifos.assistant.browser.bankaccount.application.service;

import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountInput;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountView;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountsChanged;
import com.bifos.assistant.browser.bankaccount.application.dto.BankAccountsView;
import com.bifos.assistant.browser.bankaccount.application.dto.RememberedAccount;
import com.bifos.assistant.browser.bankaccount.application.support.BankAccountWorkLogs;
import com.bifos.assistant.browser.bankaccount.domain.AccountLabels;
import com.bifos.assistant.browser.bankaccount.domain.AccountNotes;
import com.bifos.assistant.browser.bankaccount.domain.BankAccount;
import com.bifos.assistant.browser.bankaccount.domain.BankAccountEntries;
import com.bifos.assistant.browser.login.application.SavedLogins;
import com.bifos.assistant.browser.login.domain.entity.BrowserSavedLogin;
import com.bifos.assistant.browser.login.domain.type.SavedLoginKind;
import com.bifos.assistant.browser.login.infra.repository.BrowserSavedLoginRepository;
import com.bifos.assistant.crypto.domain.BinaryCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 사용자가 저장한 계좌다(docs/features/memory/account-numbers/design.md 의 「저장」). 저장한 번호를 푸는 곳은 여기뿐이다.
 *
 * <p>{@code browser_saved_login} 의 {@link SavedLoginKind#BANK_ACCOUNT} 줄이 사용자마다 하나이고, 계좌 목록의 암호문과 번호를 뺀 요약의 암호문을 함께
 * 바꾼다. 목록은 요약만 푼다. 번호를 풀기 전에 작업 기록을 남기고, 남기지 못하면 풀지 않는다. 줄은 늘 요청자의 번호로 찾아, 다른 사용자의 계좌는 없는 계좌와 같다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BankAccounts {

    private static final String ACCOUNTS = "identity_sealed";
    private static final String SUMMARY = "history.summary";
    private static final String DECLINED = "history.declined";
    /** 저장하지 않기로 한 번호를 기억하는 수다. 넘으면 오래된 것부터 잊는다. */
    private static final int MAX_DECLINED = 20;
    private static final int TRIES = 2;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final TypeReference<List<BankAccountView>> SUMMARY_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> DECLINED_TYPE = new TypeReference<>() {
    };

    private final BinaryCipher cipher;
    private final BrowserSavedLoginRepository repository;
    private final Clock clock;
    private final TransactionTemplate transactions;
    private final BankAccountWorkLogs workLogs;
    private final ApplicationEventPublisher events;


    /** 요약 목록이다. 번호를 풀지 않으므로 작업 기록을 남기지 않는다. */
    public BankAccountsView list(Long userId) {
        Optional<BrowserSavedLogin> filled = filled(userId);
        Optional<List<BankAccountView>> accounts = filled.isEmpty() ? Optional.of(List.of()) : summary(filled.get());
        return new BankAccountsView(accounts.isPresent() ? cipher.enabled() : keyWorks(userId), accounts.isPresent(), accounts.orElse(List.of()));
    }


    /** 계좌를 더하고 받은 번호를 지운다. */
    public BankAccountView add(Long userId, BankAccountInput input) {
        try {
            if (!input.complete()) {
                throw BankAccountInput.invalid();
            }
            return change(userId, () -> workLogs.editing(userId), entries -> added(entries, input));
        } finally {
            input.wipe();
        }
    }


    /** 대화의 실행이 사용자가 적은 계좌를 더하고 받은 번호를 지운다. 같은 번호가 이미 있으면 더하지 않아, 이어 간 실행이 다시 불러도 계좌가 하나다. */
    public RememberedAccount remember(Long userId, Long executionId, BankAccountInput input) {
        try {
            if (!input.complete()) {
                throw BankAccountInput.invalid();
            }
            return change(userId, () -> workLogs.editingInChat(userId, executionId), entries -> entries.findNumber(input.number())
                .map(saved -> new RememberedAccount(BankAccountView.of(saved), false))
                .orElseGet(() -> new RememberedAccount(added(entries, input), true)));
        } finally {
            input.wipe();
        }
    }


    /** 요약에서 계좌 하나를 찾는다. 번호를 풀지 않는다. 없으면 {@code SAVED_ACCOUNT_NOT_FOUND} 다. */
    public BankAccountView get(Long userId, String id) {
        return readable(userId).stream().filter(account -> account.id().equals(id)).findFirst().orElseThrow(BankAccounts::notFound);
    }


    /** 같은 번호로 저장한 계좌다. 뒤 네 자리가 같은 계좌가 있을 때만 번호를 풀어 견준다. 받은 번호는 그대로 둔다. */
    public Optional<BankAccountView> findSaved(Long userId, Long executionId, byte[] number) {
        String last4 = BankAccount.last4(number);
        if (readable(userId).stream().noneMatch(account -> last4.equals(account.last4()))) {
            return Optional.empty();
        }
        return guarded(userId, () -> {
            Long workLog = workLogs.comparing(userId, executionId);
            BankAccountEntries entries = null;
            boolean done = false;
            try {
                Optional<BrowserSavedLogin> row = filled(userId);
                entries = row.isPresent() ? open(row.get()) : new BankAccountEntries();
                Optional<BankAccountView> found = entries.findNumber(number).map(BankAccountView::of);
                done = true;
                return found;
            } finally {
                finish(entries, workLog, done);
            }
        });
    }


    /** 뒤 네 자리가 같은 번호를 전에 저장하지 않기로 했는가. */
    public boolean wasDeclined(Long userId, String last4) {
        return row(userId).flatMap(row -> declinedOf(row, notesOf(row))).filter(tails -> tails.contains(last4)).isPresent();
    }


    /**
     * 저장하지 않기로 한 번호의 뒤 네 자리만 적어 다시 묻지 않게 한다. 최근 것부터 {@value #MAX_DECLINED}개를 둔다.
     *
     * @throws ApiException 암호화를 쓸 수 없거나 다른 저장과 거듭 부딪쳤을 때
     */
    public void decline(Long userId, String last4) {
        if (!cipher.enabled()) {
            throw unavailable();
        }
        guarded(userId, () -> retrying(() -> transactions.execute(status -> {
            BrowserSavedLogin row = row(userId).orElseGet(() -> newRow(userId, clock.instant()));
            AccountNotes notes = notesOf(row);
            List<String> tails = new ArrayList<>(declinedOf(row, notes).orElse(List.of()));
            tails.remove(last4);
            tails.add(last4);
            String json = withDeclined(row, notes, tails.subList(Math.max(0, tails.size() - MAX_DECLINED), tails.size())).toJson();
            if (row.hasValues()) {
                row.storeAccounts(row.identitySealed(), row.contentKeyId(), json, row.savedAt());
            } else {
                row.clearAccounts(json);
            }
            return null;
        })));
    }


    /**
     * 카드를 띄우기 전에 그 이름표로 새 계좌를 더할 수 있는지 본다. 저장할 때 다시 본다.
     *
     * @throws ApiException 가득 찼거나, 별명이 겹치거나, 이름표에 번호가 있거나, 저장한 값을 읽지 못할 때
     */
    public void requireRoom(Long userId, BankAccountInput input) {
        List<BankAccountView> saved = readable(userId);
        if (saved.size() >= BankAccountEntries.MAX_ACCOUNTS) {
            throw BankAccountEntries.full();
        }
        if (input.nickname() != null && saved.stream().anyMatch(account -> BankAccount.sameNickname(account.nickname(), input.nickname()))) {
            throw BankAccountEntries.nicknameTaken();
        }
        AccountLabels.requireNoNumber(input.number(), input.holder(), input.bank(), input.nickname());
    }


    /**
     * 카드에서 사람이 누른 번호 바꾸기다. 카드에 보인 계좌가 그대로일 때만 바꾸고 받은 번호를 지운다.
     *
     * @param shown 카드에 보인 계좌. 그 뒤 바뀌었거나 없어졌으면 {@code SAVED_ACCOUNT_NOT_FOUND} 이고 아무것도 바꾸지 않는다
     */
    public BankAccountView replaceNumber(Long userId, Long executionId, BankAccountView shown, byte[] number) {
        try {
            requireListed(userId, shown.id());
            return change(userId, () -> workLogs.editingInChat(userId, executionId),
                entries -> BankAccountView.of(AccountLabels.requireNoNumber(entries.change(findShown(entries, shown), null, null, null, null, number))));
        } finally {
            Arrays.fill(number, (byte)0);
        }
    }


    /** 카드에서 사람이 누른 지우기다. {@link #replaceNumber} 처럼 카드에 보인 계좌가 그대로일 때만 지운다. */
    public void deleteShown(Long userId, Long executionId, BankAccountView shown) {
        requireListed(userId, shown.id());
        change(userId, () -> workLogs.editingInChat(userId, executionId), entries -> {
            entries.remove(findShown(entries, shown));
            return null;
        });
    }


    /** 온 칸만 바꾸고 받은 번호를 지운다. */
    public BankAccountView edit(Long userId, String id, BankAccountInput input) {
        return edit(userId, id, input, () -> workLogs.editing(userId));
    }


    /** 대화의 실행이 온 이름표만 바꾼다. 번호는 받지 않는다. */
    public BankAccountView relabel(Long userId, Long executionId, String id, BankAccountInput input) {
        if (input.number() != null) {
            input.wipe();
            throw BankAccountInput.invalid();
        }
        return edit(userId, id, input, () -> workLogs.editingInChat(userId, executionId));
    }


    private BankAccountView edit(Long userId, String id, BankAccountInput input, Supplier<Long> opening) {
        try {
            if (input.isEmpty()) {
                throw BankAccountInput.invalid();
            }
            requireListed(userId, id);
            return change(userId, opening,
                entries -> BankAccountView.of(AccountLabels.requireNoNumber(
                    entries.change(find(entries, id), input.owner(), input.holder(), input.bank(), input.nickname(), input.number()))));
        } finally {
            input.wipe();
        }
    }


    /** 계좌 하나를 지운다. 나머지를 다시 암호화해야 하므로 암호화를 쓸 수 있어야 한다. */
    public void delete(Long userId, String id) {
        requireListed(userId, id);
        change(userId, () -> workLogs.editing(userId), entries -> {
            entries.remove(find(entries, id));
            return null;
        });
    }


    /** 모두 지운다. 값을 풀지 않으므로 풀 수 없는 값도 지운다. 저장하지 않기로 한 번호는 남긴다. */
    public void deleteAll(Long userId) {
        retrying(() -> transactions.execute(status -> {
            filled(userId).ifPresent(row -> row.clearAccounts(notesOf(row).withSummary(null).toJson()));
            return null;
        }));
    }


    /** 번호 전체를 숫자 바이트로 준다. 받은 쪽이 쓴 뒤 지운다. */
    public byte[] reveal(Long userId, String id) {
        requireListed(userId, id);
        return guarded(userId, () -> {
            Long workLog = workLogs.revealing(userId);
            BankAccountEntries entries = null;
            boolean done = false;
            try {
                entries = open(filled(userId).orElseThrow(BankAccounts::notFound));
                byte[] number = find(entries, id).number().clone();
                done = true;
                return number;
            } finally {
                finish(entries, workLog, done);
            }
        });
    }


    private static BankAccountView added(BankAccountEntries entries, BankAccountInput input) {
        String holder = Objects.requireNonNullElse(input.holder(), "");
        return BankAccountView.of(AccountLabels.requireNoNumber(entries.add(input.owner(), holder, input.bank(), input.nickname(), input.number())));
    }


    /**
     * 목록을 풀고 바꾸고 다시 암호화하는 한 트랜잭션이다. 있던 값을 풀어야 하면 그 전에 작업 기록을 바깥에서 커밋한다.
     *
     * @param opening 작업 기록을 남기고 그 번호를 준다
     */
    private <T> T change(Long userId, Supplier<Long> opening, Function<BankAccountEntries, T> edit) {
        if (!cipher.enabled()) {
            throw unavailable();
        }
        T changed = guarded(userId, () -> retrying(() -> {
            Long workLog = filled(userId).isPresent() ? opening.get() : null;
            boolean done = false;
            try {
                T result = transactions.execute(status -> write(userId, edit, workLog != null));
                done = true;
                return result;
            } finally {
                finish(null, workLog, done);
            }
        }));
        events.publishEvent(new BankAccountsChanged(userId));
        return changed;
    }


    private <T> T write(Long userId, Function<BankAccountEntries, T> edit, boolean logged) {
        Instant now = clock.instant();
        Optional<BrowserSavedLogin> found = row(userId);
        boolean replaced = found.filter(BrowserSavedLogin::hasValues).isPresent();
        if (replaced && !logged) {
            // 작업 기록을 정한 뒤 다른 저장이 먼저 값을 넣었다. 기록 없이 풀지 않고 처음부터 다시 한다
            throw new OptimisticLockingFailureException("accounts were saved concurrently");
        }
        BankAccountEntries entries = replaced ? open(found.get()) : new BankAccountEntries();
        // 뒤 네 자리만 견주면 끝자리가 같은 계좌가 이미 있을 때 새 번호를 놓친다
        List<byte[]> before = entries.accounts().stream().map(account -> account.number().clone()).toList();
        try {
            T result = edit.apply(entries);
            Set<String> added = entries.accounts().stream().filter(account -> before.stream().noneMatch(number -> Arrays.equals(number, account.number())))
                .map(BankAccount::last4).collect(Collectors.toSet());
            BrowserSavedLogin row = found.orElseGet(() -> newRow(userId, now));
            store(row, entries, added, now);
            return result;
        } finally {
            before.forEach(number -> Arrays.fill(number, (byte)0));
            entries.wipe();
        }
    }


    private BrowserSavedLogin newRow(Long userId, Instant now) {
        return repository.saveAndFlush(BrowserSavedLogin.emptyAccounts(userId, AccountNotes.empty().toJson(), now));
    }


    /** @param added 이번에 새로 저장한 번호의 뒤 네 자리. 저장하지 않기로 한 번호에서 뺀다 */
    private void store(BrowserSavedLogin row, BankAccountEntries entries, Set<String> added, Instant now) {
        AccountNotes notes = forgetDeclined(row, added);
        if (entries.isEmpty()) {
            row.clearAccounts(notes.withSummary(null).toJson());
            return;
        }
        SealedText accounts = seal(row, ACCOUNTS, entries.json());
        SealedText summary = seal(row, SUMMARY, JSON.writeValueAsBytes(entries.accounts().stream().map(BankAccountView::of).toList()));
        if (!Objects.equals(accounts.keyId(), summary.keyId())) {
            throw new IllegalStateException("account columns were sealed with different data keys");
        }
        row.storeAccounts(accounts.content(), accounts.keyId(), notes.withSummary(summary.content()).toJson(), now);
    }


    private AccountNotes forgetDeclined(BrowserSavedLogin row, Set<String> added) {
        AccountNotes notes = notesOf(row);
        return added.isEmpty() ? notes : declinedOf(row, notes).filter(tails -> tails.stream().anyMatch(added::contains))
            .map(tails -> withDeclined(row, notes, tails.stream().filter(tail -> !added.contains(tail)).toList()))
            .orElse(notes);
    }


    private AccountNotes withDeclined(BrowserSavedLogin row, AccountNotes notes, List<String> tails) {
        if (tails.isEmpty()) {
            return notes.withDeclined(null, null);
        }
        SealedText sealed = seal(row, DECLINED, JSON.writeValueAsBytes(tails));
        return notes.withDeclined(sealed.content(), sealed.keyId());
    }


    private static AccountNotes notesOf(BrowserSavedLogin row) {
        return AccountNotes.parse(row.history()).orElseGet(AccountNotes::empty);
    }


    /** 저장하지 않기로 한 번호의 뒤 네 자리다. 오래된 것부터 준다. 없거나 풀지 못하면 빈 값이다. */
    private Optional<List<String>> declinedOf(BrowserSavedLogin row, AccountNotes notes) {
        return Optional.ofNullable(notes.declined()).flatMap(sealed -> opened(row, DECLINED, notes.declinedKeyId(), sealed, DECLINED_TYPE));
    }


    /** 암호화하고 받은 평문을 지운다. */
    private SealedText seal(BrowserSavedLogin row, String column, byte[] plain) {
        try {
            return cipher.sealBytes(row.userId(), SavedLogins.aad(row, column), plain).orElseThrow(() -> new IllegalStateException("data encryption is off"));
        } finally {
            Arrays.fill(plain, (byte)0);
        }
    }


    /** 번호까지 푼다. 부르기 전에 작업 기록이 있어야 한다. */
    private BankAccountEntries open(BrowserSavedLogin row) {
        byte[] plain = cipher.openBytes(row.contentKeyId(), row.userId(), SavedLogins.aad(row, ACCOUNTS), row.identitySealed())
            .orElseThrow(() -> keyWorks(row.userId()) ? unreadable() : unavailable());
        try {
            return BankAccountEntries.read(plain);
        } catch (IllegalArgumentException ex) {
            throw unreadable();
        } finally {
            Arrays.fill(plain, (byte)0);
        }
    }


    /**
     * 그 사용자의 데이터 key 를 지금 쓸 수 있는가. 값을 풀지 못했을 때 key 의 문제를 값이 깨진 것과 가른다. key 의 문제면 되돌릴 때 계좌도 살아나므로 지우라고 안내하지
     * 않는다.
     */
    private boolean keyWorks(Long userId) {
        try {
            return cipher.sealBytes(userId, "browser_saved_login:account_key_check", new byte[0]).isPresent();
        } catch (IllegalStateException ex) {
            return false;
        }
    }


    /** 번호 없는 요약만 푼다. 풀지 못하면 빈 값이다. */
    private Optional<List<BankAccountView>> summary(BrowserSavedLogin row) {
        return AccountNotes.parse(row.history()).map(AccountNotes::summary)
            .flatMap(sealed -> opened(row, SUMMARY, row.contentKeyId(), sealed, SUMMARY_TYPE));
    }


    private <T> Optional<T> opened(BrowserSavedLogin row, String column, Long keyId, String sealed, TypeReference<T> type) {
        return cipher.openBytes(keyId, row.userId(), SavedLogins.aad(row, column), sealed).flatMap(plain -> {
            try {
                return Optional.of(JSON.readValue(plain, type));
            } catch (JacksonException ex) {
                return Optional.empty();
            }
        });
    }


    /** 없는 계좌면 번호를 풀거나 작업 기록을 남기기 전에 거절한다. */
    private void requireListed(Long userId, String id) {
        get(userId, id);
    }


    private List<BankAccountView> readable(Long userId) {
        BankAccountsView listed = list(userId);
        if (!listed.readable()) {
            throw listed.available() ? unreadable() : unavailable();
        }
        return listed.accounts();
    }


    private void finish(BankAccountEntries entries, Long workLog, boolean done) {
        if (entries != null) {
            entries.wipe();
        }
        if (workLog != null) {
            workLogs.finished(workLog, done ? WorkLogResult.DONE : WorkLogResult.FAILED);
        }
    }


    private static BankAccount find(BankAccountEntries entries, String id) {
        return entries.find(id).orElseThrow(BankAccounts::notFound);
    }


    private static BankAccount findShown(BankAccountEntries entries, BankAccountView shown) {
        BankAccount now = find(entries, shown.id());
        if (!BankAccountView.of(now).equals(shown)) {
            throw notFound();
        }
        return now;
    }


    private Optional<BrowserSavedLogin> row(Long userId) {
        return repository.findByUserIdAndKindAndSite(userId, SavedLoginKind.BANK_ACCOUNT, BrowserSavedLogin.EVERY_SITE);
    }


    private Optional<BrowserSavedLogin> filled(Long userId) {
        return row(userId).filter(BrowserSavedLogin::hasValues);
    }


    /** 데이터 key 를 쓰지 못했거나 작업 기록을 남기지 못한 것은 까닭만 알린다. 원인의 글은 로그와 응답에 넣지 않는다. */
    private static <T> T guarded(Long userId, Supplier<T> work) {
        try {
            return work.get();
        } catch (ApiException | ConcurrencyFailureException | DataIntegrityViolationException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            log.warn("저장한 계좌를 열거나 바꾸지 못했다 userId={} kind={}", userId, ex.getClass().getSimpleName());
            throw unavailable();
        }
    }


    /** 버전이 어긋났거나 첫 저장 둘이 유일 키에서 부딪쳤으면 새로 읽어 한 번 더 한다. 또 부딪치면 다시 해 달라고 알린다. */
    private static <T> T retrying(Supplier<T> work) {
        for (int attempt = 1;; attempt++) {
            try {
                return work.get();
            } catch (ConcurrencyFailureException | DataIntegrityViolationException ex) {
                if (attempt >= TRIES) {
                    log.warn("저장한 계좌를 바꾸는 요청이 거듭 부딪쳤다 kind={}", ex.getClass().getSimpleName());
                    throw new ApiException(ErrorCode.SAVED_ACCOUNT_CONFLICT, "다른 곳에서 계좌를 함께 바꾸고 있어 저장하지 않았어요. 잠시 뒤 다시 해 주세요.");
                }
            }
        }
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.SAVED_ACCOUNT_NOT_FOUND, "저장한 계좌를 찾지 못했어요. 화면을 다시 열어 주세요.");
    }


    public static ApiException unavailable() {
        return new ApiException(ErrorCode.SAVED_ACCOUNT_UNAVAILABLE, "지금은 계좌를 암호화할 수 없어 저장하거나 열지 않았어요. 관리자에게 문의해 주세요.");
    }


    private static ApiException unreadable() {
        return new ApiException(ErrorCode.SAVED_ACCOUNT_UNREADABLE, "저장한 계좌를 열지 못했어요. 모두 지운 뒤 다시 넣어 주세요.");
    }
}

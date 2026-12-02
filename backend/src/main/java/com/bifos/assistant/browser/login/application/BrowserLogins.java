package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.locks.ReentrantLock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 넘기기마다 하나인 카드 로그인의 진행 기록이다(docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」, 설계 DECISION7).
 *
 * <p>기록은 JVM 메모리에 두고 넘기기 공개 번호가 열쇠다. 로그인 호스트와 사이트, 사람이 넣은 아이디와 비밀번호, 로그인 탭과 그 잠금을 갖는다.
 * 값은 로그인이 끝나 저장한 때, 카드가 닫힌 때, 만든 지 10분 가운데 먼저 오는 때 지운다. 로그인이 끝나면 묻지 않고
 * {@link SavedLogins#save} 로 저장한다(스펙 REQ3). 같은 넘기기에 요청이 겹치면 뒤의 것은 {@code BROWSER_LOGIN_BUSY} 다. 부르는 쪽이 주인과
 * 넘기기를 확인한 뒤 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserLogins {

    /** 진행 기록을 두는 시간이다. 지나면 값을 지우고 로그인 탭을 닫는다. */
    static final Duration LIFETIME = Duration.ofMinutes(10);
    private static final Set<String> ALL_FIELDS = Set.of("username", "password", "code");

    private final BrowserLoginDriver driver;
    private final SavedLogins savedLogins;
    private final Clock clock;
    private final Map<UUID, Entry> entries = new ConcurrentHashMap<>();
    /** 카드가 닫힌 넘기기와 닫힌 때다. 닫힌 뒤 늦게 온 요청이 기록을 다시 만들지 못하게 하고, {@link #LIFETIME} 뒤에 뺀다. */
    private final Map<UUID, Instant> closed = new ConcurrentHashMap<>();
    /** 닫기를 확인하지 못한 로그인 탭이다. 잠금을 쥔 채 다음 점검에서 다시 닫는다. */
    private final List<Entry> unclosed = new CopyOnWriteArrayList<>();


    /** 진행 기록 하나다. {@link #lock} 을 쥔 쪽만 칸을 바꾼다. {@link #toString()} 은 값을 내지 않는다. */
    private static final class Entry {
        final ReentrantLock lock = new ReentrantLock();
        final Long userId;
        final Instant createdAt;
        LoginTab tab;
        String site = "";
        LoginForm.Progress progress = LoginForm.Progress.FRESH;
        LoginStep step;
        byte[] username;
        byte[] password;
        boolean newPassword;
        boolean finished;
        /** 카드가 닫혀 맵에서 빠졌다. 그 뒤에 잠금을 잡은 요청은 새 로그인 탭을 열지 않는다. */
        boolean ended;
        String notice;


        Entry(Long userId, Instant createdAt) {
            this.userId = userId;
            this.createdAt = createdAt;
        }


        void wipe() {
            for (byte[] value : new byte[][] {username, password}) {
                if (value != null) {
                    Arrays.fill(value, (byte)0);
                }
            }
            username = null;
            password = null;
        }


        @Override
        public String toString() {
            return "BrowserLogins.Entry[값 숨김]";
        }
    }


    /**
     * 카드의 지금 상태다. 진행 기록에 로그인 탭이 있으면 그 탭을, 없으면 멈춘 탭을 판정한다. 휴대폰 승인을 기다리는 동안 웹이 되풀이해 부르고, 그사이
     * 로그인이 끝났으면 저장한 뒤 끝을 돌려준다.
     *
     * @param key 넘기기 공개 번호
     * @param stuckTab 넘기기가 남긴 탭
     * @throws ApiException 같은 넘기기에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}, 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public LoginCardState view(Long userId, UUID key, String stuckTab) {
        Entry entry = entries.get(key);
        if (entry == null || !Objects.equals(entry.userId, userId)) {
            return fresh(userId, stuckTab);
        }
        if (!entry.lock.tryLock()) {
            throw busy();
        }
        try {
            if (entry.ended || closed.containsKey(key)) {
                throw closed();
            }
            if (entry.finished || entry.tab == null) {
                return entry.finished ? state(entry, null) : fresh(userId, stuckTab);
            }
            Judged judged = driver.judge(userId, entry.tab, entry.progress);
            // 승인을 기다리는 사이 새 비밀번호 화면을 거쳤으면 끝나도 저장하지 않는다
            entry.newPassword |= judged.form() != null && judged.form().newPassword();
            if (judged.step() == LoginStep.DONE && entry.progress.submitted().isPresent()) {
                entry.step = LoginStep.DONE;
                finish(entry);
            } else if (entry.step != LoginStep.SETTLED || judged.step() != LoginStep.UNKNOWN) {
                // 승인 화면이 잠깐 읽히지 않아도 승인 기다림을 그대로 보인다
                entry.step = judged.step();
            }
            return state(entry, judged.form());
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 받은 값을 사이트 칸에 넣고 제출한 뒤 다음 단계를 돌려준다. 처음이면 로그인 잠금을 잡고 새 로그인 탭을 연다. 받은 값은 끝나면 지운다.
     *
     * @throws ApiException 같은 넘기기에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}, 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public LoginCardState submit(Long userId, UUID key, String stuckTab, LoginValues values) {
        try {
            Entry entry = entries.computeIfAbsent(key, ignored -> new Entry(userId, clock.instant()));
            if (!Objects.equals(entry.userId, userId)) {
                throw busy();
            }
            if (!entry.lock.tryLock()) {
                throw busy();
            }
            try {
                if (closed.containsKey(key)) {
                    // 카드가 닫힌 뒤 늦게 온 요청이다. 다시 만든 기록을 빼고 새 로그인 탭을 열지 않는다
                    entries.remove(key, entry);
                    entry.ended = true;
                }
                return submitLocked(entry, userId, stuckTab, values);
            } finally {
                entry.lock.unlock();
            }
        } finally {
            values.wipe();
        }
    }


    private LoginCardState submitLocked(Entry entry, Long userId, String stuckTab, LoginValues values) {
        if (entry.ended) {
            // 맵에서 빠진 기록이라 여기서 연 탭과 잠금은 끝이나 만료가 다시 찾지 못한다
            throw closed();
        }
        if (entry.finished) {
            return state(entry, null);
        }
        if (entry.tab == null) {
            Optional<LoginTab> opened = driver.open(userId, stuckTab);
            if (opened.isEmpty()) {
                entry.step = LoginStep.UNKNOWN;
                return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab);
            }
            entry.tab = opened.get();
            entry.site = LoginSites.site(entry.tab.loginHost()).orElse(entry.tab.loginHost());
            entry.progress = driver.progress(userId, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        }
        Judged judged = driver.fill(userId, entry.tab, entry.progress, values);
        if (judged.submitted()) {
            // 실제로 칸에 넣고 제출한 값만 저장 후보로 삼는다
            values.get("username").ifPresent(value -> entry.username = replace(entry.username, value));
            values.get("password").ifPresent(value -> entry.password = replace(entry.password, value));
        }
        entry.progress = judged.progress();
        entry.step = judged.step();
        entry.newPassword |= judged.form() != null && judged.form().newPassword();
        entry.notice = judged.step() == LoginStep.WRONG ? "wrong" : null;
        if (judged.step() == LoginStep.DONE) {
            finish(entry);
        }
        return state(entry, judged.form());
    }


    /**
     * 카드가 닫혔다. 사람이 「로그인을 마쳤어요」 로 닫았고 휴대폰 승인을 기다리던 로그인이면 끝난 것으로 보고 저장한다. 넣은 칸을 비우고 로그인
     * 탭을 닫은 뒤 잠금을 놓는다. 기록이 없으면 아무것도 하지 않는다. 진행 중인 요청이 있으면 끝나기를 기다린다.
     *
     * @param done 사람이 끝냈다고 닫았는가
     */
    public void end(UUID key, boolean done) {
        // 닫힌 표시를 기록을 빼기 전에 둔다. 그 뒤에 잠금을 잡은 요청은 이 표시를 보고 물러난다
        closed.put(key, clock.instant());
        Entry entry = entries.remove(key);
        if (entry == null) {
            return;
        }
        entry.lock.lock();
        try {
            entry.ended = true;
            if (done && !entry.finished && entry.step == LoginStep.SETTLED) {
                finish(entry);
                return;
            }
            close(entry, ALL_FIELDS);
        } finally {
            entry.wipe();
            entry.lock.unlock();
        }
    }


    /** 만든 지 {@link #LIFETIME} 이 지난 기록을 지운다. 브라우저 점검과 같은 간격으로 돈다. */
    @Scheduled(fixedDelayString = "${assistant.browser.sweep-interval}", initialDelayString = "${assistant.browser.sweep-interval}")
    public void expire() {
        Instant cutoff = clock.instant().minus(LIFETIME);
        entries.forEach((key, entry) -> {
            if (entry.createdAt.isBefore(cutoff)) {
                end(key, false);
            }
        });
        closed.values().removeIf(at -> at.isBefore(cutoff));
        for (Entry entry : unclosed) {
            unclosed.remove(entry);
            close(entry, ALL_FIELDS);
        }
    }


    /** 로그인이 끝났다. 묻지 않고 저장한 뒤 값을 지우고 로그인 탭을 닫는다. */
    private void finish(Entry entry) {
        entry.finished = true;
        SaveOutcome outcome = SaveOutcome.UNAVAILABLE;
        try {
            if (entry.newPassword || entry.username == null || entry.password == null) {
                outcome = SaveOutcome.SKIPPED;
            } else {
                outcome = savedLogins.save(entry.userId, entry.site, entry.tab.loginHost(), new LoginCredentials(entry.username, entry.password));
            }
        } catch (RuntimeException ex) {
            // 저장이 실패해도 로그인 탭과 잠금은 놓는다. 메시지에 값은 없다
            log.warn("card login save failed site={} kind={}", entry.site, ex.getClass().getSimpleName());
        } finally {
            entry.notice = outcome.notice().orElse(null);
            entry.wipe();
            close(entry, Set.of());
        }
        log.info("card login finished site={} outcome={}", entry.site, outcome);
    }


    /**
     * 로그인 탭을 닫고 잠금을 놓는다. 탭이 없어진 것을 확인하지 못하면 칸에 값이 남았을 수 있어 잠금과 탭 지키기를 쥔 채 다음 점검에서 다시 닫는다
     * (설계 「실패와 일관성」 의 로그인 잠금의 만료).
     */
    private void close(Entry entry, Set<String> clear) {
        if (entry.tab == null) {
            return;
        }
        boolean gone = false;
        try {
            gone = driver.close(entry.userId, entry.tab.tab(), clear);
        } catch (RuntimeException ex) {
            log.warn("card login tab close failed kind={}", ex.getClass().getSimpleName());
        }
        if (gone) {
            entry.tab.release().close();
        } else {
            unclosed.add(entry);
        }
    }


    private LoginCardState fresh(Long userId, String stuckTab) {
        Optional<LoginForm> form = driver.inspect(userId, stuckTab);
        if (form.isEmpty()) {
            return new LoginCardState("", "", LoginStep.UNKNOWN, List.of(), null, stuckTab);
        }
        String host = form.get().host();
        String site = LoginSites.site(host).orElse(host);
        LoginStep step = form.get().step(LoginForm.Progress.FRESH);
        return new LoginCardState(site, LoginSites.name(site), step, form.get().cardFields(step), null, stuckTab);
    }


    private static LoginCardState state(Entry entry, LoginForm form) {
        LoginStep step = entry.finished ? LoginStep.DONE : entry.step;
        List<String> fields = form == null ? List.of() : form.cardFields(step);
        String tab = entry.tab == null || entry.finished ? null : entry.tab.tab();
        return new LoginCardState(entry.site, LoginSites.name(entry.site), step, fields, entry.notice, tab);
    }


    private static byte[] replace(byte[] old, byte[] value) {
        if (old != null) {
            Arrays.fill(old, (byte)0);
        }
        return value.clone();
    }


    private static ApiException closed() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this login card is closed");
    }


    private static ApiException busy() {
        return new ApiException(ErrorCode.BROWSER_LOGIN_BUSY, "a card login is in progress");
    }
}

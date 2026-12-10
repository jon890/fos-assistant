package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.login.application.SimpleAuthScreens;

import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityOpened;
import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityTarget;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequested;
import com.bifos.assistant.browser.login.domain.type.SimpleAuthWatch;

import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.SavedLoginWorkLogs;

import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState.Step;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 넘기기마다 하나인 간편인증 카드의 진행 기록이다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」, 「PR8 본인 정보 저장」).
 *
 * <p>카드가 받은 값과 저장한 본인 정보로 로그인 잠금 아래 새로 연 인증 탭에 넣고 요청한 뒤, 휴대폰 승인을 기다리는 동안 그 탭과 잠금을 쥔다. 끝 판정이면
 * 본인 정보를 저장하고 인증 탭을 남긴 채 잠금만 놓는다. 그 밖의 끝(카드 닫힘, 승인 기다림 5분, 넣지 못함)에서는 칸을 비우고 인증 탭을 닫는다. 기록은
 * 메모리에만 있고, 값은 바이트로만 쥐며 로그와 응답에 넣지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SimpleAuths {

    /** 휴대폰 승인을 기다리는 시간이다. 넘으면 칸을 비우고 인증 탭을 닫는다. */
    static final Duration APPROVAL_LIMIT = Duration.ofMinutes(5);
    /** 끝난 기록과 닫힌 표시를 두는 시간이다. */
    static final Duration LIFETIME = Duration.ofMinutes(10);
    private static final String APP_ID = "a";

    private final BrowserLoginDriver driver;
    private final SimpleAuthScreens screens;
    private final SavedIdentities identities;
    private final SavedLoginWorkLogs workLogs;
    private final Clock clock;
    private final Map<UUID, Entry> entries = new ConcurrentHashMap<>();
    /** 카드가 닫힌 넘기기와 닫힌 때다. 닫힌 뒤 늦게 온 요청이 인증 탭을 다시 열지 못하게 한다. */
    private final Map<UUID, Instant> closed = new ConcurrentHashMap<>();


    /** 진행 기록 하나다. 잠금을 쥔 쪽만 칸을 바꾼다. */
    private static final class Entry {
        private final Long userId;
        private final String site;
        private final SimpleAuthPlan plan;
        private final ReentrantLock lock = new ReentrantLock();
        private volatile Step step = Step.FORM;
        private volatile Instant touchedAt;
        /** 저장값으로 채우지 못해 사람이 넣어야 하는 칸이다. null 이면 아직 꺼내 보지 않았다. */
        private Set<String> missing;
        private boolean appMissing = true;
        /** 저장한 본인 정보를 꺼내 채울 칸이 있는가. */
        private boolean savedSeen;
        private LoginTab tab;
        private String stuckTab;
        private SimpleAuthRequested requested;
        private Instant requestedAt;
        private String app;
        /** 끝 판정 뒤 저장할 값이다. 카드에서 받은 값이 있을 때만 둔다. */
        private SimpleAuthValues pending;
        private boolean usedSaved;
        private Long workLogId;
        private String notice;


        private Entry(Long userId, String site, SimpleAuthPlan plan, Instant now) {
            this.userId = userId;
            this.site = site;
            this.plan = plan;
            this.touchedAt = now;
        }


        private void wipe() {
            if (pending != null) {
                pending.wipe();
                pending = null;
            }
        }
    }


    /**
     * 카드의 지금 상태다. 승인을 기다리는 동안 웹이 2초마다 부르고, 그사이 간편인증이 끝났으면 저장한 뒤 끝을 돌려준다. 저장한 본인 정보가 있어도 여기서는 풀지
     * 않는다.
     *
     * @param key 넘기기 공개 번호
     * @throws ApiException 닫힌 카드면 {@code CONVERSATION_NOT_FOUND}
     */
    public SimpleAuthCardState view(Long userId, UUID key, String site, SimpleAuthPlan plan) {
        if (closed.containsKey(key)) {
            throw closedCard();
        }
        Entry entry = entries.get(key);
        if (entry == null || !Objects.equals(entry.userId, userId)) {
            return form(site, plan, null, true, identities.target(userId, site).filter(target -> target.loginHost().equals(plan.host())).isPresent(), null);
        }
        if (!entry.lock.tryLock()) {
            // 요청이 잠금을 쥔 동안의 읽기는 마지막으로 알던 단계를 돌려준다
            return state(entry);
        }
        try {
            if (entry.step == Step.APPROVAL) {
                check(key, entry);
            }
            return state(entry);
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 받은 값과 저장한 본인 정보로 인증 탭에 넣고 요청한다. 화면이 묻는 칸 가운데 받지 않은 칸은 저장값에서 채우고, 그래도 빈 칸이나 앱이 있으면 그것만 다시
     * 묻는 카드를 돌려준다. 받은 값은 끝나면 지운다.
     *
     * @param stuckTab 넘기기가 남긴 탭. 그 주소로 인증 탭을 연다
     * @param executionId 꺼내기를 부른 실행. 사람이 카드에서 누른 요청은 null 이다
     * @throws ApiException 닫힌 카드면 {@code CONVERSATION_NOT_FOUND}, 같은 카드에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}, 고를 칸의 값이 선택지에
     * 없으면 {@code VALIDATION_FAILED}
     */
    public SimpleAuthCardState submit(Long userId, UUID key, String site, SimpleAuthPlan plan, String stuckTab, SimpleAuthValues values, Long executionId) {
        try {
            if (closed.containsKey(key)) {
                throw closedCard();
            }
            Entry entry = entries.computeIfAbsent(key, ignored -> new Entry(userId, site, plan, clock.instant()));
            if (!Objects.equals(entry.userId, userId) || !entry.lock.tryLock()) {
                throw BrowserLogins.busy();
            }
            try {
                if (closed.containsKey(key)) {
                    entries.remove(key, entry);
                    throw closedCard();
                }
                if (entries.get(key) != entry) {
                    // 잠금을 얻는 사이 주기 정리가 이 기록을 뺐다. 빠진 기록으로 인증 탭을 열면 아무도 정리하지 못한다
                    throw BrowserLogins.busy();
                }
                entry.touchedAt = clock.instant();
                if (entry.step != Step.FORM) {
                    return state(entry);
                }
                return request(entry, stuckTab, values, executionId);
            } finally {
                entry.lock.unlock();
            }
        } finally {
            values.wipe();
        }
    }


    /**
     * 사람이 연 대화에서 저장한 본인 정보만으로 요청까지 한다(스펙 DECISION89). 저장한 줄이 없거나 이 화면의 호스트가 아니면 아무것도 하지 않는다.
     *
     * @return 요청했으면 참. 카드는 승인 기다림으로 뜬다
     */
    public boolean auto(Long userId, UUID key, String site, SimpleAuthPlan plan, String stuckTab, Long executionId) {
        if (identities.target(userId, site).filter(target -> target.loginHost().equals(plan.host())).isEmpty()) {
            return false;
        }
        try {
            return submit(userId, key, site, plan, stuckTab, new SimpleAuthValues(Map.of()), executionId).step() == Step.APPROVAL;
        } catch (RuntimeException ex) {
            log.warn("saved identity auto request failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    /** 카드에도 저장에도 값이 없어 다시 물을 칸이다. 저장한 값이 지금 화면의 선택지에 없으면 그 칸도 다시 묻는다. */
    private static Set<String> missing(SimpleAuthPlan plan, SimpleAuthValues given, SimpleAuthValues merged) {
        Set<String> missing = new LinkedHashSet<>();
        for (SimpleAuthPlan.Field field : plan.fields()) {
            Optional<String> value = merged.get(field.kind()).map(bytes -> new String(bytes, StandardCharsets.UTF_8));
            if (field.select() && value.isPresent() && !field.options().contains(value.get())) {
                if (given.get(field.kind()).isPresent()) {
                    throw new ApiException(ErrorCode.VALIDATION_FAILED, "a chosen value is not one of the options");
                }
                value = Optional.empty();
            }
            if (value.isEmpty()) {
                missing.add(field.kind());
            }
        }
        return missing;
    }


    private SimpleAuthCardState request(Entry entry, String stuckTab, SimpleAuthValues given, Long executionId) {
        SimpleAuthPlan plan = entry.plan;
        Set<String> kinds = plan.kinds();
        boolean needsSaved = !given.fields().containsAll(kinds) || given.get(SimpleAuthValues.APP).isEmpty();
        Optional<SavedIdentityOpened> opened = needsSaved ? openSaved(entry, executionId) : Optional.empty();
        SimpleAuthValues merged = opened.map(saved -> given.orElse(saved.values())).orElseGet(() -> given.orElse(new SimpleAuthValues(Map.of())));
        SimpleAuthValues none = new SimpleAuthValues(Map.of());
        SimpleAuthValues saved = opened.map(found -> none.orElse(found.values())).orElse(none);
        opened.ifPresent(found -> found.values().wipe());
        // 꺼낼 때 연 작업 기록을 이 호출이 끝냈거나 진행 기록에 넘겼는가. 도중에 던지면 실패로 끝낸다
        boolean settled = opened.isEmpty();
        try {
            Optional<String> app = appOf(plan, given, opened.isPresent() ? merged : null);
            Set<String> missing = missing(plan, given, merged);
            if (!missing.isEmpty() || app.isEmpty()) {
                // 카드가 보낸 값은 보관하지 않는다. 저장값이 채우지 못하는 칸과 앱을 모두 다시 물어, 다음 제출이 빠짐없이 오게 한다
                entry.missing = missing(plan, none, saved);
                entry.appMissing = appOf(plan, none, opened.isPresent() ? saved : null).isEmpty();
                entry.savedSeen = opened.isPresent();
                opened.ifPresent(found -> workLogs.finished(found.workLogId(), WorkLogResult.DONE));
                settled = true;
                return state(entry);
            }
            boolean usedSaved = opened.isPresent() && (kinds.stream().anyMatch(kind -> given.get(kind).isEmpty()) || given.get(SimpleAuthValues.APP).isEmpty());
            boolean fresh = !given.fields().isEmpty();
            if (usedSaved) {
                identities.markAttempt(entry.userId, entry.site);
            }
            Optional<LoginTab> tab = driver.open(entry.userId, stuckTab).filter(open -> {
                if (open.loginHost().equals(plan.host())) {
                    return true;
                }
                // 새로 연 문서가 다른 호스트로 옮겨 갔다. 값을 넣지 않고 닫는다
                driver.close(entry.userId, open.tab(), Set.of());
                open.release().close();
                return false;
            });
            Optional<SimpleAuthRequested> requested = tab.flatMap(open -> requestOn(entry, open, app.get(), merged));
            if (requested.isEmpty()) {
                // 새 문서에서 같은 화면을 만들지 못했다. 값을 넣지 않았거나 비웠고, 멈춘 탭의 원격 화면에서 사람이 한다
                tab.ifPresent(open -> release(entry.userId, open, true));
                entry.step = Step.SCREEN;
                entry.stuckTab = stuckTab;
                finishSaved(entry, usedSaved, opened, false);
                settled = true;
                return state(entry);
            }
            entry.tab = tab.get();
            entry.requested = requested.get();
            entry.requestedAt = clock.instant();
            entry.app = app.get();
            entry.usedSaved = usedSaved;
            entry.workLogId = opened.map(SavedIdentityOpened::workLogId).orElse(null);
            entry.pending = fresh ? merged.keeping(kinds, app.get().getBytes(StandardCharsets.UTF_8)) : null;
            entry.step = Step.APPROVAL;
            settled = true;
            return state(entry);
        } finally {
            if (!settled) {
                opened.ifPresent(found -> workLogs.finished(found.workLogId(), WorkLogResult.FAILED));
            }
            merged.wipe();
            saved.wipe();
        }
    }


    private Optional<SimpleAuthRequested> requestOn(Entry entry, LoginTab tab, String app, SimpleAuthValues values) {
        try {
            return screens.request(entry.userId, tab, entry.plan, app, values);
        } catch (RuntimeException ex) {
            log.warn("simple auth request failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** 저장한 본인 정보를 꺼낸다. 이 화면의 호스트에 저장한 줄이고 1시간 상한 안일 때만 푼다. 막았으면 기록을 남긴다. */
    private Optional<SavedIdentityOpened> openSaved(Entry entry, Long executionId) {
        Optional<SavedIdentityTarget> target = identities.target(entry.userId, entry.site);
        if (target.isEmpty() || !target.get().loginHost().equals(entry.plan.host())) {
            return Optional.empty();
        }
        if (target.get().recentAttempts() >= BrowserRelogin.MAX_ATTEMPTS) {
            identities.record(entry.userId, entry.site, SavedLoginEvent.BLOCKED, SavedLoginReason.RATE_LIMITED);
            return Optional.empty();
        }
        return identities.open(entry.userId, executionId, entry.site);
    }


    /** 누를 인증 앱의 화면 이름이다. 카드가 고른 번호가 먼저이고, 없으면 저장해 둔 앱 이름의 선택지다. */
    private static Optional<String> appOf(SimpleAuthPlan plan, SimpleAuthValues given, SimpleAuthValues merged) {
        Optional<String> picked = given.get(SimpleAuthValues.APP).map(bytes -> new String(bytes, StandardCharsets.UTF_8));
        if (picked.isPresent()) {
            for (int i = 0; i < plan.apps().size(); i++) {
                if (picked.get().equals(APP_ID + i)) {
                    return Optional.of(plan.apps().get(i).label());
                }
            }
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "the chosen app is not on this card");
        }
        return merged == null ? Optional.empty()
            : merged.get(SimpleAuthValues.APP).map(bytes -> new String(bytes, StandardCharsets.UTF_8)).filter(name -> plan.app(name).isPresent());
    }


    /** 승인을 기다리는 인증 탭을 본다. 끝났으면 저장하고, 5분이 지났거나 탭이 사라졌으면 비우고 닫는다. 잠금을 쥔 쪽이 부른다. */
    private void check(UUID key, Entry entry) {
        SimpleAuthWatch watch;
        try {
            watch = screens.watch(entry.userId, entry.tab, entry.plan, entry.requested);
        } catch (RuntimeException ex) {
            log.warn("simple auth watch failed kind={}", ex.getClass().getSimpleName());
            watch = SimpleAuthWatch.WAITING;
        }
        if (watch == SimpleAuthWatch.DONE) {
            finish(entry);
        } else if (watch == SimpleAuthWatch.GONE || entry.requestedAt.plus(APPROVAL_LIMIT).isBefore(clock.instant())) {
            expire(entry);
        }
        log.debug("simple auth checked handoff={} step={}", key, entry.step);
    }


    /** 간편인증을 마쳤다. 카드에서 받은 값이 있으면 저장하고, 인증 탭은 남긴 채 잠금만 놓는다. */
    private void finish(Entry entry) {
        entry.step = Step.DONE;
        SaveOutcome outcome = null;
        try {
            if (entry.pending != null) {
                outcome = identities.save(entry.userId, entry.site, entry.plan.host(), entry.pending);
                entry.pending = null;
            }
        } catch (RuntimeException ex) {
            log.warn("identity save failed kind={}", ex.getClass().getSimpleName());
            outcome = SaveOutcome.UNAVAILABLE;
        } finally {
            entry.wipe();
            entry.notice = outcome == null ? null : outcome.notice().orElse(null);
            recordEnd(entry, true);
            release(entry.userId, entry.tab, false);
            entry.tab = null;
        }
        log.info("simple auth finished site={} outcome={}", entry.site, outcome);
    }


    /** 승인을 받지 못했다. 칸을 비우고 인증 탭을 닫는다. */
    private void expire(Entry entry) {
        entry.step = Step.EXPIRED;
        entry.notice = "expired";
        entry.wipe();
        recordEnd(entry, false);
        release(entry.userId, entry.tab, true);
        entry.tab = null;
    }


    /** 저장값을 쓴 요청의 끝을 기록한다. 기록이 실패해도 인증 탭 정리와 잠금 놓기가 이어지게 던지지 않는다. */
    private void recordEnd(Entry entry, boolean done) {
        if (!entry.usedSaved) {
            return;
        }
        try {
            identities.record(entry.userId, entry.site, done ? SavedLoginEvent.USED : SavedLoginEvent.FAILED, done ? null : SavedLoginReason.TIMEOUT);
            Optional.ofNullable(entry.workLogId).ifPresent(id -> workLogs.finished(id, done ? WorkLogResult.DONE : WorkLogResult.FAILED));
        } catch (RuntimeException ex) {
            log.warn("saved identity end record failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private void finishSaved(Entry entry, boolean usedSaved, Optional<SavedIdentityOpened> opened, boolean done) {
        if (usedSaved) {
            identities.record(entry.userId, entry.site, done ? SavedLoginEvent.USED : SavedLoginEvent.FAILED, done ? null : SavedLoginReason.NEEDS_HUMAN);
        }
        opened.ifPresent(saved -> workLogs.finished(saved.workLogId(), done ? WorkLogResult.DONE : WorkLogResult.FAILED));
    }


    /** 인증 탭의 잠금을 놓는다. {@code close} 면 먼저 칸을 비우고 탭을 닫는다. 던지지 않는다. */
    private void release(Long userId, LoginTab tab, boolean close) {
        try {
            if (close && !screens.clearAndClose(userId, tab)) {
                log.warn("simple auth tab close not confirmed");
            }
        } catch (RuntimeException ex) {
            log.warn("simple auth tab close failed kind={}", ex.getClass().getSimpleName());
        } finally {
            tab.release().close();
        }
    }


    /**
     * 카드가 닫혔다. 사람이 끝냈다고 닫았고 승인을 기다리던 중이면 끝 판정을 한 번 더 본다. 끝이 아니면 칸을 비우고 인증 탭을 닫은 뒤 잠금을 놓는다. 기록이
     * 없으면 닫힌 표시만 남긴다.
     *
     * @param done 사람이 끝냈다고 닫았는가
     */
    public void end(UUID key, boolean done) {
        closed.put(key, clock.instant());
        Entry entry = entries.remove(key);
        if (entry == null) {
            return;
        }
        entry.lock.lock();
        try {
            if (entry.step == Step.APPROVAL && done) {
                check(key, entry);
            }
            if (entry.step == Step.APPROVAL) {
                expire(entry);
            }
        } finally {
            entry.wipe();
            entry.lock.unlock();
        }
    }


    /** 승인 기다림이 5분을 넘은 기록을 끝내고, 끝난 지 오래된 기록과 닫힌 표시를 뺀다. 브라우저 점검 간격으로 돈다. */
    @Scheduled(fixedDelayString = "${assistant.browser.sweep-interval}", initialDelayString = "${assistant.browser.sweep-interval}")
    public void expire() {
        Instant now = clock.instant();
        entries.forEach((key, entry) -> {
            // 요청이 잠금을 쥔 동안에는 다음 점검에서 본다(rule-68)
            if (!entry.lock.tryLock()) {
                return;
            }
            try {
                if (entry.step == Step.APPROVAL && entry.requestedAt.plus(APPROVAL_LIMIT).isBefore(now)) {
                    expire(entry);
                } else if (entry.step != Step.APPROVAL && entry.touchedAt.plus(LIFETIME).isBefore(now)) {
                    entries.remove(key, entry);
                }
            } finally {
                entry.lock.unlock();
            }
        });
        closed.values().removeIf(at -> at.plus(LIFETIME).isBefore(now));
    }


    /** 사람이 그 카드에서 마지막으로 요청을 보낸 시각이다. 기록이 없으면 빈 값이다. */
    public Optional<Instant> touchedAt(Long userId, UUID key) {
        return Optional.ofNullable(entries.get(key)).filter(entry -> Objects.equals(entry.userId, userId)).map(entry -> entry.touchedAt);
    }


    private SimpleAuthCardState state(Entry entry) {
        if (entry.step == Step.FORM) {
            return form(entry.site, entry.plan, entry.missing, entry.appMissing, entry.savedSeen, entry.notice);
        }
        return new SimpleAuthCardState(entry.site, LoginSites.name(entry.site), entry.step, List.of(), List.of(), entry.app, entry.usedSaved, entry.notice,
            entry.step == Step.SCREEN ? entry.stuckTab : null);
    }


    /** 값을 받는 카드다. {@code missing} 이 null 이면 화면이 묻는 칸을 모두, 아니면 그 칸만 보인다. */
    private static SimpleAuthCardState form(String site, SimpleAuthPlan plan, Set<String> missing, boolean apps, boolean saved, String notice) {
        List<SimpleAuthCardState.App> shownApps = new ArrayList<>();
        for (int i = 0; apps && i < plan.apps().size(); i++) {
            shownApps.add(new SimpleAuthCardState.App(APP_ID + i, plan.apps().get(i).label()));
        }
        List<SimpleAuthCardState.Field> fields = plan.fields().stream().filter(field -> missing == null || missing.contains(field.kind()))
            .map(field -> new SimpleAuthCardState.Field(field.kind(), field.target().label(), SimpleAuthValues.SECRET.equals(field.kind()), field.options()))
            .toList();
        return new SimpleAuthCardState(site, LoginSites.name(site), Step.FORM, shownApps, fields, null, saved, notice, null);
    }


    private static ApiException closedCard() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this simple auth card is closed");
    }
}

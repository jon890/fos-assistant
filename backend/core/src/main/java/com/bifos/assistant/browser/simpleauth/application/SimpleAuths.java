package com.bifos.assistant.browser.simpleauth.application;

import com.bifos.assistant.browser.lock.application.dto.BrowserOwnerChanged;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.SimpleAuthScreens;

import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityOpened;
import com.bifos.assistant.browser.simpleauth.application.dto.SavedIdentityTarget;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequested;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthToggle;
import com.bifos.assistant.browser.login.domain.type.SimpleAuthWatch;

import com.bifos.assistant.browser.login.application.BrowserLoginDriver;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.BrowserRelogin;
import com.bifos.assistant.browser.login.application.SavedLoginWorkLogs;

import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.SaveOutcome;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthAgreed;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthAuto;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState.Step;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthJudged;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthRefused;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthUnconfirmed;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityCarrier;
import com.bifos.assistant.browser.simpleauth.domain.type.IdentityKind;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 넘기기마다 하나인 간편인증 카드의 진행 기록이다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」, 「PR8 본인 정보 저장」).
 *
 * <p>카드가 받은 값과 저장한 본인 정보로 로그인 잠금 아래 새로 연 인증 탭에 넣고 요청한 뒤, 휴대폰 승인을 기다리는 동안 그 탭과 잠금을 쥔다. 끝 판정이면
 * 본인 정보를 저장하고 인증 탭을 남긴 채 잠금만 놓는다. 그 밖의 끝(카드 닫힘, 승인 기다림 5분, 사람의 가져오기, 넣지 못함)에서는 칸을 비우고 인증 탭을 닫는다. 기록은
 * 메모리에만 있고, 값은 바이트로만 쥐며 로그와 응답에 넣지 않는다.
 *
 * <p>요청의 응답을 잃으면 갔는지 모르므로 다시 누르지 않고 승인 기다림으로 두어 화면을 다시 읽는다. 끝까지 모르면 {@link SimpleAuthUnconfirmed} 를 낸다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SimpleAuths {

    /** 휴대폰 승인을 기다리는 시간이다. 넘으면 칸을 비우고 인증 탭을 닫는다. */
    static final Duration APPROVAL_LIMIT = Duration.ofMinutes(5);
    /** 끝난 기록과 닫힌 표시를 두는 시간이다. 요청이 갔는지 모른 채 끝난 기록은 카드가 닫힐 때까지 둔다. */
    static final Duration LIFETIME = Duration.ofMinutes(10);

    /**
     * 요청이 갔는지 모른다는 사실을 기억하는 시간이다. 승인 기다림 5분이 끝난 뒤 사람이 알림을 보고 돌아와 다시 부탁할 때까지를 넉넉히 담는다. 그보다 오래된
     * 요청은 휴대폰에서 이미 끝났다고 보고 묻지 않는다.
     */
    static final Duration UNCONFIRMED_LIMIT = Duration.ofMinutes(30);

    /** 요청이 갔는지 모른다는 카드 안내다. 승인 기다림부터 끝까지 남는다. */
    public static final String UNSURE = "unsure";
    /** 사이트가 요청을 받지 않아 비서가 까닭을 보고 이어 간다는 카드 안내다. */
    public static final String REFUSED = "refused";

    /** 요청 뒤의 화면을 판단하는 횟수다. 그래도 모르면 요청이 갔는지 모르는 것으로 둔다. */
    private static final int MAX_CONFIRMS = 2;
    private static final int MAX_TERM = 40;
    private static final String NAMELESS = "이름 없는 칸";
    /** 브라우저 서비스가 라디오의 묻는 글과 고른 값 사이에 두는 글이다. */
    private static final String RADIO_VALUE = " → ";
    /** 브라우저 서비스가 주는 묻는 글의 길이 상한이다. */
    private static final int MAX_QUESTION = 120;

    private final BrowserLoginDriver driver;
    private final SimpleAuthScreens screens;
    private final SimpleAuthJudge judge;
    private final SavedIdentities identities;
    private final SavedLoginWorkLogs workLogs;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final Map<UUID, Entry> entries = new ConcurrentHashMap<>();
    /** 카드가 닫힌 넘기기와 닫힌 때다. 닫힌 뒤 늦게 온 요청이 인증 탭을 다시 열지 못하게 한다. */
    private final Map<UUID, Instant> closed = new ConcurrentHashMap<>();
    /** 사용자와 사이트마다 마지막 요청이 갔는지 모르면 그 요청을 보낸 때다. 카드가 닫혀도 남아, 새 실행이 묻지 않고 다시 보내지 못하게 한다. */
    private final Map<Target, Instant> unconfirmed = new ConcurrentHashMap<>();

    /** 사이트가 요청을 받지 않은 넘기기와 그 까닭이다. 카드가 닫혀도 남아, 비서가 같은 실행에서 고쳐 다시 청하게 한다. */
    private final Map<UUID, Refusal> refusals = new ConcurrentHashMap<>();


    private record Target(Long userId, String site) {
    }

    private record Refusal(Target target, String reason, boolean agreeChanged, List<SimpleAuthToggle> radios, Instant at) {
    }

    /** 진행 기록 하나다. 잠금을 쥔 쪽만 칸을 바꾼다. */
    private static final class Entry {
        private final BrowserKey browserKey;
        private final Long userId;
        private final String site;
        private final SimpleAuthPlan plan;
        private final ReentrantLock lock = new ReentrantLock();
        private volatile Step step = Step.FORM;
        /** 진행 기록을 만들거나 인증을 요청한 때다. */
        private Instant retainedAt;
        /** 사람이 마지막으로 카드에서 제출한 때다. 자동 요청이나 조회만 있었으면 null 이다. */
        private volatile Instant humanActivityAt;
        /** 저장값으로 채우지 못해 사람이 넣어야 하는 칸이다. null 이면 아직 꺼내 보지 않았다. */
        private Set<String> missing;
        private boolean appMissing = true;
        /** 저장한 본인 정보를 꺼내 채울 칸이 있는가. */
        private boolean savedSeen;
        private LoginTab tab;
        private String stuckTab;
        /** 승인을 받지 못한 채 끝냈지만 닫힌 것을 확인하지 못한 인증 탭이다. 넣은 값이 남았을 수 있어 점검이 다시 닫는다. */
        private volatile LoginTab unclosed;
        private volatile SimpleAuthRequested requested;
        private Instant requestedAt;
        private String app;
        /** 끝 판정 뒤 저장할 값이다. 카드에서 받은 값이 있을 때만 둔다. */
        private SimpleAuthValues pending;
        private boolean usedSaved;
        private Long workLogId;
        private String notice;
        /** {@code pending} 을 카드로 받은 때다. */
        private Instant receivedAt;
        /** 요청 뒤의 화면을 판단하는 데 쓰는, 카드를 낸 실행이다. */
        private Long originExecutionId;
        private boolean child;
        /** 요청이 나갔는지 화면으로 확인했거나 더 확인하지 않기로 했는가. */
        private boolean confirmed;
        private int confirms;
        /** 켠 동의를 대화에 알렸는가. */
        private boolean agreedTold;
        /** 판단에 보낼 화면 글에서 가릴 값이다. 확인이 끝나면 지운다. */
        private SimpleAuthValues held;


        private Entry(BrowserKey browserKey, String site, SimpleAuthPlan plan, Instant now) {
            this.browserKey = browserKey;
            this.userId = browserKey.userId();
            this.site = site;
            this.plan = plan;
            this.retainedAt = now;
        }


        private void wipe() {
            if (pending != null) {
                pending.wipe();
                pending = null;
            }
            forgetHeld();
        }


        private void forgetHeld() {
            if (held != null) {
                held.wipe();
                held = null;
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
    public SimpleAuthCardState view(BrowserKey browserKey, UUID key, String site, SimpleAuthPlan plan) {
        if (closed.containsKey(key)) {
            throw closedCard();
        }
        Entry entry = entries.get(key);
        if (entry == null || !Objects.equals(entry.userId, browserKey.userId())) {
            return SimpleAuthAsks.form(site, plan, null, true, identities.target(browserKey.userId(), site).isPresent(),
                identities.saving(browserKey.userId()), null);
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
     * @param originExecutionId 카드를 낸 실행. 요청 뒤의 화면을 그 실행의 에이전트로 판단한다
     * @throws ApiException 닫힌 카드면 {@code CONVERSATION_NOT_FOUND}, 같은 카드에 요청이 진행 중이면 {@code BROWSER_LOGIN_BUSY}, 고를 칸의 값이 선택지에
     * 없으면 {@code VALIDATION_FAILED}
     */
    public SimpleAuthCardState submit(BrowserKey browserKey, UUID key, String site, SimpleAuthPlan plan, String stuckTab, SimpleAuthValues values, Long executionId,
        Long originExecutionId) {
        try {
            if (closed.containsKey(key)) {
                throw closedCard();
            }
            Entry entry = entries.computeIfAbsent(key, ignored -> new Entry(browserKey, site, plan, clock.instant()));
            if (!Objects.equals(entry.userId, browserKey.userId()) || !entry.lock.tryLock()) {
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
                Instant now = clock.instant();
                entry.retainedAt = now;
                if (executionId == null) {
                    entry.humanActivityAt = now;
                }
                if (entry.step != Step.FORM) {
                    return state(entry);
                }
                if (plan.savesOnly()) {
                    return saveOnly(entry, values);
                }
                entry.originExecutionId = originExecutionId;
                entry.child = executionId != null;
                return request(key, entry, stuckTab, values, executionId);
            } finally {
                entry.lock.unlock();
            }
        } finally {
            values.wipe();
        }
    }


    /**
     * 사람이 연 대화에서 저장한 본인 정보만으로 요청까지 한다(스펙 DECISION89). 처음 쓰는 사이트도 같다. 저장한 것이 없거나 꺼졌으면 아무것도 하지 않는다.
     *
     * @return 요청했는가. 요청했거나 갔는지 모르면 카드는 승인 기다림으로 뜬다
     */
    public SimpleAuthAuto auto(BrowserKey browserKey, UUID key, String site, SimpleAuthPlan plan, String stuckTab, Long executionId) {
        if (identities.target(browserKey.userId(), site).isEmpty()) {
            return SimpleAuthAuto.NOT_SENT;
        }
        try {
            if (submit(browserKey, key, site, plan, stuckTab, new SimpleAuthValues(Map.of()), executionId, executionId).step() != Step.APPROVAL) {
                if (agreeChanged(key)) {
                    events.publishEvent(new SimpleAuthRefused(key));
                    return SimpleAuthAuto.AGREE_CHANGED;
                }
                return SimpleAuthAuto.NOT_SENT;
            }
            Entry entry = entries.get(key);
            confirmNow(key, entry);
            if (refusals.containsKey(key)) {
                events.publishEvent(new SimpleAuthRefused(key));
                return SimpleAuthAuto.REFUSED;
            }
            return entry != null && entry.requested.unsure() ? SimpleAuthAuto.UNSURE : SimpleAuthAuto.REQUESTED;
        } catch (RuntimeException ex) {
            log.warn("saved identity auto request failed kind={}", ex.getClass().getSimpleName());
            return SimpleAuthAuto.NOT_SENT;
        }
    }


    /** 결제 창에 넣을 값을 화면에 넣지 않고 본인 정보 한 벌에 저장만 한다. 저장하지 못하면 카드를 닫지 않고 오류로 알린다. */
    private SimpleAuthCardState saveOnly(Entry entry, SimpleAuthValues given) {
        SimpleAuthValues digits = PaymentIdentityValues.checked(given)
            .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "the phone or birth is not valid"));
        SaveOutcome outcome = identities.save(entry.userId, entry.site, digits, Set.of(), clock.instant());
        // 이미 같은 값이 저장돼 있어도 결제 창에 넣을 수 있다
        if (!outcome.stored() && outcome != SaveOutcome.UNCHANGED) {
            throw new ApiException(ErrorCode.MEMORY_ENCRYPTION_UNAVAILABLE, "the identity could not be saved");
        }
        entry.step = Step.DONE;
        entry.notice = outcome.notice().orElse(null);
        return state(entry);
    }


    private SimpleAuthCardState request(UUID key, Entry entry, String stuckTab, SimpleAuthValues given, Long executionId) {
        // 넣는 데 걸리는 동안 사용자가 한 벌을 지워도 알 수 있게, 값을 받은 때를 먼저 적는다
        Instant receivedAt = clock.instant();
        // 저장하지 않는다고 알리고 받은 값은 승인을 기다리는 동안 스위치를 켜도 저장하지 않게, 받을 때 정한다
        boolean keep = !given.fields().isEmpty() && identities.saving(entry.userId);
        SimpleAuthPlan plan = entry.plan;
        Set<String> kinds = plan.kinds();
        boolean needsSaved = !given.fields().containsAll(kinds) || given.get(SimpleAuthValues.APP).isEmpty();
        Optional<SavedIdentityOpened> opened = needsSaved ? openSaved(entry, executionId) : Optional.empty();
        SimpleAuthValues none = new SimpleAuthValues(Map.of());
        // 저장한 한 벌을 이 화면이 받는 모양으로 바꾼다. 바꿀 수 없는 칸은 빠져 카드가 묻는다
        SimpleAuthValues saved = opened.map(found -> IdentityValues.fitted(plan, found.values())).orElse(none);
        SimpleAuthValues merged = given.orElse(saved);
        opened.ifPresent(found -> found.values().wipe());
        // 꺼낼 때 연 작업 기록을 이 호출이 끝냈거나 진행 기록에 넘겼는가. 도중에 던지면 실패로 끝낸다
        boolean settled = opened.isEmpty();
        try {
            Optional<String> app = SimpleAuthAsks.appOf(plan, given, opened.isPresent() ? merged : null);
            Set<String> missing = SimpleAuthAsks.missing(plan, given, merged);
            if (!missing.isEmpty() || app.isEmpty()) {
                // 카드가 보낸 값은 보관하지 않는다. 저장값이 채우지 못하는 칸과 앱을 모두 다시 물어, 다음 제출이 빠짐없이 오게 한다
                entry.missing = SimpleAuthAsks.missing(plan, none, saved);
                entry.appMissing = SimpleAuthAsks.appOf(plan, none, opened.isPresent() ? saved : null).isEmpty();
                entry.savedSeen = opened.isPresent();
                opened.ifPresent(found -> workLogs.finished(found.workLogId(), WorkLogResult.DONE));
                settled = true;
                return state(entry);
            }
            boolean usedSaved = opened.isPresent() && (kinds.stream().anyMatch(kind -> given.get(kind).isEmpty()) || given.get(SimpleAuthValues.APP).isEmpty());
            Optional<LoginTab> tab = driver.open(entry.browserKey, stuckTab).filter(open -> {
                if (open.loginHost().equals(plan.host())) {
                    return true;
                }
                // 새로 연 문서가 다른 호스트로 옮겨 갔다. 값을 넣지 않고 닫는다
                driver.close(entry.browserKey, open.tab(), Set.of());
                open.release().close();
                return false;
            });
            // 인증 탭이 로그인 잠금을 쥔 뒤에 시도를 잡는다. 꺼낸 뒤 지우거나 끈 한 벌이면 여기서 잡히지 않아 넣지 않는다
            if (usedSaved && tab.isPresent() && !reserved(entry)) {
                // 꺼낸 뒤 한 벌을 지웠거나 껐거나 다른 카드가 남은 시도를 먼저 잡았다. 저장값을 쓰지 않고 모든 칸과 앱을 사람에게 묻는다
                release(entry.browserKey, tab.get(), true);
                identities.record(entry.userId, SavedLoginEvent.BLOCKED, SavedLoginReason.RATE_LIMITED);
                entry.missing = null;
                entry.appMissing = true;
                entry.savedSeen = false;
                return state(entry);
            }
            Optional<SimpleAuthRequested> requested = tab.flatMap(open -> requestOn(entry, open, app.get(), merged));
            if (requested.isEmpty()) {
                // 새 문서에서 같은 화면을 만들지 못했다. 값을 넣지 않았거나 비웠고, 멈춘 탭의 원격 화면에서 사람이 한다
                tab.ifPresent(open -> release(entry.browserKey, open, true));
                entry.step = Step.SCREEN;
                entry.stuckTab = stuckTab;
                finishSaved(entry, usedSaved, opened, false);
                settled = true;
                return state(entry);
            }
            if (!requested.get().agreeChanged().isEmpty()) {
                // 본인 정보를 넣지 않았거나 비웠고 요청도 하지 않았다. 앞서 보낸 요청이 갔는지 모르는 기억은 그대로 둔다
                release(entry.browserKey, tab.get(), true);
                refusals.put(key, new Refusal(new Target(entry.userId, entry.site), names(requested.get().agreeChanged(), HeldIdentity.of(merged)), true,
                    radios(requested.get().changedRadios(), HeldIdentity.of(merged)), clock.instant()));
                entry.notice = REFUSED;
                entry.step = Step.DONE;
                entry.wipe();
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
            // 카드로 받은 값만 둔다. 저장한 값을 함께 두면 기다리는 동안 지운 것이 되살아난다
            entry.pending = keep ? storable(given.keeping(kinds, app.get().getBytes(StandardCharsets.UTF_8))) : null;
            entry.receivedAt = receivedAt;
            entry.notice = requested.get().unsure() ? UNSURE : null;
            entry.held = none.orElse(merged);
            entry.confirmed = false;
            entry.confirms = 0;
            // 단계를 마지막에 바꾼다. 잠금 없이 단계를 읽는 쪽이 보낸 때와 안내를 함께 본다
            entry.step = Step.APPROVAL;
            remember(entry);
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


    /** 비서가 기다리는 요청이면 도구 결과를 주기 전에 화면으로 확인한다. 카드에서 보낸 요청은 카드가 다시 읽을 때 확인한다. */
    private void confirmNow(UUID key, Entry entry) {
        if (entry == null) {
            return;
        }
        entry.lock.lock();
        try {
            while (entry.step == Step.APPROVAL && !entry.confirmed) {
                confirm(key, entry);
            }
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 요청 뒤의 화면을 한 번 판단한다. 사이트가 까닭을 알리며 받지 않았으면 인증 탭을 닫고 끝낸다. {@link #MAX_CONFIRMS} 번 봐도 모르면 단추를 눌렀어도 요청이
     * 갔는지 모르는 것으로 둔다. 응답을 잃은 요청은 나간 것으로 보이거나 받지 않은 것으로 보여도 모름을 풀지 않는다. 잠금을 쥔 쪽이 부른다.
     */
    private void confirm(UUID key, Entry entry) {
        entry.confirms++;
        HeldIdentity held = HeldIdentity.of(entry.held);
        SimpleAuthJudged judged = screens.after(entry.browserKey, entry.tab, entry.requested, entry.confirms > 1)
            .map(digest -> judge.judge(entry.userId, entry.originExecutionId, entry.child, entry.site, digest, held)).orElse(SimpleAuthJudged.UNKNOWN);
        // 응답을 잃은 요청은 이미 갔을 수 있다. 거절로 끝내면 비서가 다시 청해 인증이 두 번 간다
        if (judged.outcome() == SimpleAuthJudged.Outcome.REFUSED && !entry.requested.unsure()) {
            refuse(key, entry, judged.reason());
            return;
        }
        if (judged.outcome() != SimpleAuthJudged.Outcome.SENT) {
            if (entry.confirms < MAX_CONFIRMS) {
                return;
            }
            leaveUnsure(entry);
        }
        entry.confirmed = true;
        entry.forgetHeld();
        tellAgreed(key, entry);
    }


    /** 켠 동의와 켜진 채 보낸 라디오를 대화에 한 번만 알린다. 화면을 확인하지 못하고 끝나도 이미 켠 것이므로, 거절이 아닌 모든 끝에서 부른다. */
    private void tellAgreed(UUID key, Entry entry) {
        List<String> radios = entry.requested.keptRadios().stream().map(radio -> brief(radio.label())).toList();
        if (entry.agreedTold || entry.plan.agree().isEmpty() && radios.isEmpty()) {
            return;
        }
        entry.agreedTold = true;
        publish(new SimpleAuthAgreed(key, entry.plan.agree().stream().map(term -> LoginScreenDigest.shownText(term.label(), List.of(), MAX_TERM))
            .map(name -> name.orElse(NAMELESS)).toList(), radios));
    }


    /**
     * 알림에 적을 라디오의 이름이다. 끝의 고른 값이 잘려 나가지 않게 묻는 글과 따로 자른다. 묻는 글은 뒤쪽의 "[선택]" 이 사라지지 않게 브라우저 서비스가 주는 만큼 남긴다. 본인 정보는
     * 멈출 때 이미 가렸다.
     */
    private static String brief(String label) {
        int value = label.lastIndexOf(RADIO_VALUE);
        return value < 0 ? cut(label, MAX_QUESTION)
            : cut(label.substring(0, value), MAX_QUESTION) + RADIO_VALUE + cut(label.substring(value + RADIO_VALUE.length()), MAX_TERM);
    }


    private static String cut(String text, int max) {
        // 두 글자로 된 문자(이모지 등)의 가운데에서 자르지 않는다
        return text.length() <= max ? text : text.substring(0, Character.isLowSurrogate(text.charAt(max)) ? max - 1 : max);
    }


    /** 사이트가 요청을 받지 않았다. 넣은 칸을 비우고 인증 탭을 닫은 뒤, 까닭을 비서가 읽게 남긴다. 휴대폰에 온 것이 없으므로 확인하라고 하지 않는다. */
    private void refuse(UUID key, Entry entry, String reason) {
        refusals.put(key, new Refusal(new Target(entry.userId, entry.site), reason, false, List.of(), clock.instant()));
        unconfirmed.remove(new Target(entry.userId, entry.site));
        entry.unclosed = entry.tab;
        entry.requested = null;
        entry.notice = REFUSED;
        entry.step = Step.DONE;
        entry.wipe();
        if (entry.usedSaved) {
            try {
                identities.record(entry.userId, SavedLoginEvent.FAILED, SavedLoginReason.SITE_REJECTED);
                Optional.ofNullable(entry.workLogId).ifPresent(id -> workLogs.finished(id, WorkLogResult.FAILED));
            } catch (RuntimeException ex) {
                log.warn("saved identity refusal record failed kind={}", ex.getClass().getSimpleName());
            }
        }
        if (release(entry.browserKey, entry.tab, true)) {
            entry.unclosed = null;
        }
        entry.tab = null;
        log.info("simple auth refused site={}", entry.site);
    }


    /** 사이트가 요청을 받지 않은 넘기기면 그 까닭이다. 까닭에 본인 정보가 섞여 보일 수 없으면 빈 글이다. 사이트가 쓴 글이다. */
    public Optional<String> refusal(UUID key) {
        return Optional.ofNullable(refusals.get(key)).map(Refusal::reason);
    }


    /** 비서가 고르지 않은 동의가 켜져 요청하지 않은 넘기기인가. 그러면 {@link #refusal} 은 그 칸들의 이름표다. */
    public boolean agreeChanged(UUID key) {
        return Optional.ofNullable(refusals.get(key)).filter(Refusal::agreeChanged).isPresent();
    }


    /** 사이트가 스스로 골라 멈춘 라디오다. 비서가 켜진 채 보내도 된다고 판단하면 그 번호를 적어 다시 청한다. 이름은 사이트가 쓴 글이다. */
    public List<SimpleAuthToggle> changedRadios(UUID key) {
        return Optional.ofNullable(refusals.get(key)).map(Refusal::radios).orElse(List.of());
    }


    /**
     * 비서가 적은 번호 가운데 이 사이트에서 멈추며 알려 준 라디오다. 알려 준 적이 없거나 오래돼 잊은 번호는 뺀다. 그러면 다시 멈추며 이름과 함께 알려 주므로, 이름을 모르는
     * 라디오가 켜진 채 나가지 않는다.
     */
    public List<SimpleAuthPlan.Radio> offered(Long userId, String site, List<String> ids) {
        Target target = new Target(userId, site);
        Map<String, String> labels = refusals.values().stream().filter(refusal -> refusal.target().equals(target))
            .flatMap(refusal -> refusal.radios().stream()).collect(Collectors.toMap(SimpleAuthToggle::id, SimpleAuthToggle::label, (first, second) -> first));
        return ids.stream().distinct().filter(labels::containsKey).map(id -> new SimpleAuthPlan.Radio(id, labels.get(id))).toList();
    }


    /** 본인 정보를 넣은 뒤에 멈췄으면 사이트가 그 값을 글에 되풀이할 수 있어 가린다. */
    private static List<SimpleAuthToggle> radios(List<SimpleAuthToggle> radios, HeldIdentity held) {
        return radios.stream().map(radio -> new SimpleAuthToggle(radio.id(), held.shown(radio.label().replaceAll("\\s+", " ").strip()))).toList();
    }


    private static String names(List<String> labels, HeldIdentity held) {
        return labels.stream().filter(label -> !held.in(label)).map(label -> LoginScreenDigest.shownText(label, List.of(), MAX_TERM)).flatMap(Optional::stream).collect(Collectors.joining(", "));
    }


    private void publish(Object event) {
        try {
            events.publishEvent(event);
        } catch (RuntimeException ex) {
            log.warn("simple auth event failed event={} kind={}", event.getClass().getSimpleName(), ex.getClass().getSimpleName());
        }
    }


    /** 요청이 갔는지 확인하지 못했다. 사람이 휴대폰을 먼저 보게 하고, 비서가 묻지 않고 다시 보내지 못하게 기억한다. */
    private void leaveUnsure(Entry entry) {
        if (!entry.requested.unsure()) {
            entry.requested = entry.requested.asUnsure();
            entry.notice = UNSURE;
            remember(entry);
        }
    }


    /** 방금 보낸 요청이 갔는지 모르면 보낸 때를 기억하고, 갔으면 앞 요청의 기억을 지운다. */
    private void remember(Entry entry) {
        Target target = new Target(entry.userId, entry.site);
        if (entry.requested.unsure()) {
            unconfirmed.put(target, entry.requestedAt);
        } else {
            unconfirmed.remove(target);
        }
    }


    /** 그 사이트에 마지막으로 보낸 요청이 갔는지 모르면 보낸 때다. 다시 보냈거나 {@link #UNCONFIRMED_LIMIT} 이 지났으면 빈 값이다. */
    public Optional<Instant> unconfirmedAt(Long userId, String site) {
        return Optional.ofNullable(unconfirmed.get(new Target(userId, site))).filter(at -> at.plus(UNCONFIRMED_LIMIT).isAfter(clock.instant()));
    }


    /**
     * 그 사이트에 이미 요청을 보내고 승인을 기다리는 그 사용자의 카드 상태다. 다른 실행이 띄운 카드도 찾는다. 기다릴 시간이 지났으면 빈 값이다. 앞 요청의 결과가
     * 방금 정해졌어도 놓치지 않게 {@link #unconfirmedAt} 보다 나중에 부른다.
     */
    public Optional<SimpleAuthCardState> awaiting(Long userId, String site) {
        Instant now = clock.instant();
        return entries.values().stream()
            .filter(entry -> Objects.equals(entry.userId, userId) && entry.site.equals(site))
            .filter(entry -> entry.step == Step.APPROVAL && !entry.requestedAt.plus(APPROVAL_LIMIT).isBefore(now))
            .findFirst().map(this::state);
    }


    /** 저장값을 쓸 시도 한 번을 잡는다. 잡는 쓰기가 실패해도 던지지 않고 못 잡은 것으로 보아, 부른 쪽이 연 인증 탭과 잠금을 정리하게 한다. */
    private boolean reserved(Entry entry) {
        try {
            return identities.reserveAttempt(entry.userId, entry.site, BrowserRelogin.MAX_ATTEMPTS);
        } catch (RuntimeException ex) {
            log.warn("saved identity attempt reserve failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    private Optional<SimpleAuthRequested> requestOn(Entry entry, LoginTab tab, String app, SimpleAuthValues values) {
        try {
            return screens.request(entry.browserKey, tab, entry.plan, app, values);
        } catch (RuntimeException ex) {
            log.warn("simple auth request failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    /** 저장한 본인 정보를 꺼낸다. 이 사이트의 1시간 상한 안일 때만 푼다. 막았으면 기록을 남긴다. 시도는 넣기 직전에 따로 잡는다. */
    private Optional<SavedIdentityOpened> openSaved(Entry entry, Long executionId) {
        Optional<SavedIdentityTarget> target = identities.target(entry.userId, entry.site);
        if (target.isEmpty()) {
            return Optional.empty();
        }
        if (target.get().recentAttempts() >= BrowserRelogin.MAX_ATTEMPTS) {
            identities.record(entry.userId, SavedLoginEvent.BLOCKED, SavedLoginReason.RATE_LIMITED);
            return Optional.empty();
        }
        return identities.open(entry.userId, executionId, entry.site);
    }


    /**
     * 승인을 기다리는 인증 탭을 본다. 끝났으면 저장하고, 5분이 지났거나 탭이 사라졌으면 비우고 닫는다. 응답을 잃은 요청은 서비스가 잠시 답하지 않는 때와 겹치므로,
     * 읽지 못한 것만으로 끝내지 않고 5분 안에서 다시 읽는다. 잠금을 쥔 쪽이 부른다.
     */
    private void check(UUID key, Entry entry) {
        if (!entry.confirmed && !lapsed(entry, clock.instant())) {
            confirm(key, entry);
            if (entry.step != Step.APPROVAL) {
                return;
            }
        }
        SimpleAuthWatch watch;
        try {
            watch = screens.watch(entry.browserKey, entry.tab, entry.plan, entry.requested);
        } catch (RuntimeException ex) {
            log.warn("simple auth watch failed kind={}", ex.getClass().getSimpleName());
            watch = SimpleAuthWatch.WAITING;
        }
        if (watch == SimpleAuthWatch.DONE && !entry.confirmed) {
            // 화면은 넘어갔지만 오류 화면일 수 있다. 마쳤다고 보기 전에 한 번 더 판단한다
            confirm(key, entry);
            if (entry.step != Step.APPROVAL) {
                return;
            }
        }
        if (watch == SimpleAuthWatch.DONE) {
            finish(key, entry);
        } else if (watch == SimpleAuthWatch.GONE || (watch == SimpleAuthWatch.UNREAD && !entry.requested.unsure()) || lapsed(entry, clock.instant())) {
            expire(key, entry);
        }
        log.debug("simple auth checked handoff={} step={}", key, entry.step);
    }


    /**
     * 간편인증을 마쳤다. 카드에서 받은 값이 있으면 저장하고, 인증 탭은 비서가 이어 쓸 작업 창으로 돌린 뒤 잠금을 놓는다. 요청이 갔는지 몰랐으면 화면이 넘어간 것만으로 마쳤다고 보지
     * 않는다. 값을 저장하지 않고 탭을 남겨 이어 가는 비서가 화면을 읽고 판단한다.
     */
    private void finish(UUID key, Entry entry) {
        // 만료된 뒤에 처음 읽으면 요청이 나갔는지 다 확인하지 못한 채 온다. 받은 값이 맞는지 몰라 저장하지 않는다
        if (!entry.confirmed) {
            leaveUnsure(entry);
        }
        entry.step = Step.DONE;
        tellAgreed(key, entry);
        if (entry.requested.unsure()) {
            entry.wipe();
            recordEnd(entry, WorkLogResult.UNKNOWN);
            release(entry.browserKey, entry.tab, false);
            entry.tab = null;
            log.info("simple auth moved without confirmation site={}", entry.site);
            return;
        }
        SaveOutcome outcome = null;
        try {
            if (entry.pending != null) {
                outcome = identities.save(entry.userId, entry.site, entry.pending, offeredCarriers(entry.plan), entry.receivedAt);
                entry.pending = null;
            }
        } catch (RuntimeException ex) {
            log.warn("identity save failed kind={}", ex.getClass().getSimpleName());
            outcome = SaveOutcome.UNAVAILABLE;
        } finally {
            entry.wipe();
            entry.notice = outcome == null ? null : outcome.notice().orElse(null);
            recordEnd(entry, WorkLogResult.DONE);
            release(entry.browserKey, entry.tab, false);
            entry.tab = null;
        }
        log.info("simple auth finished site={} outcome={}", entry.site, outcome);
    }


    /** 저장할 칸만 남기고 넘겨받은 값을 지운다. 주민등록번호 뒷자리는 승인을 기다리는 동안에도 들고 있지 않는다. */
    private static SimpleAuthValues storable(SimpleAuthValues received) {
        try {
            return IdentityValues.storable(received);
        } finally {
            received.wipe();
        }
    }


    /** 이 화면에서 고를 수 있는 통신사다. */
    private static Set<IdentityCarrier> offeredCarriers(SimpleAuthPlan plan) {
        return IdentityCarrier.offeredBy(plan.fields().stream().filter(field -> field.kind().equals(IdentityKind.CARRIER.field()))
            .flatMap(field -> field.options().stream()).toList());
    }


    /** 승인을 받지 못한 채 끝낸다. 요청이 갔는지 끝까지 몰랐으면 알린다. 알리기가 실패해도 정리는 이미 끝났으므로 던지지 않는다. */
    private void expire(UUID key, Entry entry) {
        end(key, entry);
        if (!entry.requested.unsure()) {
            return;
        }
        try {
            events.publishEvent(new SimpleAuthUnconfirmed(key));
        } catch (RuntimeException ex) {
            log.warn("simple auth unconfirmed notice failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 승인을 받지 못했다. 칸을 비우고 인증 탭을 닫는다. 요청 뒤의 화면을 확인하지 못한 채 끝났으면 승인을 받지 못했다고 하지 않고 갔는지 모르는 것으로 둔다. */
    private void end(UUID key, Entry entry) {
        if (!entry.confirmed) {
            leaveUnsure(entry);
        }
        // 단계보다 먼저 적는다. 닫는 동안 끝난 카드로 읽혀 브라우저 차례를 놓지 않게 한다
        entry.unclosed = entry.tab;
        entry.step = Step.EXPIRED;
        entry.notice = entry.requested.unsure() ? UNSURE : "expired";
        entry.wipe();
        recordEnd(entry, entry.requested.unsure() ? WorkLogResult.UNKNOWN : WorkLogResult.FAILED);
        if (release(entry.browserKey, entry.tab, true)) {
            entry.unclosed = null;
        }
        entry.tab = null;
        tellAgreed(key, entry);
    }


    /**
     * 닫힌 것을 확인하지 못한 인증 탭의 칸을 비우고 다시 닫는다. 카드가 차례를 쥘 수 있는 {@link #LIFETIME} 이 지나면 다음 일이 그 탭을 쓰고 있을 수 있어
     * 건드리지 않는다. 잠금을 쥔 쪽이 부른다. 던지지 않는다.
     *
     * @return 이번에 닫았는가
     */
    private boolean closeAgain(Entry entry) {
        if (entry.unclosed == null || !entry.retainedAt.plus(LIFETIME).isAfter(clock.instant())) {
            return false;
        }
        try {
            if (screens.clearAndClose(entry.browserKey, entry.unclosed)) {
                entry.unclosed = null;
                return true;
            }
        } catch (RuntimeException ex) {
            log.warn("simple auth tab close retry failed kind={}", ex.getClass().getSimpleName());
        }
        return false;
    }


    /** 저장값을 쓴 요청의 끝을 기록한다. 기록이 실패해도 인증 탭 정리와 잠금 놓기가 이어지게 던지지 않는다. */
    private void recordEnd(Entry entry, WorkLogResult result) {
        if (!entry.usedSaved) {
            return;
        }
        boolean done = result == WorkLogResult.DONE;
        try {
            identities.record(entry.userId, done ? SavedLoginEvent.USED : SavedLoginEvent.FAILED, done ? null : SavedLoginReason.TIMEOUT);
            Optional.ofNullable(entry.workLogId).ifPresent(id -> workLogs.finished(id, result));
        } catch (RuntimeException ex) {
            log.warn("saved identity end record failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private void finishSaved(Entry entry, boolean usedSaved, Optional<SavedIdentityOpened> opened, boolean done) {
        if (usedSaved) {
            identities.record(entry.userId, done ? SavedLoginEvent.USED : SavedLoginEvent.FAILED, done ? null : SavedLoginReason.NEEDS_HUMAN);
        }
        opened.ifPresent(saved -> workLogs.finished(saved.workLogId(), done ? WorkLogResult.DONE : WorkLogResult.FAILED));
    }


    /**
     * 인증 탭의 잠금을 놓는다. {@code close} 면 먼저 칸을 비우고 탭을 닫고, 아니면 이어 쓸 수 있게 일반 탭으로 바꾼다. 던지지 않는다.
     *
     * @return 탭이 닫힌 것을 확인했는가. {@code close} 가 아니면 거짓이다
     */
    private boolean release(BrowserKey browserKey, LoginTab tab, boolean close) {
        boolean closed = false;
        try {
            if (close) {
                closed = screens.clearAndClose(browserKey, tab);
                if (!closed) {
                    log.warn("simple auth tab close not confirmed");
                }
            } else {
                screens.backToWork(browserKey, tab);
            }
        } catch (RuntimeException ex) {
            log.warn("simple auth tab end failed kind={}", ex.getClass().getSimpleName());
        } finally {
            tab.release().close();
        }
        return closed;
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
                // 사람이 카드를 보고 스스로 닫았다. 요청이 갔는지 몰라도 따로 알리지 않는다
                end(key, entry);
            }
            closeAgain(entry);
        } finally {
            entry.wipe();
            entry.lock.unlock();
        }
    }


    /**
     * 승인 기다림이 5분을 넘은 기록을 끝내고, 끝난 지 오래된 기록과 닫힌 표시를 뺀다. 닫지 못한 인증 탭은 카드가 차례를 쥘 수 있는
     * {@link #LIFETIME} 까지 다시 닫고, 닫았으면 브라우저 주인을 다시 읽게 한다. 브라우저 점검 간격으로 돈다.
     */
    @Scheduled(fixedDelayString = "${assistant.browser.sweep-interval}", initialDelayString = "${assistant.browser.sweep-interval}")
    public void expire() {
        Instant now = clock.instant();
        Set<Long> freed = new HashSet<>();
        entries.forEach((key, entry) -> {
            // 요청이 잠금을 쥔 동안에는 다음 점검에서 본다(rule-68)
            if (!entry.lock.tryLock()) {
                return;
            }
            try {
                if (entry.step == Step.APPROVAL && lapsed(entry, now)) {
                    expire(key, entry);
                } else if (entry.step != Step.APPROVAL && !unsure(entry) && entry.retainedAt.plus(LIFETIME).isBefore(now)) {
                    // 요청이 갔는지 모른 채 끝난 기록은 카드가 닫힐 때까지 둔다. 빼면 카드가 안내 없는 빈 입력으로 돌아가 다시 요청하게 된다
                    entries.remove(key, entry);
                } else if (closeAgain(entry)) {
                    freed.add(entry.userId);
                }
            } finally {
                entry.lock.unlock();
            }
        });
        // 차례 줄이 브라우저를 부를 수 있어 기록의 잠금을 모두 놓은 뒤에 알린다
        freed.forEach(this::ownerFreed);
        closed.values().removeIf(at -> at.plus(LIFETIME).isBefore(now));
        refusals.values().removeIf(refusal -> refusal.at().plus(LIFETIME).isBefore(now));
        unconfirmed.values().removeIf(at -> !at.plus(UNCONFIRMED_LIMIT).isAfter(now));
    }


    private void ownerFreed(Long userId) {
        try {
            events.publishEvent(new BrowserOwnerChanged(userId));
        } catch (RuntimeException ex) {
            log.warn("browser owner change after auth tab close failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private static boolean unsure(Entry entry) {
        return entry.requested != null && entry.requested.unsure();
    }


    /** 승인을 더 기다리지 않을 기록인가. 5분이 지났다. */
    private boolean lapsed(Entry entry, Instant now) {
        return entry.requestedAt.plus(APPROVAL_LIMIT).isBefore(now);
    }


    /**
     * 요청이 갔는지 모른 채 끝났고 인증 탭이 닫힌 것도 확인한 카드인가. 사람은 휴대폰만 확인하면 되므로 브라우저를 쓰지 않는다. 닫힌 것을 확인하지 못했으면 거짓이라
     * 카드가 보통 규칙대로 차례를 쥔다.
     */
    public boolean endedUnconfirmed(Long userId, UUID key) {
        return Optional.ofNullable(entries.get(key)).filter(entry -> Objects.equals(entry.userId, userId))
            .filter(entry -> entry.step == Step.EXPIRED && unsure(entry) && entry.unclosed == null).isPresent();
    }


    /** 화면을 다시 읽지 않고 마지막으로 알던 카드 상태다. 요청한 적이 없거나 주인이 다르면 빈 값이다. */
    public Optional<SimpleAuthCardState> known(Long userId, UUID key) {
        return Optional.ofNullable(entries.get(key)).filter(entry -> Objects.equals(entry.userId, userId)).map(this::state);
    }


    /** 사람이 이 카드에서 마지막으로 제출한 시각이다. */
    public Optional<Instant> humanActivityAt(BrowserKey browserKey, UUID key) {
        return Optional.ofNullable(entries.get(key)).filter(entry -> Objects.equals(entry.userId, browserKey.userId())).map(entry -> entry.humanActivityAt);
    }


    private SimpleAuthCardState state(Entry entry) {
        if (entry.step == Step.FORM) {
            return SimpleAuthAsks.form(entry.site, entry.plan, entry.missing, entry.appMissing, entry.savedSeen, identities.saving(entry.userId),
                entry.notice);
        }
        return new SimpleAuthCardState(entry.site, LoginSites.name(entry.site), entry.step, List.of(), List.of(), entry.app, entry.usedSaved, false, entry.notice,
            entry.plan.savesOnly() ? true : null,
            entry.step == Step.SCREEN ? entry.stuckTab : null);
    }


    private static ApiException closedCard() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this simple auth card is closed");
    }
}

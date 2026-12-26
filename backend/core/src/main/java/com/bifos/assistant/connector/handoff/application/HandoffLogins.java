package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.login.application.dto.LoginWays;
import com.bifos.assistant.browser.login.domain.type.WayKind;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.BrowserLogins;
import com.bifos.assistant.browser.login.application.LoginApprovals;
import com.bifos.assistant.browser.login.application.LoginCardFollow;
import com.bifos.assistant.browser.login.application.ProviderLogins;
import com.bifos.assistant.browser.login.application.ReloginGate;
import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.application.port.LoginCardSignals;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthCardState;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthUnconfirmed;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.application.HandoffLoginDisplays;
import com.bifos.assistant.connector.action.application.HandoffOpenings;
import com.bifos.assistant.connector.action.application.dto.HandoffNotice;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.LoginCardDispatch;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.mcp.tool.login.application.dto.LoginMethodResult;
import com.bifos.assistant.mcp.tool.login.application.port.LoginMethodRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 로그인 카드의 칸 API 다(docs/features/browser/in-chat-login/design.md 의 「PR1 카드 API」, 설계 DECISION6). 주인의 대화에 있는 열린
 * {@code LOGIN} 넘기기이고 남긴 탭이 있을 때만 진행 기록({@link BrowserLogins})을 부른다. 아니면 남의 대화와 같은 응답이다. CDP 를 부르므로
 * 트랜잭션 밖에서 돈다. 간편인증 카드의 API(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」)도 여기서 받는다.
 *
 * <p>누르기가 카드를 접으면({@code WORKING}) 뒤 따라가기({@link LoginCardFollow})를 시작하고, 그 알림을 {@link LoginCardSignals} 로 받아 다시 펼친 카드를
 * 알리고 끝난 넘기기를 닫는다(in-chat-login 설계 「PR11 접힌 줄과 서버 단계」).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class HandoffLogins implements LoginCardSignals, LoginMethodRequests {

    /** 끝난 접힌 카드를 서버가 닫기 전에 기다리는 시간이다. 웹이 보고 있으면 1.5초 뒤 웹이 먼저 닫는다(설계 DECISION73). */
    static final Duration CLOSE_DELAY = Duration.ofSeconds(5);
    /** 대화에서 고른 방법이 카드에 나오기를 기다리는 상한과 다시 읽는 간격이다. 판단 한 번의 상한(30초)보다 조금 길다. */
    static final Duration METHOD_WAIT = Duration.ofSeconds(32);
    private static final String RELOGGING = "relogging";
    static final Duration METHOD_POLL = Duration.ofMillis(700);
    /** 읽는 동안 말한 방법을 고르려고 다시 기다리는 횟수다. 같은 화면의 판단은 세 번까지 다시 돈다. */
    private static final int WISH_ROUNDS = 3;
    static final String SIMPLE_AUTH_UNCONFIRMED = "간편인증 요청이 갔는지 확인하지 못했어요. 다시 부탁하기 전에 휴대폰에 온 인증 요청이 있는지 확인해 주세요";

    private final ConnectorHandoffRepository actions;
    private final BrowserLogins logins;
    private final ReloginGate gate;
    private final HandoffRelogins relogins;
    private final LoginApprovals approvals;
    private final ProviderLogins providers;
    private final HandoffLoginTurns turns;
    private final SimpleAuths simpleAuths;
    private final LoginCardFollow follow;
    private final HandoffButtons buttons;
    private final HandoffOpenings openings;
    private final ConversationNotices notices;
    private final AppUserRepository users;
    private final TransactionTemplate transactions;
    private final BackgroundTasks tasks;
    private final CardBrowserKeys keys;
    private final HandoffLoginDisplays displays;
    /** 원격 화면의 「다 했어요」 가 도는 자리다. */
    private final LoginFinishes finishes = new LoginFinishes();
    /** 화면을 읽는 동안 대화에서 말한 방법이다. 고르거나 버리면 빠지고, 다시 뜨면 없어진다. */
    private final Map<UUID, Object> wished = new ConcurrentHashMap<>();
    /** 테스트가 줄여 쓴다. */
    Duration methodWait = METHOD_WAIT;


    /** 카드의 지금 상태다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. */
    public LoginCardState view(CurrentUser user, Long conversationId, UUID handoffId) {
        ConnectorAction action = open(user, conversationId, handoffId);
        if (finishes.running(handoffId)) {
            // 「다 했어요」 를 처리하는 중이다. 잠금을 겨루지 않고 확인하는 중을 보인다
            return logins.finishing(keys.of(action), handoffId);
        }
        if (relogins.running(handoffId)) {
            // 저장한 로그인으로 다시 로그인하는 중이다. 카드는 칸 없이 안내만 보이고 웹이 되풀이해 읽는다
            return relogging();
        }
        // 판단은 그 넘기기를 낸 실행으로 돈다(설계 「PR8 판단 호출」)
        return logins.view(keys.of(action), handoffId, action.handoff().tab(), action.originExecutionId());
    }


    /** 다시 로그인 중인 카드다. 화면 단추는 작게 둔다. */
    private static LoginCardState relogging() {
        return new LoginCardState("", "", LoginStep.UNKNOWN, List.of(), RELOGGING, null).withScreen(LoginCardState.SECONDARY);
    }


    /** 받은 값을 사이트 칸에 넣고 제출한다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. 받은 값은 끝나면 지운다. */
    public LoginCardState submit(CurrentUser user, Long conversationId, UUID handoffId, LoginValues values) {
        ConnectorAction action;
        try {
            action = open(user, conversationId, handoffId);
        } catch (ApiException ex) {
            values.wipe();
            throw ex;
        }
        wished.remove(handoffId);
        if (!gate.enterCard(user.id())) {
            values.wipe();
            throw busy();
        }
        try {
            touch(action);
            return followed(action, logins.submit(keys.of(action), handoffId, action.handoff().tab(), values, action.originExecutionId()));
        } finally {
            values.wipe();
            gate.leaveCard(user.id());
        }
    }


    /** 카드 자리에 원격 화면을 연다. 화면으로 열 탭에 제출 감지를 건다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. */
    public LoginCardState screen(CurrentUser user, Long conversationId, UUID handoffId) {
        ConnectorAction action = open(user, conversationId, handoffId);
        String tab = action.handoff().tab();
        if (!gate.enterCard(user.id())) {
            throw busy();
        }
        try {
            touch(action);
            return logins.screen(keys.of(action), handoffId, tab, action.originExecutionId());
        } finally {
            gate.leaveCard(user.id());
        }
    }


    /**
     * 승인 카드의 단추를 누른다(설계 「PR6 카드 단추와 누르기」). 사람이 카드에서 누른 번호만 받는다. 저장한 로그인으로 다시 로그인하는 중이면 지금 상태다.
     * 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다.
     */
    public LoginCardState action(CurrentUser user, Long conversationId, UUID handoffId, String actionId) {
        ConnectorAction opened = open(user, conversationId, handoffId);
        wished.remove(handoffId);
        return followed(opened, card(user, handoffId, opened, () -> approvals.action(keys.of(opened), handoffId, opened.handoff().tab(), actionId)));
    }


    /** 시간이 지난 승인을 다시 요청한다(설계 「PR6 다시 요청」). 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. */
    public LoginCardState retry(CurrentUser user, Long conversationId, UUID handoffId) {
        ConnectorAction opened = open(user, conversationId, handoffId);
        wished.remove(handoffId);
        return followed(opened, card(user, handoffId, opened, () -> approvals.retry(keys.of(opened), handoffId, opened.handoff().tab())));
    }


    /** 카드에서 고른 간편 로그인 단추를 누른다(설계 「PR7 고른 단추와 새 탭, 팝업」). 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. */
    public LoginCardState method(CurrentUser user, Long conversationId, UUID handoffId, String choiceId) {
        wished.remove(handoffId);
        return pick(user, conversationId, handoffId, choiceId);
    }


    private LoginCardState pick(CurrentUser user, Long conversationId, UUID handoffId, String choiceId) {
        ConnectorAction opened = open(user, conversationId, handoffId);
        return followed(opened, card(user, handoffId, opened, () -> providers.method(keys.of(opened), handoffId, opened.handoff().tab(), choiceId)));
    }


    /**
     * 대화에서 말한 방법으로 카드를 바꾼다. 카드가 이미 그 방법을 보이면 아무것도 누르지 않고 지금 코드를 준다. 방법이 하나뿐인 카드에는 목록이 없으므로 목록보다 먼저
     * 본다. 간편 로그인을 따라가던 중처럼 목록이 접힌 카드에서는 첫 화면으로 돌아가 찾는다. 화면을 아직 읽는 중이면 말한 방법을 기억했다가 읽기가 끝나면 고른다.
     */
    @Override
    public LoginMethodResult choose(CurrentUser user, Long conversationId, UUID handoffId, WayKind kind) {
        // 새로 말한 방법이 앞서 말한 방법을 대신한다. 사람이 카드에서 고르거나 값을 내거나 단추를 누르면 이 표가 지워져 서버가 그 뒤로 누르지 않는다
        Object wish = new Object();
        wished.put(handoffId, wish);
        BooleanSupplier still = () -> wished.get(handoffId) == wish;
        boolean waiting = false;
        try {
            LoginMethodResult result = chosen(user, conversationId, handoffId, kind, still);
            waiting = result.status().equals(LoginMethodRequests.READING) && still.getAsBoolean();
            return result;
        } finally {
            if (waiting) {
                tasks.start("login-method-wish", () -> grant(user, conversationId, handoffId, kind, wish));
            } else {
                wished.remove(handoffId, wish);
            }
        }
    }


    /**
     * 카드를 읽고 고른다. 누르기가 다른 요청과 겹쳐 거절되면 아무것도 누르지 않은 것이므로, 상한까지 카드와 {@code still} 을 다시 확인하고 누른다.
     *
     * @param still 이 고르기가 아직 유효한가. 기다리는 사이 사람이 카드에서 골랐으면 거짓이고, 그러면 아무것도 누르지 않는다
     */
    private LoginMethodResult chosen(CurrentUser user, Long conversationId, UUID handoffId, WayKind kind, BooleanSupplier still) {
        long started = System.nanoTime();
        boolean refreshed = false;
        LoginCardState card = settled(user, conversationId, handoffId, () -> view(user, conversationId, handoffId));
        while (!reading(card)) {
            if (shows(card, kind)) {
                // 사람이 이 로그인을 이어 하고 있다. 로그인이 끝나면 비서가 이어 가게 카드를 다룬 때를 남긴다
                touch(open(user, conversationId, handoffId));
                return new LoginMethodResult(LoginMethodRequests.CHANGED, List.of(), code(card, kind));
            }
            LoginApproval approval = card.approval();
            // 시간이 지난 카드는 무엇을 보이던 것인지 알 수 없어 한 번 새로 받아 본 뒤, 말한 방법이 아니면 목록으로 찾는다
            boolean refresh = !refreshed && kind.onPhone() && approval != null && approval.expired() && approval.refresh() != null;
            LoginWays ways = card.ways();
            List<WayKind> offered = ways == null ? List.of() : ways.options().stream().map(LoginWays.Option::kind).distinct().toList();
            if (!refresh && (ways == null || !offered.contains(kind) && (!offered.isEmpty() || ways.back() == null))) {
                return new LoginMethodResult(LoginMethodRequests.NOT_OFFERED, offered, null);
            }
            if (!still.getAsBoolean()) {
                return new LoginMethodResult(LoginMethodRequests.PERSON_CHOSE, offered, null);
            }
            Optional<LoginCardState> pressed = pressed(user, conversationId, handoffId, refresh ? approval.refresh() : LoginWays.choiceId(kind));
            if (pressed.isEmpty()) {
                if (System.nanoTime() - started >= methodWait.toNanos() || !pause()) {
                    break;
                }
                card = settled(user, conversationId, handoffId, () -> view(user, conversationId, handoffId));
                continue;
            }
            card = settled(user, conversationId, handoffId, pressed::get);
            if (refresh) {
                refreshed = true;
            } else if (!reading(card)) {
                boolean missing = card.unpressed() != null || card.step() == LoginStep.METHOD;
                return new LoginMethodResult(missing ? LoginMethodRequests.NOT_SHOWN : LoginMethodRequests.CHANGED, offered, missing ? null : code(card, kind));
            }
        }
        return LoginMethodResult.of(LoginMethodRequests.READING);
    }


    /** 카드에서 고른다. 다른 요청이나 다시 로그인과 겹쳐 누르지 못했으면 빈 값이다. 닫힌 카드의 오류는 그대로 던진다. */
    private Optional<LoginCardState> pressed(CurrentUser user, Long conversationId, UUID handoffId, String choiceId) {
        try {
            return Optional.of(pick(user, conversationId, handoffId, choiceId)).filter(card -> !RELOGGING.equals(card.notice()));
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_LOGIN_BUSY) {
                return Optional.empty();
            }
            throw ex;
        }
    }


    private static boolean reading(LoginCardState card) {
        return card.step() == LoginStep.JUDGING || card.step() == LoginStep.WORKING || RELOGGING.equals(card.notice());
    }


    /** 카드가 이미 그 방법의 코드나 QR, 아이디 칸을 보이는가. */
    private static boolean shows(LoginCardState card, WayKind kind) {
        LoginApproval approval = card.approval();
        return switch (kind) {
            case CODE -> approval != null && approval.code() != null;
            case QR -> approval != null && approval.qr() != null;
            case ID -> card.fields().contains("username");
            case PROVIDER -> false;
        };
    }


    private static String code(LoginCardState card, WayKind kind) {
        return kind == WayKind.CODE && card.approval() != null ? card.approval().code() : null;
    }


    /** 화면을 읽는 동안 말한 방법을 읽기가 끝난 뒤 고른다. 그사이 사람이 카드에서 고르거나 다른 방법을 말했거나 카드가 닫혔으면 아무것도 하지 않는다. */
    private void grant(CurrentUser user, Long conversationId, UUID handoffId, WayKind kind, Object wish) {
        BooleanSupplier still = () -> wished.get(handoffId) == wish;
        try {
            for (int i = 0; i < WISH_ROUNDS && still.getAsBoolean(); i++) {
                String status = chosen(user, conversationId, handoffId, kind, still).status();
                if (!status.equals(LoginMethodRequests.READING)) {
                    log.info("login method wish ended kind={} status={}", kind.wire(), status);
                    return;
                }
            }
        } catch (RuntimeException ex) {
            log.info("login method wish dropped kind={} cause={}", kind.wire(), FailureCause.trace(ex));
        } finally {
            wished.remove(handoffId, wish);
        }
    }


    /** 카드를 읽는다. 웹의 읽기나 다른 요청이 같은 카드를 쥐고 있어 거절되면 오류 대신 아직 읽는 중으로 본다. 닫힌 카드의 오류는 그대로 던진다. */
    private static LoginCardState readingIfBusy(Supplier<LoginCardState> work) {
        try {
            return work.get();
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_LOGIN_BUSY) {
                return new LoginCardState("", "", LoginStep.JUDGING, List.of(), null, null);
            }
            throw ex;
        }
    }


    /** 다시 읽기 전에 잠깐 쉰다. 끊겼으면 거짓이다. */
    private static boolean pause() {
        try {
            Thread.sleep(METHOD_POLL.toMillis());
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        }
    }


    /** 먼저 할 일({@code first})을 하고, 화면을 읽는 중인 카드면 읽기가 끝나거나 {@link #METHOD_WAIT} 이 지날 때까지 다시 읽는다. */
    private LoginCardState settled(CurrentUser user, Long conversationId, UUID handoffId, Supplier<LoginCardState> first) {
        LoginCardState card = readingIfBusy(first);
        long started = System.nanoTime();
        while (reading(card) && System.nanoTime() - started < methodWait.toNanos()) {
            if (!pause()) {
                return card;
            }
            card = readingIfBusy(() -> view(user, conversationId, handoffId));
        }
        return card;
    }


    private LoginCardState card(CurrentUser user, UUID handoffId, ConnectorAction opened, Supplier<LoginCardState> work) {
        if (relogins.running(handoffId)) {
            return relogging();
        }
        if (!gate.enterCard(user.id())) {
            throw busy();
        }
        try {
            touch(opened);
            return work.get();
        } finally {
            gate.leaveCard(user.id());
        }
    }


    /** 누르기가 카드를 접었으면 뒤 따라가기를 시작한다. 받은 상태는 그대로 돌려준다. */
    private LoginCardState followed(ConnectorAction action, LoginCardState state) {
        if (state.step() == LoginStep.DONE && !state.asksAgain()) {
            // 값을 다시 받는 카드는 끝났다고 적지 않는다. 적으면 서버가 값을 받기 전에 카드를 닫는다
            turns.confirmed(action);
        }
        if (state.step() == LoginStep.WORKING) {
            follow.start(keys.of(action), action.publicId(), this);
        }
        return state;
    }


    /**
     * 접혔던 카드가 사람이 할 단계로 다시 펼쳐졌다. 그 넘기기의 알림을 한 건 더 내고, 사이트 거부나 글 없이 돌아온 카드면 그 대화에 정해 둔 문장의 알림 줄을 남긴다
     * (설계 「PR11 접힌 줄과 서버 단계」 의 포트와 알림 줄). 알림은 트랜잭션 안에서만 낼 수 있어 새 트랜잭션을 연다.
     */
    @Override
    public void reopened(UUID handoffId, BrowserKey browserKey, LoginCardState state) {
        LoginCardState shown = displays.decorate(browserKey.userId(), handoffId, state);
        String siteName = spokenSite(shown);
        transactions.executeWithoutResult(status -> actions.findByPublicId(handoffId)
            .filter(found -> Objects.equals(found.userId(), browserKey.userId()) && found.handoff() != null && found.handoff().closedAt() == null)
            .ifPresent(found -> {
                openings.renotify(found, HandoffNotice.of(siteName == null || siteName.isBlank() ? ControlPlaneActions.TITLE : siteName));
                noticeLine(shown.step(), siteName, shown.siteMessage()).ifPresent(text -> notices.post(found.conversationId(), text));
            }));
    }


    /**
     * 접혔던 카드의 로그인이 끝났다. {@link #CLOSE_DELAY} 뒤 그 넘기기가 아직 열려 있으면 웹의 마침과 같은 닫기로 닫아 맡긴 일을 이어 간다. 웹이 보고 있으면
     * 웹이 먼저 닫아 할 일이 없다. 끝날 때는 알리지 않는다(스펙 DECISION106).
     */
    @Override
    public void finished(UUID handoffId, BrowserKey browserKey) {
        actions.findByPublicId(handoffId).filter(found -> Objects.equals(found.userId(), browserKey.userId())).ifPresent(turns::confirmed);
        tasks.start("login-card-close", () -> {
            try {
                Thread.sleep(CLOSE_DELAY.toMillis());
                closeFinished(handoffId, browserKey.userId());
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException ex) {
                log.warn("finished login card close failed kind={}", ex.getClass().getSimpleName());
            }
        });
    }


    /** 끝난 넘기기가 아직 열려 있으면 그 주인으로 닫는다. 서버가 대신 닫는 돌려주기와 같은 입구라 처음 닫을 때만 이어 간다. */
    public void closeFinished(UUID handoffId, Long userId) {
        Optional<ConnectorAction> open = actions.findByPublicId(handoffId)
            .filter(found -> Objects.equals(found.userId(), userId) && found.handoff() != null && found.handoff().closedAt() == null);
        if (open.isEmpty()) {
            return;
        }
        // 막힘 표시는 로그인을 확인한 기록이 아니다. 막혔던 카드도 사람이 원격 화면에서 마치면 보통 카드처럼 닫는다
        String dispatch = open.get().loginDispatch();
        boolean recorded = dispatch != null && !LoginCardDispatch.BLOCKED.equals(dispatch);
        if (recorded && !turns.claimConfirmed(handoffId, userId)) {
            return;
        }
        try {
            users.findById(userId).map(found -> new CurrentUser(found.id(), found.email(), found.displayName(), found.groupId(), found.role()))
                .ifPresent(owner -> {
                    if (recorded) {
                        // 서버가 이미 확인해 적어 둔 마침이다. 그 뒤 옮겨 간 화면을 다시 묻지 않는다
                        buttons.closeConfirmed(owner, open.get());
                    } else {
                        buttons.closeForGiveBack(owner, open.get());
                    }
                });
        } finally {
            if (recorded) {
                turns.releaseConfirmed(handoffId, userId);
            }
        }
    }


    /** 다시 펼친 알림에 쓸 사이트 글이다. 공개 이름이나 이름표가 있으면 주소와 함께 적는다. */
    static String spokenSite(LoginCardState shown) {
        var provider = shown.provider();
        String published = provider == null ? shown.publicSiteName() : provider.publicSiteName();
        String name = provider == null ? shown.siteName() : provider.siteName();
        String preferred = published == null || published.isBlank() ? name : published;
        String address = provider == null || provider.site() == null ? shown.site() : provider.site();
        return LoginSites.withAddress(preferred, address);
    }


    /**
     * 다시 펼친 카드의 알림 줄이다. 사이트 거부({@code REJECTED})만 남긴다. 글은 Control Plane 이 정해 둔 문장이고 사이트
     * 문구는 넣은 값으로 가린 글이다(설계 「PR11 접힌 줄과 서버 단계」 의 알림 줄 표).
     */
    static Optional<String> noticeLine(LoginStep step, String siteName, String siteMessage) {
        if (step == LoginStep.REJECTED) {
            String reason = siteMessage == null || siteMessage.isBlank() ? "" : "(" + siteMessage + ")";
            String name = siteName == null ? "" : siteName;
            return Optional.of(name + " 사이트가 로그인을 받지 않았어요" + reason + ". 화면에서 직접 로그인해 주세요");
        }
        return Optional.empty();
    }


    /** 그 브라우저에서 저장한 로그인으로 다시 로그인하는 중이다(스펙 REQ12). */
    private static ApiException busy() {
        return new ApiException(ErrorCode.BROWSER_LOGIN_BUSY, "a saved login is being used");
    }


    /**
     * 사람이 원격 화면에서 로그인을 마쳤다. 넘기기마다 한 번만 처리하고, 처리하는 동안 다시 누르면 같은 답을 기다린다. {@link LoginFinishes#WAIT} 안에 끝나지
     * 않으면 거절하지 않고 확인하는 중({@code WORKING})을 돌려주며, 뒤에 끝을 보면 접힌 카드의 끝처럼 넘기기를 닫아 맡긴 일을 이어 간다. 대화가 주인의 것인지는
     * 부르는 쪽이 이미 확인했다.
     */
    public LoginCardState done(CurrentUser user, Long conversationId, UUID handoffId) {
        return done(user, conversationId, handoffId, LoginFinishes.WAIT);
    }


    LoginCardState done(CurrentUser user, Long conversationId, UUID handoffId, Duration wait) {
        ConnectorAction opened = open(user, conversationId, handoffId);
        BrowserKey browserKey = keys.of(opened);
        return finishes.join(tasks, handoffId, wait, () -> card(user, handoffId, opened, () -> logins.done(browserKey, handoffId)),
            () -> logins.markNotDone(browserKey, handoffId), (state, failure) -> lateDone(handoffId, browserKey, state, failure)).orElseGet(() -> logins.finishing(browserKey, handoffId));
    }


    /**
     * 기다리다 돌아간 요청이 있는 「다 했어요」 의 확인이 끝났다. 로그인이 끝났으면 접힌 카드의 끝처럼 넘기기를 닫고, 끝나지 않았거나 확인이 실패했으면 다시 펼친
     * 카드로 알린다. 웹은 원격 화면을 이미 접었고 사람이 대화를 떠났을 수 있다.
     *
     * @param state 확인의 답. 실패했으면 null 이다
     * @param failure 확인이 던진 것. 끝까지 돌았으면 null 이다
     */
    private void lateDone(UUID handoffId, BrowserKey browserKey, LoginCardState state, Throwable failure) {
        try {
            if (failure != null) {
                log.warn("login card done failed late kind={}", failure instanceof ApiException api ? api.code() : failure.getClass().getSimpleName());
                reopened(handoffId, browserKey, new LoginCardState("", "", LoginStep.UNKNOWN, List.of(), null, null));
            } else if (LoginFinishes.ended(state)) {
                finished(handoffId, browserKey);
            } else {
                reopened(handoffId, browserKey, state);
            }
        } catch (RuntimeException ex) {
            log.warn("login card late done notice failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private ConnectorAction open(CurrentUser user, Long conversationId, UUID handoffId) {
        return actions.findByPublicId(handoffId)
            .filter(found -> Objects.equals(found.userId(), user.id()) && Objects.equals(found.conversationId(), conversationId))
            .filter(found -> found.handoff() != null && found.handoff().need() == HandoffNeed.LOGIN && found.handoff().closedAt() == null
                && found.handoff().tab() != null)
            .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist"));
    }


    /** 카드 수명이 끝났거나 다른 요청이 먼저 닫았으면 원격 입력을 보내지 않는다. */
    private void touch(ConnectorAction action) {
        if (!turns.touched(action)) {
            throw notFound();
        }
    }


    /** 간편인증 카드의 지금 상태다. 열린 {@code SIMPLE_AUTH} 넘기기일 때만 읽는다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다. */
    public SimpleAuthCardState simpleAuthView(CurrentUser user, Long conversationId, UUID handoffId) {
        ConnectorAction action = openSimpleAuth(user, conversationId, handoffId);
        SimpleAuthPlan plan = plan(action);
        return simpleAuths.view(keys.of(action), handoffId, site(plan), plan);
    }


    /**
     * 받은 값으로 간편인증을 요청한다. 넣고 누를 요소는 넘기기 줄의 암호문 인자에서 읽는다. 받은 값은 끝나면 지운다. 사람이 카드에서 한 요청이라 저장한 본인
     * 정보를 꺼내는 실행이 없다. 대화가 주인의 것인지는 부르는 쪽이 이미 확인했다.
     */
    public SimpleAuthCardState simpleAuthSubmit(CurrentUser user, Long conversationId, UUID handoffId, SimpleAuthValues values) {
        ConnectorAction action;
        SimpleAuthPlan plan;
        try {
            action = openSimpleAuth(user, conversationId, handoffId);
            plan = plan(action);
        } catch (ApiException ex) {
            values.wipe();
            throw ex;
        }
        if (!gate.enterCard(user.id())) {
            values.wipe();
            throw busy();
        }
        try {
            return simpleAuths.submit(keys.of(action), handoffId, site(plan), plan, action.handoff().tab(), values, null);
        } finally {
            gate.leaveCard(user.id());
        }
    }


    /** 응답을 잃은 간편인증 요청이 갔는지 끝까지 몰랐다. 요청이 두 번 가지 않게, 다시 부탁하기 전에 휴대폰을 확인하라고 그 대화에 알린다. */
    @EventListener
    public void onSimpleAuthUnconfirmed(SimpleAuthUnconfirmed event) {
        actions.findByPublicId(event.handoffId()).filter(found -> found.conversationId() != null)
            .ifPresent(found -> notices.post(found.conversationId(), SIMPLE_AUTH_UNCONFIRMED));
    }


    private ConnectorAction openSimpleAuth(CurrentUser user, Long conversationId, UUID handoffId) {
        return actions.findByPublicId(handoffId)
            .filter(found -> Objects.equals(found.userId(), user.id()) && Objects.equals(found.conversationId(), conversationId))
            .filter(found -> found.handoff() != null && found.handoff().need() == HandoffNeed.SIMPLE_AUTH && found.handoff().closedAt() == null
                && found.handoff().tab() != null && ControlPlaneActions.owns(found))
            .orElseThrow(HandoffLogins::notFound);
    }


    private static SimpleAuthPlan plan(ConnectorAction action) {
        // 풀리고 저장 해시와 맞는 인자만 쓴다. 넣고 누를 요소가 판정 때와 같아야 한다
        return action.executableArgs().flatMap(SimpleAuthPlan::parse).orElseThrow(HandoffLogins::notFound);
    }


    private static String site(SimpleAuthPlan plan) {
        return LoginSites.site(plan.host()).orElse(plan.host());
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
    }


    /**
     * 원격 화면의 「다 했어요」 를 넘기기마다 하나만 돌리는 자리다(docs/features/browser/in-chat-login/design.md 의 「다 했어요를 한 번만 처리한다」). 마침은
     * 요청 밖에서 돌고, 도는 동안 다시 누른 요청은 새로 시작하지 않고 같은 답을 기다린다. 기다리는 상한을 넘긴 요청은 빈 값을 받고, 마침이 끝나거나
     * 실패하면 {@code late} 가 그 결과를 받는다.
     */
    private static final class LoginFinishes {

        /** 한 요청이 마침을 기다리는 상한이다. 보통 판단(6초에서 10초)은 이 안에 끝나고, 넘으면 카드가 확인하는 중을 보인다. */
        static final Duration WAIT = Duration.ofSeconds(15);

        private final Map<UUID, Finish> running = new ConcurrentHashMap<>();


        /** 도는 마침 하나다. {@code late} 는 기다리다 돌아간 요청이 있는지다. */
        private record Finish(CompletableFuture<LoginCardState> answer, AtomicBoolean late) {
        }


        /** 그 넘기기의 마침이 도는가. */
        boolean running(UUID key) {
            return running.containsKey(key);
        }


        /**
         * 그 넘기기의 마침을 시작하거나 이미 도는 마침에 붙어 답을 기다린다. 마침이 던진 예외는 그대로 던진다.
         *
         * @param unfinished 기다리다 돌아간 요청이 있고 로그인이 끝나지 않았거나 마침이 실패했을 때, 다음 카드 읽기가 마침이 끝난 것을 보기 전에 부른다
         * @param late 기다리다 돌아간 요청이 있을 때 끝난 답이나 던진 것을 받는다
         * @return 마침의 답. {@code wait} 안에 끝나지 않았으면 빈 값이고 마침은 계속 돈다
         */
        Optional<LoginCardState> join(BackgroundTasks tasks, UUID key, Duration wait, Supplier<LoginCardState> work, Runnable unfinished,
            BiConsumer<LoginCardState, Throwable> late) {
            Finish mine = new Finish(new CompletableFuture<>(), new AtomicBoolean());
            Finish shared = running.putIfAbsent(key, mine);
            if (shared == null) {
                shared = mine;
                try {
                    tasks.start("login-card-done", () -> run(key, mine, work, unfinished, late));
                } catch (RuntimeException ex) {
                    running.remove(key, mine);
                    mine.answer().completeExceptionally(ex);
                }
            }
            return await(shared, wait);
        }


        /** 로그인이 끝난 답인가. 값을 다시 넣어 달라는 끝은 사람이 카드에서 저장하거나 그만둬야 닫으므로 아니다. */
        static boolean ended(LoginCardState state) {
            return state.step() == LoginStep.DONE && !"reenter".equals(state.notice());
        }


        private void run(UUID key, Finish finish, Supplier<LoginCardState> work, Runnable unfinished, BiConsumer<LoginCardState, Throwable> late) {
            LoginCardState state = null;
            Throwable failure = null;
            try {
                state = work.get();
            } catch (RuntimeException | Error ex) {
                failure = ex;
            }
            // 끝이 아니라는 표시는 자리를 비우기 전에 남긴다. 비운 뒤에 남기면 그 사이의 카드 읽기가 안내 없는 카드를 보인다
            boolean open = failure != null || state.step() != LoginStep.DONE;
            boolean marked = open && finish.late().get();
            if (marked) {
                unfinished.run();
            }
            // 답을 채우기 전에 자리를 비운다. 답을 받은 웹의 다음 읽기가 확인하는 중을 다시 받지 않게 한다
            running.remove(key, finish);
            if (failure != null) {
                finish.answer().completeExceptionally(failure);
            } else {
                finish.answer().complete(state);
            }
            if (finish.late().get()) {
                if (open && !marked) {
                    unfinished.run();
                }
                late.accept(state, failure);
            }
        }


        private static Optional<LoginCardState> await(Finish finish, Duration wait) {
            try {
                return Optional.of(finish.answer().get(wait.toMillis(), TimeUnit.MILLISECONDS));
            } catch (TimeoutException ex) {
                finish.late().set(true);
                // 표시를 남기기 직전에 끝났으면 마침이 표시를 못 봤을 수 있다. 이미 있는 답은 이 요청이 받는다
                return finish.answer().isDone() ? await(finish, Duration.ZERO) : Optional.empty();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                finish.late().set(true);
                return Optional.empty();
            } catch (ExecutionException ex) {
                if (ex.getCause() instanceof RuntimeException failure) {
                    throw failure;
                }
                throw new IllegalStateException("login finish failed", ex.getCause());
            }
        }
    }
}

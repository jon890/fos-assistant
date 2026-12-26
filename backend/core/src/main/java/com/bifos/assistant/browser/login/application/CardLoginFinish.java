package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import com.bifos.assistant.browser.login.domain.type.LoginProof;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.FailureCause;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 카드 로그인이 끝난 것을 서버가 확인했는지 본다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 도구」 의 3). 진행 기록이 끝(저장
 * 포함)을 보았거나 판정이 끝 단계였을 때만 참이다. 원격 화면에서 값 없이 마쳤거나 승인을 기다리면 거짓이라, 로그인 상태를 확인하지 못하면 연결됐다고 말하지 않는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class CardLoginFinish {

    private final BrowserLogins logins;
    private final LoginJudging judging;


    /**
     * 사람이 「로그인을 마쳤어요」 를 눌렀다. 카드가 보던 화면을 새로 판단해 끝일 때만 지나가고, 아니면 카드와 로그인 탭을 그대로 둔 채 거절한다. 판단이 휴대폰 승인이나
     * 값 칸을 보았으면 {@code BROWSER_LOGIN_NOT_DONE}, 로그인됐는지 모르면 {@code BROWSER_LOGIN_UNCONFIRMED} 다. 뒤의 것이면 사람이 그대로 이어서 하기를 고를
     * 수 있다({@link #continueUnconfirmed}, docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 끝이면 받은 값의 저장을 확정하고 기억한 작업
     * 주소로 돌아간다. 작업 탭을 다시 열어 판단을 뒤집지 않는다.
     *
     * <p>경우마다의 답은 docs/features/browser/in-chat-login/design.md 의 「마침 단추의 화면 확인」 표가 갖는다. 잠금을 얻은 뒤의 진행 기록으로만 정하므로, 앞의
     * 카드 읽기가 바쁨으로 끝나도 답이 같다.
     *
     * @param stuckTab 넘기기가 남긴 탭. 없으면 null
     * @param origin 그 넘기기를 낸 실행. 판단을 그 실행으로 돌린다. 없으면 판단하지 않는다
     * @param stuckGone 넘기기가 남긴 탭이 닫혔는가. 닫혔으면 확인할 화면이 없어 확인하지 못한 채 지나간다
     * @return 지나갔을 때 로그인됐는지를 무엇으로 아는가. 값 칸을 보인 카드가 아닌데 진행 기록이나 볼 화면이 없으면 {@code UNCONFIRMED} 다
     * @throws ApiException 앞선 판단이 {@link LoginEntry#CLOSE_WAIT} 안에 끝나지 않으면 {@code BROWSER_LOGIN_BUSY}
     */
    public LoginProof confirmApproval(BrowserKey browserKey, UUID key, String stuckTab, Long origin, BooleanSupplier stuckGone) {
        LoginStep shown = stuckTab != null && origin != null ? prepare(browserKey, key, stuckTab, origin) : null;
        LoginEntry entry = logins.entry(browserKey, key).orElse(null);
        if (entry == null) {
            return withoutScreen(shown, stuckTab, stuckGone);
        }
        if (entry.finished) {
            return LoginProof.CONFIRMED;
        }
        if (!entry.lockSettled(LoginEntry.CLOSE_WAIT)) {
            log.info("card login finish refused site={} reason=busy", entry.site);
            throw BrowserLogins.busy();
        }
        try {
            // 앞서 이어서 하기를 골랐지만 카드가 닫히지 않았을 수 있다. 다시 확인하는 길에서는 그 표시를 쓰지 않는다
            entry.trusted = false;
            if (entry.finished || entry.reenter || entry.unsaved) {
                // 값을 다시 받거나 저장 없이 마친 기록은 판단이 끝을 본 뒤에만 생긴다
                return LoginProof.CONFIRMED;
            }
            if (entry.ended) {
                return LoginProof.UNCONFIRMED;
            }
            if (entry.tab != null) {
                if (returnedWithoutValues(entry) || entry.unconfirmed()) {
                    requireDone(entry, logins.confirmApproval(entry).orElse(null));
                    return LoginProof.CONFIRMED;
                }
                return withoutScreen(entry.step, stuckTab, stuckGone);
            }
            if (returnedWithoutValues(entry)) {
                throw notDone(entry, "provider returned without site credentials");
            }
            if (stuckTab == null || LoginEntry.asksValues(entry.stuckStep) || stuckGone.getAsBoolean()) {
                return withoutScreen(entry.stuckStep, stuckTab, stuckGone);
            }
            judging.forgetUnfinished(entry, stuckTab);
            requireDone(entry, judging.statusOn(entry, stuckTab).orElse(null));
            return LoginProof.CONFIRMED;
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 사이트가 막은 카드를 사람이 마쳤다고 했고 {@link #confirmApproval} 이 화면을 보지 않고 그 말을 믿었다. 막힘은 서버가 확인한 로그인으로만 풀리므로 지금 화면을 한
     * 번 판단한다. "판단 전" 카드는 진행 기록이 없어 그 표시를 빼고 기록을 만든다. 로그인되지 않았거나 판단하지 못해도 거절하지 않는다.
     *
     * @return 지금 화면이 로그인된 화면이면 참. 카드의 사이트인지는 {@link #doneSite} 로 따로 본다
     */
    public boolean confirmBlocked(BrowserKey browserKey, UUID key, String stuckTab, Long origin) {
        if (stuckTab == null || origin == null) {
            return false;
        }
        // 표시를 뺀 카드는 아래의 읽기가 새로 판단하므로 같은 화면을 두 번 묻지 않는다
        boolean judgedNow = logins.takeUnjudged(browserKey, key);
        prepare(browserKey, key, stuckTab, origin);
        LoginEntry entry = logins.entry(browserKey, key).orElse(null);
        if (entry == null || !entry.lockSettled(LoginEntry.CLOSE_WAIT)) {
            return false;
        }
        try {
            if (entry.finished || entry.ended) {
                return entry.finished;
            }
            if (entry.tab != null) {
                return logins.confirmApproval(entry).filter(JudgeStatus.DONE::equals).isPresent();
            }
            if (!judgedNow) {
                judging.forgetUnfinished(entry, stuckTab);
            }
            return judging.statusOn(entry, stuckTab).filter(JudgeStatus.DONE::equals).isPresent();
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 그 카드가 확인한 로그인의 사이트다. 로그인 탭이 있으면 탭을 열 때의 사이트다. 간편 로그인으로 화면의 도메인이 바뀌어도 그대로다. 로그인 탭이 없으면 비서가
     * 보던 탭에서 끝을 본 화면의 등록 도메인이다. 진행 기록이나 끝을 본 화면이 없으면 비어 있다.
     */
    public Optional<String> doneSite(BrowserKey browserKey, UUID key) {
        return logins.entry(browserKey, key).flatMap(entry -> entry.tab != null ? Optional.of(entry.site).filter(site -> !site.isBlank())
            : Optional.ofNullable(entry.doneScreen).flatMap(screen -> LoginSites.urlSite(screen.url())));
    }


    /** 화면을 판단하지 않고 지나가는 카드다. 값 칸을 보였을 때만 사람의 말을 믿고, 비서가 보던 탭이 닫혔으면 그 말을 받쳐 줄 화면이 없어 믿지 않는다. */
    private static LoginProof withoutScreen(LoginStep shown, String stuckTab, BooleanSupplier stuckGone) {
        return LoginEntry.asksValues(shown) && (stuckTab == null || !stuckGone.getAsBoolean()) ? LoginProof.TRUSTED : LoginProof.UNCONFIRMED;
    }


    /**
     * 카드를 한 번 읽어 진행 기록을 맞춘다. 기록이 없으면(Control Plane 이 다시 뜬 뒤 등) 만들고, 그사이 끝난 로그인은 끝으로 바뀐다. 읽지 못해도 이어서 기록으로
     * 정한다.
     *
     * @return 카드가 보인 단계. 읽지 못했으면 null
     */
    private LoginStep prepare(BrowserKey browserKey, UUID key, String stuckTab, Long origin) {
        try {
            LoginStep shown = logins.view(browserKey, key, stuckTab, origin).step();
            if (!LoginEntry.asksValues(shown) && logins.entry(browserKey, key).isEmpty() && logins.takeUnjudged(browserKey, key)) {
                // "판단 전" 카드인데 앞서 본 사람 확인 화면이라 값 칸이 없다. 기록이 없으면 확인할 수 없으므로 지금처럼 판단하는 카드로 다시 읽는다
                return logins.view(browserKey, key, stuckTab, origin).step();
            }
            return shown;
        } catch (ApiException ex) {
            log.debug("card login view before finish skipped code={}", ex.code());
            return null;
        }
    }


    /** 간편 로그인이 사이트의 값을 받지 않은 채 원래 사이트로 돌아왔는가. 값 입력 없이 끝나는 단계일 수 있어 값 칸을 보여도 지금 화면을 다시 판단한다. */
    private static boolean returnedWithoutValues(LoginEntry entry) {
        return entry.provider != null && entry.provider.returned != null && entry.submits <= entry.provider.accountSubmits && entry.step != LoginStep.DONE;
    }


    /**
     * 판단이 로그인됐는지 확인하지 못한 카드에서 사람이 그대로 이어서 하기를 골랐다. 카드를 닫을 때 다시 판단하거나 받은 값을 저장하지 않게 표시한다. 로그인이 확인된 것은
     * 아니므로 {@link #loggedIn} 은 거짓 그대로다.
     *
     * @return 그사이 로그인이 확인돼 끝났으면 참. 부르는 쪽은 확인된 마침으로 다룬다
     * @throws ApiException 앞선 판단이 {@link LoginEntry#CLOSE_WAIT} 안에 끝나지 않으면 {@code BROWSER_LOGIN_BUSY}
     */
    public boolean continueUnconfirmed(BrowserKey browserKey, UUID key) {
        LoginEntry entry = logins.entry(browserKey, key).orElse(null);
        if (entry == null) {
            return false;
        }
        if (!entry.lockSettled(LoginEntry.CLOSE_WAIT)) {
            throw BrowserLogins.busy();
        }
        try {
            if (entry.finished) {
                return true;
            }
            entry.trusted = true;
            log.info("card login continued without confirmation site={} step={}", entry.site, entry.step);
            return false;
        } finally {
            entry.lock.unlock();
        }
    }


    /** 새로 판단한 답이 끝이 아니면 거절한다. 판단하지 못했으면 null 이다. */
    private static void requireDone(LoginEntry entry, JudgeStatus status) {
        if (status == JudgeStatus.DONE) {
            return;
        }
        boolean waiting = status == JudgeStatus.HUMAN && !entry.unclearHuman;
        if (waiting || status == JudgeStatus.NEEDS_VALUES || status == JudgeStatus.WRONG_VALUES) {
            throw notDone(entry, "login step remains");
        }
        throw unconfirmed(entry, status);
    }


    /** 로그인됐는지 알 수 없어 거절한다. 사람이 그대로 이어서 하기를 고를 수 있다. */
    private static ApiException unconfirmed(LoginEntry entry, JudgeStatus status) {
        log.info("card login finish refused site={} reason=unconfirmed step={} status={}", entry.site, entry.step, status);
        return new ApiException(ErrorCode.BROWSER_LOGIN_UNCONFIRMED, "the login could not be confirmed");
    }


    /** 마침을 거절한다. 거절 까닭을 남긴다. 주소와 화면 글, 받은 값은 남기지 않는다. */
    private static ApiException notDone(LoginEntry entry, String reason) {
        log.info("card login finish refused site={} reason={} step={}", entry.site, reason, entry.step);
        return new ApiException(ErrorCode.BROWSER_LOGIN_NOT_DONE, "the login is not finished yet");
    }


    /**
     * 그 넘기기의 카드 로그인 기록을 지금 끝낸다. 로그인 탭을 닫고 로그인 잠금을 놓는다. 닫기 뒤에 예약된 끝내기가 한 번 더 불러도 기록이 없어 아무것도 하지 않는다.
     * 잠금이 남은 채 브라우저를 쓰는 확인 도구를 부르면 {@code BROWSER_LOGIN_BUSY} 로 거절되므로, 확인 전에 부른다.
     */
    public void release(UUID key, boolean done) {
        logins.end(key, done);
    }


    /** 카드를 닫지 않고 로그인 탭과 잠금만 놓는다. 그 카드로 다시 로그인할 수 있다. */
    public void setAside(UUID key) {
        logins.setAside(key);
    }


    /** 그 주인의 그 넘기기에서 로그인하던 사이트다. 진행 기록이 없거나 아직 사이트를 모르면 빈 값이다. */
    public Optional<String> site(BrowserKey browserKey, UUID key) {
        return logins.site(browserKey, key);
    }


    /** 그 주인의 그 넘기기에서 사이트가 로그인을 막았다고 판단한 기록이 있는가. 진행 기록이 없거나 다른 사용자면 거짓이다. */
    public boolean siteBlocked(BrowserKey browserKey, UUID key) {
        return logins.entry(browserKey, key).filter(entry -> entry.siteBlocked.get()).isPresent();
    }


    /** 그 주인의 그 넘기기 카드 로그인이 끝났는가. 진행 기록이 없거나 다른 사용자면 거짓이다. */
    public boolean loggedIn(BrowserKey browserKey, UUID key) {
        return logins.entry(browserKey, key).filter(entry -> entry.finished || entry.step == LoginStep.DONE).isPresent();
    }


    /** 로그인은 끝났지만 저장할 아이디와 비밀번호를 카드에 다시 넣어 달라고 기다리는가. 사람이 넣거나 마칠 때까지 끝나지 않는다. */
    public boolean awaitsReentry(BrowserKey browserKey, UUID key) {
        return logins.entry(browserKey, key).filter(entry -> !entry.ended && !entry.finished && entry.reenter && entry.pressedKind == null).isPresent();
    }


    /**
     * 카드나 원격 화면에서 아이디나 비밀번호를 낸 뒤 휴대폰이나 앱의 승인처럼 사람이 할 일을 기다리는가. 값을 내지 않은 채 앱에 넣을 코드만 보인 화면과, 승인 시간이 지난 화면은 아니다. 그런
     * 화면은 새로 열어야 이어 갈 수 있다.
     */
    public boolean awaitsApproval(BrowserKey browserKey, UUID key) {
        return logins.entry(browserKey, key).filter(entry -> !entry.ended && entry.pendingApproval() && entry.pressedKind == null
            && entry.valuesSubmitted() && !expired(entry)).isPresent();
    }


    private static boolean expired(LoginEntry entry) {
        JudgeSlot.Result shown = entry.shown;
        return shown != null && shown.judgment() != null && shown.judgment().expired();
    }


    /**
     * 사람이 할 일을 기다리는 카드의 지금 화면을 판단한다. 휴대폰에서 이미 승인했으면 로그인을 끝내고 참을 돌려준다. 그런 카드가 아니거나 판단하지 못하면 거짓이다.
     */
    boolean confirmPending(BrowserKey browserKey, UUID key) {
        LoginEntry entry = logins.entry(browserKey, key).filter(LoginEntry::pendingApproval).orElse(null);
        if (entry == null || !entry.lockSettled(LoginEntry.CLOSE_WAIT)) {
            return false;
        }
        try {
            return entry.finished || !entry.ended && entry.pendingApproval() && logins.confirmApproval(entry).filter(JudgeStatus.DONE::equals).isPresent();
        } catch (RuntimeException ex) {
            log.warn("card login pending confirm failed cause={}", FailureCause.trace(ex));
            return false;
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 열린 카드의 화면이 지금은 로그인된 화면인가. 사람이 휴대폰 앱에서만 로그인하면 카드에 낸 값이 없어 서버가 끝을 모르므로 그 화면을 판단한다. 화면이 그대로면 앞선 판단을 다시
     * 쓴다. 판단하지 못하거나, 판단 없이 아이디와 비밀번호 칸을 보인 카드면 거짓이다.
     *
     * @param stuckTab 넘기기가 남긴 탭. 로그인 탭이 따로 없으면 이 탭을 본다
     * @param origin 그 넘기기를 낸 실행. 판단을 그 실행으로 돌린다
     */
    public boolean confirmShown(BrowserKey browserKey, UUID key, String stuckTab, Long origin) {
        if (logins.entry(browserKey, key).filter(entry -> entry.tab != null).isPresent()) {
            return confirmPending(browserKey, key);
        }
        if (stuckTab == null || origin == null || logins.isUnjudged(key)) {
            return false;
        }
        if (logins.entry(browserKey, key).isEmpty()) {
            prepare(browserKey, key, stuckTab, origin);
        }
        LoginEntry entry = logins.entry(browserKey, key).orElse(null);
        if (entry == null || !entry.lockSettled(LoginEntry.CLOSE_WAIT)) {
            return false;
        }
        try {
            return entry.finished
                || !entry.ended && entry.tab == null && judging.statusOn(entry, stuckTab).filter(JudgeStatus.DONE::equals).isPresent();
        } catch (RuntimeException ex) {
            log.warn("card login screen confirm failed cause={}", FailureCause.trace(ex));
            return false;
        } finally {
            entry.lock.unlock();
        }
    }


    /** 사람이 카드에서 값을 내 카드가 접혔고, 서버가 그 결과를 따라가는 중인가. 진행 기록이 없거나 다른 사용자면 거짓이다. */
    public boolean inProgress(BrowserKey browserKey, UUID key) {
        return logins.entry(browserKey, key).filter(entry -> !entry.ended && !entry.finished && entry.pressedKind != null).isPresent();
    }
}

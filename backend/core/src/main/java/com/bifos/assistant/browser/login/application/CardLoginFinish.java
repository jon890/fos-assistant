package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.UUID;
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
    private final LoginWaits follows;


    /**
     * 사람이 「로그인을 마쳤어요」 를 눌렀다. 카드가 보던 화면을 새로 판단해 끝일 때만 지나가고, 아니면 카드와 로그인 탭을 그대로 둔 채 거절한다. 판단이 휴대폰 승인이나
     * 값 칸을 보았으면 {@code BROWSER_LOGIN_NOT_DONE}, 로그인됐는지 모르면 {@code BROWSER_LOGIN_UNCONFIRMED} 다. 뒤의 것이면 사람이 그대로 이어서 하기를 고를
     * 수 있다({@link #continueUnconfirmed}, docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 끝이면 받은 값의 저장을 확정하고 기억한 작업
     * 주소로 돌아간다. 작업 탭을 다시 열어 판단을 뒤집지 않는다. 값 칸을 보이는 단계는 사람의 말을 믿고 지나간다.
     *
     * <p>카드가 보던 화면은 로그인 탭이 있으면 그 탭이고, 없으면 비서가 보던 멈춘 탭이다. 멈춘 탭의 카드도 값 칸을 보이지 않으면 끝일 때만 지나간다. Control Plane 이 다시 떠 진행 기록이 없으면 카드를 읽을 때처럼 새로 만든다.
     *
     * @param stuckTab 넘기기가 남긴 탭. 없으면 null
     * @param origin 그 넘기기를 낸 실행. 판단을 그 실행으로 돌린다. 없으면 판단하지 않는다
     * @throws ApiException 다른 카드의 로그인을 따라가는 넘기기이거나, 앞선 판단이 {@link LoginEntry#CLOSE_WAIT} 안에 끝나지 않으면 {@code BROWSER_LOGIN_BUSY}
     */
    public void confirmApproval(BrowserKey browserKey, UUID key, String stuckTab, Long origin) {
        if (follows.following(key).isPresent()) {
            log.info("card login finish refused reason=following");
            throw BrowserLogins.busy();
        }
        LoginCardState card = null;
        if (stuckTab != null && origin != null) {
            try {
                // 진행 기록이 없으면 만들고, 그사이 끝난 로그인은 여기서 끝으로 바뀐다
                card = logins.view(browserKey, key, stuckTab, origin);
            } catch (ApiException ex) {
                log.debug("card login view before finish skipped code={}", ex.code());
            }
        }
        LoginEntry entry = logins.entry(browserKey, key).orElse(null);
        if (entry == null || entry.finished) {
            return;
        }
        if (!entry.lockSettled(LoginEntry.CLOSE_WAIT)) {
            log.info("card login finish refused site={} reason=busy", entry.site);
            throw BrowserLogins.busy();
        }
        try {
            // 앞서 이어서 하기를 골랐지만 카드가 닫히지 않았을 수 있다. 다시 확인하는 길에서는 그 표시를 쓰지 않는다
            entry.trusted = false;
            if (entry.ended || entry.finished || entry.reenter || entry.unsaved) {
                return;
            }
            if (entry.provider != null && entry.provider.returned != null && entry.submits <= entry.provider.accountSubmits && entry.step != LoginStep.DONE) {
                // 값 입력 없이 끝나는 단계일 수 있어 지금 화면을 다시 판단한다
                if (entry.tab == null) {
                    throw notDone(entry, "provider returned without site credentials");
                }
                requireDone(entry);
                return;
            }
            if (entry.tab == null) {
                if (stuckTab != null) {
                    requireStuckDone(entry, stuckTab, card);
                }
                return;
            }
            if (entry.unconfirmed()) {
                requireDone(entry);
            }
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 판단이 로그인됐는지 확인하지 못한 카드에서 사람이 그대로 이어서 하기를 골랐다. 카드를 닫을 때 다시 판단하거나 받은 값을 저장하지 않게 표시한다. 로그인이 확인된 것은
     * 아니므로 {@link #loggedIn} 은 거짓 그대로다.
     *
     * @return 그사이 로그인이 확인돼 끝났으면 참. 부르는 쪽은 확인된 마침으로 다룬다
     * @throws ApiException 다른 카드의 로그인을 따라가는 넘기기이거나, 앞선 판단이 {@link LoginEntry#CLOSE_WAIT} 안에 끝나지 않으면 {@code BROWSER_LOGIN_BUSY}
     */
    public boolean continueUnconfirmed(BrowserKey browserKey, UUID key) {
        if (follows.following(key).isPresent()) {
            throw BrowserLogins.busy();
        }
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


    /**
     * 로그인 탭이 없는 카드다. 비서가 보던 탭을 새로 판단해 끝이 아니면 거절한다. 값 칸을 보이는 카드면 사람의 말을 믿고, 승인을 기다리던 카드일 때만 아직 사람 할
     * 일이 남았는지 본다. 이 카드의 단계는 진행 기록에 적지 않으므로 방금 읽은 카드로 안다.
     *
     * @param card 방금 읽은 카드. 읽지 못했으면 null 이다
     */
    private void requireStuckDone(LoginEntry entry, String stuckTab, LoginCardState card) {
        boolean values = card != null && LoginEntry.asksValues(card.step());
        if (values && !entry.approvalSeen && entry.shown != null) {
            return;
        }
        judging.forgetUnfinished(entry, stuckTab);
        JudgeStatus status = judging.statusOn(entry, stuckTab).orElse(null);
        if (!values || status == JudgeStatus.HUMAN) {
            requireDone(entry, status);
        }
    }


    /** 카드가 보던 화면을 새로 판단해 끝이 아니면 거절한다. */
    private void requireDone(LoginEntry entry) {
        requireDone(entry, logins.confirmApproval(entry).orElse(null));
    }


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


    /** 그 주인의 그 넘기기 카드 로그인이 끝났는가. 진행 기록이 없거나 다른 사용자면 거짓이다. */
    public boolean loggedIn(BrowserKey browserKey, UUID key) {
        return logins.entry(browserKey, key).filter(entry -> entry.finished || entry.step == LoginStep.DONE).isPresent();
    }


    /** 사람이 카드에서 값을 내 카드가 접혔고, 서버가 그 결과를 따라가는 중인가. 진행 기록이 없거나 다른 사용자면 거짓이다. */
    public boolean inProgress(BrowserKey browserKey, UUID key) {
        return logins.entry(browserKey, key).filter(entry -> !entry.ended && !entry.finished && entry.pressedKind != null).isPresent();
    }
}

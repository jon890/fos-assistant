package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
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
     * 사람이 「로그인을 마쳤어요」 를 눌렀다. 카드가 보던 화면을 다시 판정해 정말 로그인됐을 때만 지나가고, 아니면 카드와 로그인 탭을 그대로 둔 채
     * {@code BROWSER_LOGIN_NOT_DONE} 이다(설계 「마침 단추의 화면 확인」).
     *
     * <p>카드가 보던 화면은 로그인 탭이 있으면 그 탭이고, 없으면 비서가 보던 멈춘 탭이다. 그 화면의 판단이 아직 휴대폰 승인을 기다리는 화면이면 닫지 않는다.
     * 그대로 닫으면 로그인 탭이 승인 결과를 받기 전에 닫혀 다음 단계가 다시 로그인을 요구한다. 휴대폰 승인을 본 적이 없고 이미 판단한 카드는 판단을
     * 다시 부르지 않는다. 그 뒤에는 지금처럼 작업 탭에 로그인 화면이 남았는지 본다. Control Plane 이 다시 떠 진행 기록이 없으면 카드를 읽을 때처럼 새로 만든다.
     *
     * @param stuckTab 넘기기가 남긴 탭. 없으면 null
     * @param origin 그 넘기기를 낸 실행. 판단을 그 실행으로 돌린다. 없으면 판단하지 않는다
     * @throws ApiException 다른 카드의 로그인을 따라가는 넘기기이거나 요청이 겹치면 {@code BROWSER_LOGIN_BUSY}
     */
    public void confirmApproval(Long userId, UUID key, String stuckTab, Long origin) {
        if (follows.following(key).isPresent()) {
            log.info("card login finish refused reason=following");
            throw BrowserLogins.busy();
        }
        Instant refusedBefore = logins.entry(userId, key).map(found -> found.refusedWorkAt).orElse(null);
        if (stuckTab != null && origin != null) {
            try {
                // 진행 기록이 없으면 만들고, 그사이 끝난 로그인은 여기서 끝으로 바뀐다
                logins.view(userId, key, stuckTab, origin);
            } catch (ApiException ex) {
                log.debug("card login view before finish skipped code={}", ex.code());
            }
        }
        LoginEntry entry = logins.entry(userId, key).orElse(null);
        if (entry == null || entry.finished) {
            return;
        }
        if (!entry.lockSoon()) {
            log.info("card login finish refused site={} reason=busy", entry.site);
            throw BrowserLogins.busy();
        }
        try {
            if (entry.ended || entry.finished || entry.reenter || entry.unsaved) {
                return;
            }
            String watched = entry.tab == null ? stuckTab : entry.working().tab();
            if (watched != null && (entry.approvalSeen || entry.shown == null) && waitsForApproval(entry, watched)) {
                throw notDone(entry, "approval screen");
            }
            // 바로 앞 카드 읽기가 이 요청에서 작업 탭을 보고 거절했으면 다시 열지 않는다. 아니면 사람이 누른 마침이라 한 번 본다
            boolean checkedNow = entry.refusedWorkAt != null && !entry.refusedWorkAt.equals(refusedBefore);
            if (entry.pendingApproval() && !logins.confirmApproval(entry, !checkedNow)) {
                throw notDone(entry, entry.expiredBack ? "approval expired" : "work tab");
            }
        } finally {
            entry.lock.unlock();
        }
    }


    /** 그 탭의 지금 화면을 판단이 휴대폰 승인을 기다리는 화면으로 보는가. 판단하지 못하면 거짓이고 부르는 쪽이 다음 확인으로 넘어간다. */
    private boolean waitsForApproval(LoginEntry entry, String tab) {
        return judging.nowOn(entry, tab).map(JudgeSlot.Result::judgment)
            .filter(judgment -> judgment != null && judgment.login() && judgment.stage() == JudgeStage.APPROVAL).isPresent();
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
    public boolean loggedIn(Long userId, UUID key) {
        return logins.entry(userId, key).filter(entry -> entry.finished || entry.step == LoginStep.DONE).isPresent();
    }
}

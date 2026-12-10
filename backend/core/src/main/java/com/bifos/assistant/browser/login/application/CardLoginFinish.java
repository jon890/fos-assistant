package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 카드 로그인이 끝난 것을 서버가 확인했는지 본다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 도구」 의 3). 진행 기록이 끝(저장
 * 포함)을 보았거나 판정이 끝 단계였을 때만 참이다. 원격 화면에서 값 없이 마쳤거나 승인을 기다리면 거짓이라, 로그인 상태를 확인하지 못하면 연결됐다고 말하지 않는다.
 */
@Component
@RequiredArgsConstructor
public class CardLoginFinish {

    private final BrowserLogins logins;
    private final LoginJudging judging;
    private final LoginFollows follows;


    /** 사람이 휴대폰에서 승인했다고 누르면 남긴 작업 탭부터 확인한다. 아직이면 카드와 로그인 탭을 그대로 둔다. */
    public void confirmApproval(Long userId, UUID key, String stuckTab, Long origin) {
        LoginEntry entry = logins.entry(userId, key).orElse(null);
        if (entry == null || entry.step != LoginStep.SETTLED) {
            return;
        }
        if (!entry.lock.tryLock()) {
            throw BrowserLogins.busy();
        }
        try {
            if (entry.ended || !entry.pendingApproval()) {
                return;
            }
            if (!logins.confirmApproval(entry)) {
                throw BrowserLogins.busy();
            }
        } finally {
            entry.lock.unlock();
        }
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

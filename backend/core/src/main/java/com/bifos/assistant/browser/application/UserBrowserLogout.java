package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BrowserProfileStore;
import com.bifos.assistant.browser.application.port.BrowserPayments;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.UserBrowserRepository;
import com.bifos.assistant.browser.lock.application.BrowserTurns;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 「모든 사이트에서 로그아웃」 이다(docs/features/browser/browser-per-subtask/design.md 의 「자리와 배정」). 그 사용자의 모든 자리를 비우고 프로필과 보관한 동작
 * 기록을 지운다. 저장한 로그인은 남긴다.
 *
 * <p>비우는 동안 새 자리와 새 구매 제출을 막는다. 결제 중이면 어느 자리도 끄지 않는다. 한 자리를 비우지 못해도 나머지는 비우고 실패로 답해, 다시 부르면 남은 자리만
 * 비운다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserBrowserLogout {

    private final UserBrowserRepository browsers;
    private final UserBrowserService service;
    private final BrowserProfileStore profiles;
    private final BrowserTurns turns;
    private final BrowserPayments payments;


    /**
     * @throws ApiException 결제 중이면 {@code BROWSER_APPROVAL_RUNNING}, 이미 로그아웃하는 중이면 {@code BROWSER_BUSY}, 비우지 못한 자리가 있으면 그 까닭
     */
    public void logOut(Long userId) {
        turns.withoutSeats(userId, () -> {
            if (payments.paying(userId)) {
                throw new ApiException(ErrorCode.BROWSER_APPROVAL_RUNNING, "a purchase is running in the user browser");
            }
            RuntimeException failed = null;
            for (UserBrowser seat : browsers.findByUserIdOrderBySeatNoAsc(userId)) {
                try {
                    clear(seat);
                } catch (RuntimeException ex) {
                    log.warn("user browser logout failed id={} kind={}", seat.id(), ex.getClass().getSimpleName());
                    failed = failed == null ? ex : failed;
                }
            }
            if (failed != null) {
                throw failed;
            }
            profiles.deleteKeptLogs(userId);
        });
    }


    private void clear(UserBrowser seat) {
        Optional<BrowserKey> browserKey = seat.key();
        if (browserKey.isPresent()) {
            service.vacate(browserKey.get());
        } else if (seat.seatNo() == 0 || seat.status() != UserBrowserStatus.STOPPED) {
            // 일마다 나누기 전에 쓰던 프로필이거나 끄다 남은 자리다
            service.remove(seat);
        }
    }
}

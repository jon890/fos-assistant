package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.application.service.BrowserSeats;
import com.bifos.assistant.browser.domain.type.UserBrowserStatus;
import com.bifos.assistant.browser.infra.repository.UserBrowserRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 브라우저 켜기의 동시 수를 가족 몫과 평가 몫으로 나눠 센다(docs/features/admin/evaluation-user-access/design.md 의 「브라우저 동시 수」).
 *
 * <p>평가 전용 사용자의 브라우저는 가족이 함께 쓰는 상한에 세지 않고, 평가 전용 사용자 전체를 합쳐 한 대까지 따로 켠다. 세는 줄은 {@code STARTING},
 * {@code RUNNING} 과 끄다 실패해 컨테이너가 남은 {@code FAILED} 이고, 그 줄은 주인 쪽 몫에 센다. 호출자가 켜기 잠금 안에서 부른다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BrowserShares {

    /** 평가 전용 사용자 전체가 함께 켤 수 있는 브라우저 수다. */
    static final int EVALUATION_MAX_RUNNING = BrowserSeats.EVALUATION_MAX_RUNNING;

    private static final List<UserBrowserStatus> COUNTED = List.of(UserBrowserStatus.STARTING, UserBrowserStatus.RUNNING);


    /** 켜는 사용자 쪽 몫이 찼으면 {@code BROWSER_CAPACITY} 를 던진다. 가족 몫의 상한은 {@code familyMax} 다. */
    static void requireRoom(UserBrowserRepository browsers, Long userId, int familyMax) {
        boolean evaluation = browsers.ownerIsEvaluation(userId);
        long running = evaluation
            ? browsers.countRunningOfEvaluation(COUNTED, UserBrowserStatus.FAILED)
            : browsers.countRunningOfFamily(COUNTED, UserBrowserStatus.FAILED);
        if (running >= (evaluation ? EVALUATION_MAX_RUNNING : familyMax)) {
            throw new ApiException(ErrorCode.BROWSER_CAPACITY, "too many browsers are running");
        }
    }
}

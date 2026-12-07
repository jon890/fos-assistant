package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** 켜진 브라우저의 쿠키 삭제가 실패하면 그 브라우저를 끄고 다시 시도하라는 오류를 만든다. */
@Slf4j
@Component
public class SavedLoginCookieFailure {

    private final Consumer<Long> stop;

    @Autowired
    public SavedLoginCookieFailure(ObjectProvider<UserBrowserService> browsers) {
        this(userId -> browsers.getObject().stop(userId));
    }

    public SavedLoginCookieFailure(Consumer<Long> stop) {
        this.stop = stop;
    }

    public ApiException pending(Long userId, RuntimeException cause) {
        log.warn("저장한 로그인 쿠키 삭제가 대기 중이다 userId={} kind={}", userId, cause.getClass().getSimpleName());
        try {
            stop.accept(userId);
        } catch (RuntimeException ex) {
            log.warn("쿠키를 지우지 못한 브라우저를 끄지 못했다 userId={} kind={}", userId, ex.getClass().getSimpleName());
        }
        return new ApiException(ErrorCode.INTERNAL_ERROR, "쿠키를 지금 지우지 못했어요. 잠시 뒤 다시 해 주세요.");
    }
}

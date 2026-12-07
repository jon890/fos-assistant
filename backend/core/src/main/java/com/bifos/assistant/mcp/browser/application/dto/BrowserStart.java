package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Optional;

/**
 * 에이전트 도구가 쓰기 전에 브라우저를 켜 둔 결과다.
 *
 * @param failure 켜지 못했으면 그 오류 코드, 켰거나 켜지 않아도 되는 실행이면 {@code null}
 * @param restarted 응답하지 않던 브라우저를 끄고 다시 켰는가. 참이면 열려 있던 탭이 사라졌다
 */
public record BrowserStart(ErrorCode failure, boolean restarted) {

    /** 켜 두었거나 켜지 않아도 되는 실행이다. */
    public static final BrowserStart READY = new BrowserStart(null, false);
    /** 응답하지 않던 브라우저를 다시 켰다. */
    public static final BrowserStart RESTARTED = new BrowserStart(null, true);


    public static BrowserStart failedWith(ErrorCode code) {
        return new BrowserStart(code, false);
    }


    public Optional<ErrorCode> failed() {
        return Optional.ofNullable(failure);
    }
}

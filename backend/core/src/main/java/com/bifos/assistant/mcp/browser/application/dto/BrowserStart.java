package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Optional;

/**
 * 에이전트 도구가 쓰기 전에 브라우저를 켜 둔 결과다.
 *
 * @param failure 켜지 못했으면 그 오류 코드, 켰거나 켜지 않아도 되는 실행이면 {@code null}
 * @param restarted 응답하지 않던 브라우저를 끄고 다시 켰는가. 참이면 열려 있던 탭이 사라졌다
 * @param strained 응답하지 않지만 자원 부족 신호가 쌓여 되살리지 않았는가. 참이면 잠시 쓸 수 없다
 */
public record BrowserStart(ErrorCode failure, boolean restarted, boolean strained) {


    /** 켜 두었거나 켜지 않아도 되는 실행이다. */
    public static final BrowserStart READY = new BrowserStart(null, false, false);
    /** 응답하지 않던 브라우저를 다시 켰다. */
    public static final BrowserStart RESTARTED = new BrowserStart(null, true, false);
    /** 응답하지 않지만 되살리기를 멈춘 동안이다. */
    public static final BrowserStart STRAINED = new BrowserStart(null, false, true);

    public static BrowserStart failedWith(ErrorCode code) {
        return new BrowserStart(code, false, false);
    }


    public Optional<ErrorCode> failed() {
        return Optional.ofNullable(failure);
    }
}

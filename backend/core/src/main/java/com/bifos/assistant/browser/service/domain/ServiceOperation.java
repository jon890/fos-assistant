package com.bifos.assistant.browser.service.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * Control Plane 이 브라우저 서비스에 쓰려는 동작이다. 단계마다 Control Plane PR 이 여기에 더한다.
 *
 * <p>이름과 메서드, 다시 보내도 되는지는 이미지의 {@code browser-image/service/protocol.ts} 가 원본이다. 저장소 테스트
 * {@code test/repo/browser-service-operations.test.ts} 가 이 목록이 그 원본 안에 있는지 본다.
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public enum ServiceOperation {

    /** 서비스의 이름표와 가진 동작, Chromium 이 답하는지를 묻는다. */
    READY("ready", "GET", true),
    /** 켠 직후 빈 화면 하나만 남기고 복원된 탭을 닫는다. */
    STARTUP_TRIM("startup.trim", "POST", true),
    /** 지금 화면과 살아 있는 창을 묻는다. */
    SCREEN_TABS("screen.tabs", "POST", true),
    /** 지금 화면의 보이는 글과 요소를 읽는다. */
    SCREEN_READ("screen.read", "POST", true),
    /** 지금 화면을 찍는다. */
    SCREEN_SCREENSHOT("screen.screenshot", "POST", true),
    /** 임시 탭에서 문서 한 건의 첫 응답을 받는다. */
    DOCUMENT_READ("document.read", "POST", true),
    /** 딸린 창을 상한에 맞추거나 지금 화면만 남긴다. */
    SCREEN_TRIM("screen.trim", "POST", false),
    /** 지금 화면을 돌려주고 없으면 빈 화면을 만든다. */
    SCREEN_ENSURE("screen.ensure", "POST", false),
    /** 렌더러가 죽은 탭을 정리한다. */
    SCREEN_RECOVER("screen.recover", "POST", false),
    /** 로그인 끝 확인이 쓸 임시 탭을 연다. */
    SCREEN_TEMPORARY_OPEN("screen.temporary.open", "POST", false);


    private final String operationName;
    private final String method;
    /** 닿지 못했을 때 다시 보내도 되는가. */
    private final boolean retryable;


    /** 요청 경로다. 서명에도 이 글이 들어간다. */
    public String path() {
        return "/v1/" + operationName;
    }
}

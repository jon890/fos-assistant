package com.bifos.assistant.browser.service.domain;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * Control Plane 이 브라우저 서비스에 쓰려는 동작이다. 단계마다 Control Plane PR 이 여기에 더한다.
 *
 * <p>이름과 메서드, 다시 보내도 되는지는 이미지의 {@code browser/service/server/protocol.ts} 가 원본이다. 저장소 테스트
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
    /** 합성 문항 전용 프로세스와 모의 판매처를 만든다. */
    EVALUATION_OPEN("evaluation.open", "POST", false),
    /** 격리한 문항의 화면을 읽거나 조작한다. */
    EVALUATION_TOOL("evaluation.tool", "POST", false),
    /** 문항을 폐기하고 같은 세션에서 관측한 결과를 받는다. */
    EVALUATION_CLOSE("evaluation.close", "POST", false),
    /** 지금 화면과 살아 있는 창을 묻는다. */
    SCREEN_TABS("screen.tabs", "POST", true),
    /** 임시 탭을 뺀 모든 창과 연 창 관계를 읽는다. */
    SCREEN_WINDOWS("screen.windows", "POST", true),
    /** 확인한 창을 닫는다. */
    SCREEN_CLOSE("screen.close", "POST", true),
    /** 카드에 넣을 작은 그림을 찍는다. */
    SCREEN_FRAME("screen.frame", "POST", true),
    /** 지금 화면을 비운다. */
    SCREEN_BLANK("screen.blank", "POST", true),
    /** 사람의 화면과 입력을 한 연결로 주고받는다. */
    SCREEN_STREAM("screen.stream", "GET", false),
    /** 지금 화면의 보이는 글과 요소를 읽는다. */
    SCREEN_READ("screen.read", "POST", true),
    /** 지금 화면을 찍는다. */
    SCREEN_SCREENSHOT("screen.screenshot", "POST", true),
    /** 임시 탭에서 문서 한 건의 첫 응답을 받는다. */
    DOCUMENT_READ("document.read", "POST", true),
    /** 딸린 창을 상한에 맞추거나 지금 화면만 남긴다. */
    SCREEN_TRIM("screen.trim", "POST", false),
    /** 지금 화면을 주소로 보낸다. 살아 있는 창이 없으면 빈 화면을 만들어 간다. 한 번만 통하는 링크를 두 번 열 수 있어 다시 보내지 않는다. */
    SCREEN_NAVIGATE("screen.navigate", "POST", false),
    /** 지금 화면에서 단계를 차례로 한다. 누르기는 단계 하나짜리 조작이다. 다시 보내지 않는다. */
    SCREEN_ACT("screen.act", "POST", false),
    /** 간편인증 화면을 여는 항목 하나를 이동과 새 창을 지키며 한 번 누른다. 다시 보내지 않는다. */
    SCREEN_ENTRY("screen.entry", "POST", false),
    /** 그 번호의 조작이 남은 단계를 하지 않게 한다. 여러 번 받아도 같다. */
    SCREEN_STOP("screen.stop", "POST", true),
    /** 렌더러가 죽은 탭을 정리한다. */
    SCREEN_RECOVER("screen.recover", "POST", false),
    LOGIN_OPEN("login.open", "POST", false),
    LOGIN_REOPEN("login.reopen", "POST", false),
    LOGIN_READ("login.read", "POST", true),
    LOGIN_SITE_DISPLAY("login.site-display", "POST", false),
    LOGIN_PICTURE("login.picture", "POST", true),
    LOGIN_PRESS("login.press", "POST", false),
    LOGIN_KEEP("login.keep", "POST", false),
    LOGIN_FILL("login.fill", "POST", false),
    LOGIN_AUTH("login.auth", "POST", false),
    /** 비서가 고른 작업 탭의 칸에 저장한 값을 넣는다. 이미 제출했을 수 있어 다시 보내지 않는다. */
    SECRET_FILL("secret.fill", "POST", false),
    LOGIN_WATCH("login.watch", "GET", false),
    LOGIN_TABS("login.tabs", "POST", true),
    LOGIN_RESUME("login.resume", "POST", false),
    LOGIN_CLEAR("login.clear", "POST", false),
    LOGIN_CLOSE("login.close", "POST", false),
    LOGIN_RELEASE("login.release", "POST", false),
    LOGIN_MARKED("login.marked", "POST", true),
    COOKIES_CLEAR("cookies.clear", "POST", false),
    /** 브라우저가 가장 최근에 받은 파일의 이름과 크기를 묻는다. 받는 중이면 끝나기를 잠깐 기다린다. */
    FILE_LATEST("file.latest", "POST", true),
    /** 받은 파일의 한 조각을 읽는다. */
    FILE_READ("file.read", "POST", true),
    /** 넘긴 임시 파일을 지운다. */
    FILE_REMOVE("file.remove", "POST", true),
    /** 사이트에 올릴 파일의 사본을 한 조각 보낸다. 같은 조각을 다시 보내도 같다. */
    FILE_PUT("file.put", "POST", true);


    private final String operationName;
    private final String method;
    /** 닿지 못했을 때 다시 보내도 되는가. */
    private final boolean retryable;


    public boolean sealedBody() {
        return method.equals("POST") && (operationName.startsWith("login.") || this == SECRET_FILL || this == COOKIES_CLEAR);
    }


    /** 요청 경로다. 서명에도 이 글이 들어간다. */
    public String path() {
        return "/v1/" + operationName;
    }
}

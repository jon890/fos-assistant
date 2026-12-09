package com.bifos.assistant.browser.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** {@code FAILED} 인 줄의 까닭({@code last_error})에 적는 코드와, 그 판정에 쓰는 컨테이너 종료 코드다. 관리자 목록에 코드 그대로 보인다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BrowserFailureCode {

    /** 켜다가 proxy 호출이 실패했다. */
    public static final String START_FAILED = "start_failed";
    /** 켰지만 Chromium 이 정한 시간 안에 답하지 않았다. */
    public static final String START_TIMEOUT = "start_timeout";
    /** 켰지만 브라우저 서비스가 정한 시간 안에 서명이 확인되고 동작 목록이 맞는 준비 응답을 주지 않았다. */
    public static final String SERVICE_UNREADY = "service_unready";
    /** 서비스가 거듭 죽어 컨테이너가 {@link #SERVICE_FAILED_EXIT} 로 스스로 끝났다. */
    public static final String SERVICE_FAILED = "service_failed";
    /** 이미지의 시작 스크립트가 서비스를 다시 띄우다 한도를 넘기면 쓰는 종료 코드다. */
    public static final int SERVICE_FAILED_EXIT = 76;
    /** 켜는 도중 컨테이너가 끝났다. 종료 코드는 로그에만 남긴다. */
    public static final String START_EXITED = "start_exited";
    /** 멈추거나 지우다 proxy 호출이 실패했다. */
    public static final String STOP_FAILED = "stop_failed";
}

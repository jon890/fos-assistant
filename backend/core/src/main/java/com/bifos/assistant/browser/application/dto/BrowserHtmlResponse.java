package com.bifos.assistant.browser.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/** 임시 탭이 받은 문서 응답 한 건이다. 이동 응답은 다음 주소만 담는다. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record BrowserHtmlResponse(String outcome, String url, Integer status, String location, byte[] html, String contentType) {

    public static BrowserHtmlResponse unavailable() {
        return new BrowserHtmlResponse("unavailable", null, null, null, null, null);
    }


    public static BrowserHtmlResponse blocked() {
        return new BrowserHtmlResponse("blocked", null, null, null, null, null);
    }


    public static BrowserHtmlResponse failed() {
        return new BrowserHtmlResponse("failed", null, null, null, null, null);
    }


    public static BrowserHtmlResponse response(String url, int status, String location, byte[] html, String contentType) {
        return new BrowserHtmlResponse("response", url, status, location, html, contentType);
    }
}

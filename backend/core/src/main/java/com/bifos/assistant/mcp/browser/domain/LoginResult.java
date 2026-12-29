package com.bifos.assistant.mcp.browser.domain;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 비서가 화면에서 확인한 로그인 결과다. */
public enum LoginResult {
    @JsonProperty("signed_in")
    SIGNED_IN,
    @JsonProperty("rejected")
    REJECTED
}

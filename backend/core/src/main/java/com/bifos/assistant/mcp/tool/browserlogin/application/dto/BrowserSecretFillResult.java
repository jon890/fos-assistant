package com.bifos.assistant.mcp.tool.browserlogin.application.dto;

import com.fasterxml.jackson.annotation.JsonRawValue;

/** 바깥 화면은 기존 읽기 도구가 가려서 만든 JSON 답이다. */
public record BrowserSecretFillResult(String status, String message, @JsonRawValue String screen) {
}

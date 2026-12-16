package com.bifos.assistant.mcp.browser.application.dto;

/** 마지막으로 읽어 보여 준 클릭 대상의 현재 번호와 대상을 다시 찾았는지 여부다. */
public record ObservedClick(String ref, boolean rebound) {
}

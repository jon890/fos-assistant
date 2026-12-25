package com.bifos.assistant.mcp.tool.connector.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.RequiredArgsConstructor;

/**
 * {@code connector_list} 가 주는 플러그인 하나다.
 *
 * @param connected 요청자의 계정이 연결됐는가
 * @param thisAgent 도구를 부른 에이전트에 붙은 상태
 * @param reason 멈췄거나 붙지 않았거나 다른 에이전트에서 준비하는 까닭. 없으면 null 이고 결과에서 뺀다
 * @param readyInMinutes 준비하는 중일 때 늦어도 준비되기까지 남은 분. 모르면 null 이고 결과에서 뺀다
 * @param link 연결 화면이나 다시 붙이는 화면의 주소
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ConnectorListItem(String id, String title, boolean connected, Attachment thisAgent, String reason, Integer readyInMinutes, String link) {

    /** 에이전트에 붙은 상태다. */
    @RequiredArgsConstructor
    public enum Attachment {
        /** 붙지 않았고 저절로 붙지도 않는다. */
        NONE("none"),
        /** 지금 쓸 수 있다. */
        READY("ready"),
        /** 서버가 붙이거나 반영하는 중이다. */
        PENDING("pending"),
        /** 기다려도 붙지 않아 사람이 손대야 한다. */
        STOPPED("stopped");


        private final String wire;


        @JsonValue
        public String wire() {
            return wire;
        }
    }
}

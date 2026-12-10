package com.bifos.assistant.browser.service.application.dto;

import tools.jackson.databind.JsonNode;

/**
 * 서비스 호출의 결과다. 서명이 확인된 응답만 {@link Ok} 나 {@link Failed} 가 된다.
 */
public sealed interface ServiceReply {

    /** 닿지 못했다. 연결 실패, 시간 초과, 서명이 없거나 다른 응답이 모두 여기 든다. 판정에 쓰지 않는다. */
    ServiceReply UNREACHABLE = new Unreachable();


    /** 서명이 확인된 성공이다. */
    record Ok(JsonNode result) implements ServiceReply {
    }

    /** 서명이 확인된 실패다. code 는 서비스가 정한 원인 code 이고 body 는 실패 응답 본문 전체다. */
    record Failed(String code, JsonNode body) implements ServiceReply {
    }

    /** 닿지 못했다. */
    record Unreachable() implements ServiceReply {
    }
}

package com.bifos.assistant.browser.service.application.dto;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/**
 * 서비스에 보낼 서명한 요청 하나다.
 *
 * @param uri 서비스의 주소와 경로
 * @param method HTTP 메서드
 * @param headers 시각, 한 번만 쓰는 값, 부른 쪽, 마감, 서명
 * @param body 본문. 없으면 빈 배열
 * @param timeout 응답을 기다리는 시간
 */
public record ServiceRequest(URI uri, String method, Map<String, String> headers, byte[] body, Duration timeout) {

    public ServiceRequest {
        headers = Map.copyOf(headers);
    }
}

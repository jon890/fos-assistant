package com.bifos.assistant.hermes.domain;

import tools.jackson.databind.JsonNode;

/**
 * 사용자의 파일을 연결한 계정 자신에게 보내는 선언이다. 선언하지 않은 플러그인은 null 이다. 부를 도구는 대시보드만 안다.
 *
 * @param label 화면의 단추 이름
 * @param maxBytes 보낼 수 있는 파일의 바이트 수
 * @param address 확인 도구의 결과에서 본인 주소를 읽을 칸 이름
 */
public record ConnectorFileSend(String label, long maxBytes, String address) {

    /** 카탈로그 칸을 읽는다. 없거나 모양이 틀리면 null 이다. 틀린 선언 하나로 카탈로그 전체를 버리지 않는다. */
    public static ConnectorFileSend read(JsonNode node) {
        if (node == null || !node.isObject()) {
            return null;
        }
        String label = node.path("label").asString("");
        String address = node.path("address").asString("");
        JsonNode maxBytes = node.path("max_bytes");
        if (label.isBlank() || address.isBlank() || !maxBytes.isIntegralNumber() || maxBytes.longValue() <= 0) {
            return null;
        }
        return new ConnectorFileSend(label, maxBytes.longValue(), address);
    }
}

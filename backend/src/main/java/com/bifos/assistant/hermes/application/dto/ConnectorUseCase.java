package com.bifos.assistant.hermes.application.dto;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * 플러그인이 선언한 사용 사례 카드 하나다. 칸과 상한은 {@code connectors/README.md} 의 「사용 사례 선언」 이 갖고, 대시보드 plugin 이
 * 검사한 뒤 카탈로그에 낸다.
 *
 * @param id 플러그인 안에서 유일한 번호
 * @param title 카드 제목
 * @param prompt 「시작하기」 가 기본 대화에 보내는 글
 * @param description 카드의 한 줄 설명. 선언하지 않았으면 null
 * @param category 범주 이름. 선언하지 않았으면 null. 어느 이름을 알아보는지는 화면이 정한다
 * @param icon 아이콘 이름. 선언하지 않았으면 null. 어느 이름을 알아보는지는 화면이 정한다
 */
public record ConnectorUseCase(String id, String title, String prompt, String description, String category, String icon) {

    /** 카탈로그 칸을 읽는다. 없거나 배열이 아니면 빈 목록이고, 필수 칸이 빈 항목만 뺀다. 틀린 항목 하나로 카탈로그 전체를 버리지 않는다. */
    public static List<ConnectorUseCase> read(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<ConnectorUseCase> cases = new ArrayList<>();
        for (JsonNode item : node) {
            String id = text(item, "id");
            String title = text(item, "title");
            String prompt = text(item, "prompt");
            if (id != null && title != null && prompt != null) {
                cases.add(new ConnectorUseCase(
                    id, title, prompt, text(item, "description"), text(item, "category"), text(item, "icon")));
            }
        }
        return List.copyOf(cases);
    }


    private static String text(JsonNode node, String key) {
        JsonNode value = node.isObject() ? node.get(key) : null;
        return value != null && value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}

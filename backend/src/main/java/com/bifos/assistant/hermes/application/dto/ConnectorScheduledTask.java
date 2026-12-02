package com.bifos.assistant.hermes.application.dto;

import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * 플러그인이 선언한 정기 작업 하나다. 칸과 상한은 {@code hermes/connectors/README.md} 의 「정기 작업 선언」 이 갖고, 대시보드 plugin 이
 * 검사한 뒤 카탈로그에 낸다. 사용자가 그 플러그인을 연결하면 이 선언으로 예약 작업 하나를 만든다(ADR-20261130 / plugin-routines).
 *
 * @param id 플러그인 안에서 유일한 번호. 작업 줄의 {@code connector_task_key} 가 된다
 * @param title 작업 이름
 * @param instruction 발화마다 맡길 글
 * @param cron 다섯 칸 cron. 뜻은 작업을 만들 때 검사한다
 * @param skill 맡을 때 부를 그 플러그인의 스킬 이름
 */
public record ConnectorScheduledTask(String id, String title, String instruction, String cron, String skill) {

    /** 카탈로그 칸을 읽는다. 없거나 배열이 아니면 빈 목록이고, 필수 칸이 빈 항목만 뺀다. 틀린 항목 하나로 카탈로그 전체를 버리지 않는다. */
    public static List<ConnectorScheduledTask> read(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<ConnectorScheduledTask> tasks = new ArrayList<>();
        for (JsonNode item : node) {
            String id = text(item, "id");
            String title = text(item, "title");
            String instruction = text(item, "instruction");
            String cron = text(item, "cron");
            String skill = text(item, "skill");
            if (id != null && title != null && instruction != null && cron != null && skill != null) {
                tasks.add(new ConnectorScheduledTask(id, title, instruction, cron, skill));
            }
        }
        return List.copyOf(tasks);
    }


    private static String text(JsonNode node, String key) {
        JsonNode value = node.isObject() ? node.get(key) : null;
        return value != null && value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}

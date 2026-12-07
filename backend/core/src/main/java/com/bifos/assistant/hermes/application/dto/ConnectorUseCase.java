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
 * @param steps 상세 창의 「이렇게 할게요」 단계. 번호 없이 2개에서 4개이고, 선언하지 않았으면 빈 목록이다
 */
public record ConnectorUseCase(
    String id, String title, String prompt, String description, String category, String icon, List<String> steps) {


    /** 단계 수의 하한과 상한, 단계 하나의 글자 수 상한이다. 대시보드 plugin 의 검사와 같다(docs/features/agent/task-catalog/design.md). */
    public static final int STEPS_MIN = 2;
    public static final int STEPS_MAX = 4;
    public static final int STEP_MAX = 40;

    public ConnectorUseCase {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }


    /** 단계를 선언하지 않은 사례다. */
    public ConnectorUseCase(String id, String title, String prompt, String description, String category, String icon) {
        this(id, title, prompt, description, category, icon, List.of());
    }


    /** 단계가 규칙에 맞는다. 선언하지 않은 빈 목록도 맞는다. 앞뒤 빈칸은 세지 않는다. */
    public static boolean validSteps(List<String> steps) {
        if (steps == null || steps.isEmpty()) {
            return true;
        }
        return steps.size() >= STEPS_MIN && steps.size() <= STEPS_MAX
            && steps.stream().allMatch(step -> step != null && !step.isBlank() && step.strip().length() <= STEP_MAX);
    }


    /**
     * 카탈로그 칸을 읽는다. 없거나 배열이 아니면 빈 목록이고, 필수 칸이 비었거나 단계가 규칙에 어긋난 항목만 뺀다. 틀린 항목 하나로 카탈로그 전체를
     * 버리지 않는다.
     */
    public static List<ConnectorUseCase> read(JsonNode node) {
        if (node == null || !node.isArray()) {
            return List.of();
        }
        List<ConnectorUseCase> cases = new ArrayList<>();
        for (JsonNode item : node) {
            String id = text(item, "id");
            String title = text(item, "title");
            String prompt = text(item, "prompt");
            List<String> steps = steps(item);
            if (id != null && title != null && prompt != null && steps != null) {
                cases.add(new ConnectorUseCase(
                    id, title, prompt, text(item, "description"), text(item, "category"), text(item, "icon"), steps));
            }
        }
        return List.copyOf(cases);
    }


    /** 단계 칸이다. 없으면 빈 목록, 배열이 아니거나(null 포함) 비었거나 규칙에 어긋나면 null 이다. 대시보드 plugin 의 검사와 같다. */
    private static List<String> steps(JsonNode node) {
        JsonNode value = node.isObject() ? node.get("steps") : null;
        if (value == null) {
            return List.of();
        }
        if (!value.isArray()) {
            return null;
        }
        List<String> steps = new ArrayList<>();
        for (JsonNode step : value) {
            if (!step.isString()) {
                return null;
            }
            steps.add(step.asString());
        }
        return !steps.isEmpty() && validSteps(steps) ? steps.stream().map(String::strip).toList() : null;
    }


    private static String text(JsonNode node, String key) {
        JsonNode value = node.isObject() ? node.get(key) : null;
        return value != null && value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}

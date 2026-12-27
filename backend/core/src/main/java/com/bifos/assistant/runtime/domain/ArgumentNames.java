package com.bifos.assistant.runtime.domain;

import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 내용을 남기지 않는 도구가 실패했을 때, 모델이 어느 칸을 보냈는지만 알린다. 값과 안쪽 칸은 읽지 않는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ArgumentNames {
    /** fos-ctx plugin 이 붙이는 칸의 머리다. 모델이 보낸 칸이 아니라 세지 않는다. */
    private static final String OWN_PREFIX = "_fos_";
    private static final int INPUT_LIMIT = 65_536;

    private static final JsonMapper MAPPER = JsonMapper.builder().build();


    /**
     * 가린 까닭에 칸 이름을 붙인 글이다. 값이 이름 자리에 와도 남지 않게 도구가 선언한 이름만 적고 나머지는 센다. 객체로 읽지 못하면 까닭만 남긴다.
     *
     * @param argsJson plugin 이 보낸 인자의 JSON 글. 없으면 null
     * @param declared 그 도구가 입력 스키마에 선언한 칸 이름. 도구를 찾지 못했으면 비어 있다
     * @return 인자가 없으면 null
     */
    public static String withheld(String argsJson, Set<String> declared) {
        return argsJson == null || argsJson.isBlank() ? null : ToolDetailRedactor.WITHHELD_ARGUMENTS_HIDDEN + names(argsJson, declared);
    }


    private static String names(String argsJson, Set<String> declared) {
        if (argsJson.length() > INPUT_LIMIT) {
            return "";
        }
        try {
            JsonNode node = MAPPER.readTree(argsJson);
            if (node == null || !node.isObject()) {
                return "";
            }
            List<String> all = node.properties().stream().map(Map.Entry::getKey).filter(name -> !name.startsWith(OWN_PREFIX)).toList();
            List<String> known = all.stream().filter(declared::contains).toList();
            int unknown = all.size() - known.size();
            String shown = known.isEmpty() ? "" : " 칸: " + String.join(", ", known);
            return all.isEmpty() ? " 칸: 없음" : shown + (unknown > 0 ? " 모르는 칸 " + unknown + "개" : "");
        } catch (JacksonException ex) {
            // 파싱 예외에는 원문 조각이 실릴 수 있어 기록하지 않는다
            return "";
        }
    }
}

package com.bifos.assistant.runtime.domain;

import java.util.List;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** 내용을 남기지 않는 도구가 실패했을 때, 모델이 어느 칸을 보냈는지만 알린다. 값과 안쪽 칸은 읽지 않는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ArgumentNames {
    /** 도구 인자의 이름 꼴이다. 값이 이름 자리에 들어가도 남지 않게 다른 꼴은 세기만 한다. */
    private static final Pattern NAME = Pattern.compile("[a-z]+(_[a-z]+){0,4}");
    private static final int NAME_LENGTH = 40;
    private static final int NAMES = 30;
    private static final int INPUT_LIMIT = 65_536;

    private static final JsonMapper MAPPER = JsonMapper.builder().build();


    /** 가린 까닭 뒤에 붙일 글이다. 객체로 읽지 못하면 빈 글이다. */
    static String of(String argsJson) {
        if (argsJson.length() > INPUT_LIMIT) {
            return "";
        }
        try {
            JsonNode node = MAPPER.readTree(argsJson);
            if (node == null || !node.isObject()) {
                return "";
            }
            List<String> all = node.properties().stream().map(entry -> entry.getKey()).toList();
            List<String> shown = all.stream().filter(name -> name.length() <= NAME_LENGTH && NAME.matcher(name).matches()).limit(NAMES).toList();
            int hidden = all.size() - shown.size();
            return " 칸: " + (shown.isEmpty() ? "없음" : String.join(", ", shown)) + (hidden > 0 ? " 외 " + hidden + "개" : "");
        } catch (JacksonException ex) {
            // 파싱 예외에는 원문 조각이 실릴 수 있어 기록하지 않는다
            return "";
        }
    }
}

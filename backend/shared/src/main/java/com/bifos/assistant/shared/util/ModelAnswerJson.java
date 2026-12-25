package com.bifos.assistant.shared.util;

import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** JSON 객체 하나로 답하라고 한 모델의 답 글에서 그 객체를 떼어 읽는다. 답 글은 로그와 예외에 넣지 않는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ModelAnswerJson {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    /** 모델 답에 앞뒤 글이나 코드 울타리가 붙어도 가장 바깥 중괄호 하나만 읽는다. 답이 없거나 객체로 읽을 수 없으면 빈 값이다. */
    public static Optional<JsonNode> object(String answer) {
        int start = answer == null ? -1 : answer.indexOf('{');
        int end = answer == null ? -1 : answer.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return Optional.empty();
        }
        try {
            return Optional.of(JSON.readTree(answer.substring(start, end + 1)));
        } catch (JacksonException ex) {
            return Optional.empty();
        }
    }
}

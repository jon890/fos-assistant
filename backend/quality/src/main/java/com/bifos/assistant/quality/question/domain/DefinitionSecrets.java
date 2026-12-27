package com.bifos.assistant.quality.question.domain;

import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.runtime.domain.SecretTokenShapes;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/**
 * 묶음이나 문항의 글에서 비밀값 모양을 찾는다. 화면에서 저장한 글은 CI 의 공개 정보 검사를 지나지 않으므로 칸을 고르지 않고 모두 본다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class DefinitionSecrets {

    /** 비밀값 모양이 처음 나온 칸의 자리다. 없으면 비어 있다. 자리에 비밀값을 담지 않는다. */
    public static Optional<String> find(JsonNode body) {
        return find("", body);
    }


    private static Optional<String> find(String field, JsonNode node) {
        if (node.isValueNode()) {
            return secret(node.asString("")) ? Optional.of(field) : Optional.empty();
        }
        List<String> texts = new ArrayList<>();
        for (Map.Entry<String, JsonNode> child : children(node)) {
            if (secret(child.getKey())) {
                return Optional.of(field);
            }
            String name = node.isArray() ? field + "[" + child.getKey() + "]" : (field.isEmpty() ? "" : field + ".") + child.getKey();
            Optional<String> found = find(name, child.getValue());
            if (found.isPresent()) {
                return found;
            }
            if (child.getValue().isString()) {
                texts.add(child.getValue().asString());
            }
        }
        // 이름과 값을 나란한 칸에 나눠 적은 것도 본다
        return MemorySecrets.present(texts.toArray(String[]::new)) ? Optional.of(field) : Optional.empty();
    }


    /** 신분번호와 계좌, 카드, 비밀번호이거나 API 토큰이다. */
    private static boolean secret(String text) {
        return MemorySecrets.present(text) || SecretTokenShapes.present(Normalizer.normalize(text, Normalizer.Form.NFKC));
    }


    private static List<Map.Entry<String, JsonNode>> children(JsonNode node) {
        if (node.isObject()) {
            return List.copyOf(node.properties());
        }
        List<Map.Entry<String, JsonNode>> items = new ArrayList<>();
        node.forEach(child -> items.add(Map.entry(Integer.toString(items.size()), child)));
        return items;
    }
}

package com.bifos.assistant.quality.question.domain;

import com.bifos.assistant.memory.domain.MemorySecrets;
import com.bifos.assistant.runtime.domain.SecretTokenShapes;
import java.text.Normalizer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.TokenStreamContext;
import tools.jackson.databind.json.JsonMapper;

/**
 * 묶음이나 문항의 글에서 비밀값 모양을 찾는다. 화면에서 저장한 글은 CI 의 공개 정보 검사를 지나지 않으므로 칸을 고르지 않고 모두 본다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class DefinitionSecrets {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    /** 비밀값 모양이 처음 나온 칸의 자리다. 없으면 비어 있다. 자리에 비밀값을 담지 않는다. */
    public static Optional<String> find(DefinitionBody body) {
        // 지금 안에 있는 객체와 배열마다 바로 아래의 글이다
        Deque<List<String>> open = new ArrayDeque<>();
        try (JsonParser parser = JSON.createParser(body.json())) {
            while (parser.nextToken() != null) {
                TokenStreamContext at = parser.streamReadContext();
                JsonToken token = parser.currentToken();
                if (token.isStructStart()) {
                    open.push(new ArrayList<>());
                } else if (token.isStructEnd()) {
                    // 이름과 값을 나란한 칸에 나눠 적은 것도 본다
                    if (MemorySecrets.present(open.pop().toArray(String[]::new))) {
                        return Optional.of(field(at));
                    }
                } else if (secret(parser.getString())) {
                    return Optional.of(field(token == JsonToken.PROPERTY_NAME ? at.getParent() : at));
                } else if (token == JsonToken.VALUE_STRING && !open.isEmpty()) {
                    open.element().add(parser.getString());
                }
            }
        }
        return Optional.empty();
    }


    /** {@code turns[0].text} 처럼 적은 자리다. 맨 위는 빈 글자다. */
    private static String field(TokenStreamContext at) {
        if (at == null || at.inRoot()) {
            return "";
        }
        String parent = field(at.getParent());
        if (at.inArray()) {
            return at.hasCurrentIndex() ? parent + "[" + at.getCurrentIndex() + "]" : parent;
        }
        if (at.currentName() == null) {
            return parent;
        }
        return parent.isEmpty() ? at.currentName() : parent + "." + at.currentName();
    }


    /** 신분번호와 계좌, 카드, 비밀번호이거나 API 토큰이다. */
    private static boolean secret(String text) {
        return MemorySecrets.present(text) || SecretTokenShapes.present(Normalizer.normalize(text, Normalizer.Form.NFKC));
    }
}

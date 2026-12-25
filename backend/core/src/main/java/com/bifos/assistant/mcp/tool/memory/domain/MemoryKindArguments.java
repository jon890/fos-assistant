package com.bifos.assistant.mcp.tool.memory.domain;

import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.type.MemoryKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;

/**
 * 아직 등록부로 옮기지 않은 저장과 찾기 도구가 함께 쓰는 {@code kinds} 인자의 정의와 검사다. 계약은 {@code docs/features/memory/career-doc-types/design.md} 의
 * 「종류를 붙이는 도구」 가 갖는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemoryKindArguments {
    /** 도구들이 함께 쓰는 인자 이름이다. */
    public static final String FIELD = "kinds";
    /** 종류의 수다. {@link MemoryKind} 와 같은지 테스트가 본다. */
    public static final int MAX = 6;
    /** 칸 설명이다. 표시에 넣으려고 상수로 두고, {@link MemoryKind} 와 같은지 테스트가 본다. */
    public static final String DESCRIPTION = "커리어 문서의 종류. career=경력(지난 경력과 담당 업무, 경험의 경계), role-preference=역할 선호(찾는 일과 피하는 일, 회사를 고르는 기준), "
        + "application=지원 이력(지원했거나 준비하는 회사와 단계, 결과), resume=이력서(이력서의 방향, 강조할 내용, 정리한 요약. 원본은 근거 폴더에 둔다), "
        + "study=공부(배우는 주제와 진도, 학습 관심사), interview=면접 준비(예상 질문, 연습 결과, 보완할 점)";
    /** 저장 도구 둘의 정의에 함께 싣는 규칙이다. */
    public static final String KINDS_RULE = "커리어(경력, 역할 선호, 지원 이력, 이력서, 공부, 면접 준비) 글을 새로 저장할 때는 kinds 에 맞는 종류를 모두 준다. 커리어가 아닌 글에는 주지 않는다. "
        + "이미 있는 글을 고칠 때는 kinds 를 주지 않는다. 그러면 지금 종류가 그대로 남는다. 사용자가 종류를 말했거나, 종류가 없는 커리어 글이거나, 고친 내용의 종류가 실제로 달라졌을 때만 주고, 주면 그 목록으로 바뀐다. "
        + "지금 종류는 memory_read 결과 끝에 있다. 사용자가 고쳐 둔 것일 수 있으니 다시 판단해 바꾸지 않는다. 본문을 그대로 두고 종류만 바꾸거나 떼려면 memory_set_kinds 를 쓴다. "
        + "status=kinds_updated 면 종류를 바꿨다고 말하고 내용을 저장했다고 하지 않는다. ";


    /**
     * {@code kinds} 인자의 정의다.
     *
     * @param min 가장 적게 줄 수 있는 수. 종류를 떼는 길은 {@code memory_set_kinds} 뿐이라 여기서 받는 도구는 1 이다
     */
    public static Map<String, Object> schema(int min) {
        return Map.of(
            "type", "array",
            "items", Map.of("type", "string", "enum", Arrays.stream(MemoryKind.values()).map(MemoryKind::key).toList()),
            "minItems", min,
            "maxItems", MemoryKind.values().length,
            "uniqueItems", true,
            "description", DESCRIPTION);
    }


    /**
     * {@code memory_read} 의 본문 뒤에 붙일 지금 종류 줄이다. 내용만 고칠 때 비서가 종류를 새로 짐작하지 않게 한다. 종류가 없으면 빈 글이라 커리어가 아닌 글의 결과는 그대로다.
     */
    public static String lineOf(MemoryKinds kinds) {
        return kinds.isEmpty() ? "" : "\n\n[지금 종류(kinds): " + String.join(", ", kinds.keys()) + ". 이 줄은 본문이 아니다]";
    }


    /** {@code kinds} 를 줬는가. {@code null} 은 주지 않은 것이다. */
    public static boolean given(JsonNode arguments) {
        return arguments.hasNonNull(FIELD);
    }


    /** 주지 않았거나, 여섯 가운데의 key 를 {@code min} 개부터 겹치지 않게 적은 배열인가. 하나라도 틀리면 거짓이라 나머지만 저장하지 않는다. */
    public static boolean valid(JsonNode arguments, int min) {
        if (!given(arguments)) {
            return true;
        }
        JsonNode value = arguments.get(FIELD);
        if (!value.isArray() || value.size() < min) {
            return false;
        }
        Set<String> seen = new HashSet<>();
        for (JsonNode node : value) {
            if (!node.isString() || MemoryKind.ofKey(node.stringValue()).isEmpty() || !seen.add(node.stringValue())) {
                return false;
            }
        }
        return true;
    }


    /** 모양 검사를 마친 인자의 종류다. 주지 않았으면 null 이다. */
    public static MemoryKinds kindsOf(JsonNode arguments) {
        if (!given(arguments)) {
            return null;
        }
        List<String> keys = new ArrayList<>();
        arguments.get(FIELD).forEach(node -> keys.add(node.stringValue()));
        return MemoryKinds.ofKnownKeys(keys);
    }
}

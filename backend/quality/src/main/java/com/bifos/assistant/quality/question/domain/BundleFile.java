package com.bifos.assistant.quality.question.domain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 저장소의 묶음 파일 하나를 묶음의 글과 문항마다의 글로 나눈 것이다. 로컬 시나리오는 파일에만 남기고 여기 담지 않는다.
 *
 * @param key 묶음의 식별자. 파일 이름에서 {@code .json} 을 뺀 것이다
 * @param questions 파일에 적힌 순서다. 읽지 못한 문항은 없다
 * @param problems 읽지 못한 문항마다의 까닭. 나머지 문항은 그대로 반영한다
 */
public record BundleFile(String key, Entry bundle, List<Entry> questions, List<String> problems) {


    /** 적지 않은 {@code rev} 의 값이다. */
    static final int FIRST_REV = 1;

    /**
     * 묶음이나 문항 하나다.
     *
     * @param question 문항의 식별자. 묶음이면 빈 글자다
     * @param rev PR 이 글을 고칠 때마다 올리는 번호
     */
    public record Entry(String question, int rev, DefinitionBody body) {
    }


    /** @throws IllegalStateException 문항 목록이 없거나 묶음의 {@code rev} 가 1 이상의 정수가 아니면. 문항 하나가 틀리면 그 문항만 뺀다 */
    public static BundleFile of(String key, JsonNode root) {
        if (!(root instanceof ObjectNode file) || !root.path("questions").isArray() || root.path("questions").isEmpty()) {
            throw invalid(key, "questions are empty");
        }
        List<Entry> questions = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonNode question : file.path("questions")) {
            String id = question.path("id").asString("");
            try {
                if (id.isEmpty()) {
                    throw invalid(key, "a question has no id");
                }
                if (!ids.add(id)) {
                    throw invalid(key, "duplicate question id " + id);
                }
                questions.add(entry(key, id, (ObjectNode)question.deepCopy()));
            } catch (IllegalStateException ex) {
                problems.add(ex.getMessage());
            }
        }
        ObjectNode bundle = file.deepCopy();
        bundle.remove(List.of("questions", "localScenarios"));
        return new BundleFile(key, entry(key, "", bundle), List.copyOf(questions), List.copyOf(problems));
    }


    private static Entry entry(String key, String question, ObjectNode body) {
        JsonNode rev = body.remove("rev");
        if (rev != null && (!rev.isInt() || rev.asInt() < FIRST_REV)) {
            throw invalid(key, question + " rev must be a positive integer");
        }
        return new Entry(question, rev == null ? FIRST_REV : rev.asInt(), DefinitionBody.of(body));
    }


    private static IllegalStateException invalid(String key, String reason) {
        return new IllegalStateException("invalid eval bundle " + key + ".json: " + reason);
    }
}

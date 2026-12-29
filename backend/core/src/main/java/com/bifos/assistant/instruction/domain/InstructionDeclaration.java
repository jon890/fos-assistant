package com.bifos.assistant.instruction.domain;

import com.bifos.assistant.shared.contract.admin.InstructionKind;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 코드가 지시문 하나와 맞물리는 자리다. 글은 없다. 글은 DB 가 갖는다
 * (ADR-20261226 / instructions-in-db).
 *
 * <p>{@code title}, {@code parts}, {@code slots}, {@code names} 가 바뀌면 모양 번호를 1 올리고 변경 파일을 함께 싣는다({@code db/instructions/README.md}).
 * 공통 지침 절의 넣는 실행과 순서, 짝인 품질 묶음은 그 절 목록이 갖는다. 실행의 종류를 아는 패키지가 이 패키지보다 위에 있기 때문이다.
 *
 * @param title 화면의 이름. 공통 지침이면 실행에 넣는 제목 줄이다
 * @param parts 꼭 있어야 하는 문장의 이름. 글에는 {@code ## 이름} 으로 적는다. 비면 {@code ##} 줄을 그냥 소제목으로 본다
 * @param slots 코드가 값을 채우는 자리. 글에는 {@code {{이름}}} 으로 적는다
 * @param names 글이 꼭 말해야 하는 도구, 칸, 상태의 이름
 * @param kind 관리자 화면이 묶는 종류
 * @param usedBy 관리자 화면에 보일, 이 글을 쓰는 실행의 이름. 공통 지침 절이면 절 목록의 범위가 대신한다
 */
public record InstructionDeclaration(
    InstructionId id, String title, Set<String> parts, Set<String> slots, Set<String> names, InstructionKind kind, String usedBy) {


    private static final Pattern PART = Pattern.compile("(?m)^## (.+?)[ \\t]*$");

    private static final Pattern SLOT = Pattern.compile("\\{\\{([^{}\\n]+)}}");

    public InstructionDeclaration {
        parts = Set.copyOf(parts);
        slots = Set.copyOf(slots);
        names = Set.copyOf(names);
    }


    /** 대화 실행에 넣는 지침이다. 다른 곳에 쓰는 글이면 {@link #usedIn} 을 잇는다. */
    public InstructionDeclaration(InstructionId id, String title, Set<String> parts, Set<String> slots, Set<String> names) {
        this(id, title, parts, slots, names, InstructionKind.RUN, "대화 실행");
    }


    /** 종류와 쓰는 실행의 이름을 정한 선언이다. */
    InstructionDeclaration usedIn(InstructionKind newKind, String runs) {
        return new InstructionDeclaration(id, title, parts, slots, names, newKind, runs);
    }


    /** 이 지시문을 절 하나로 넣을 때의 제목 줄이다. 제목은 선언이 갖고 글에는 적지 않는다. */
    public String heading() {
        return "# " + title;
    }


    /** 글이 이 선언과 어긋난 점이다. 문장과 자리, 이름만 적고 본문은 적지 않는다. 맞으면 빈 목록이다. */
    public List<String> problems(String body) {
        if (body.isBlank()) {
            return List.of("글이 비었다");
        }
        List<String> problems = new ArrayList<>();
        if (!parts.isEmpty()) {
            compare(problems, "문장", parts, found(PART, body));
            Map<String, String> sentences = new LinkedHashMap<>();
            if (!split(body, sentences)) {
                problems.add("문장의 이름이 겹치거나 첫 이름 앞에 글이 있다");
            }
            sentences.entrySet().stream().filter(sentence -> sentence.getValue().isEmpty()).forEach(sentence -> problems.add("빈 문장: " + sentence.getKey()));
        }
        compare(problems, "자리", slots, found(SLOT, body));
        new TreeSet<>(names).stream()
            .filter(name -> !Pattern.compile("(?<![A-Za-z0-9_])" + Pattern.quote(name) + "(?![A-Za-z0-9_])").matcher(body).find())
            .forEach(name -> problems.add("코드가 쓰는 이름이 없다: " + name));
        return List.copyOf(problems);
    }


    /**
     * 그 이름의 문장에 값을 채운 글이다. 이름 줄과 문장 앞뒤의 빈 줄은 뺀다. 채운 값 안의 글은 자리로 다시 읽지 않는다.
     *
     * @throws IllegalArgumentException 그 이름의 문장이 없거나 자리에 넣을 값이 없을 때. 메시지에 본문을 담지 않는다
     */
    String part(String body, String name, Map<String, String> values) {
        Map<String, String> sentences = new LinkedHashMap<>();
        split(body, sentences);
        String text = sentences.get(name);
        if (text == null) {
            throw new IllegalArgumentException(id + " 에 없는 문장이다: " + name);
        }
        return fill(text, values);
    }


    /**
     * 이 지시문의 글에서 자리를 값으로 채운 글이다. 채운 값 안의 글은 자리로 다시 읽지 않는다.
     *
     * @throws IllegalArgumentException 자리에 넣을 값이 없을 때. 메시지에 본문을 담지 않는다
     */
    public String fill(String text, Map<String, String> values) {
        return SLOT.matcher(text).replaceAll(slot -> {
            String value = values.get(slot.group(1));
            if (value == null) {
                throw new IllegalArgumentException(id + " 의 자리에 넣을 값이 없다: " + slot.group(1));
            }
            return Matcher.quoteReplacement(value);
        });
    }


    /** 본문을 이름마다의 문장으로 나눠 담는다. 이름이 겹치거나 첫 이름 앞에 글이 있어 버려지는 글이 있으면 거짓이다. */
    private static boolean split(String body, Map<String, String> sentences) {
        Matcher matcher = PART.matcher(body);
        String name = null;
        int from = 0;
        boolean whole = true;
        while (matcher.find()) {
            whole &= put(sentences, name, body.substring(from, matcher.start()).strip());
            name = matcher.group(1);
            from = matcher.end();
        }
        return put(sentences, name, body.substring(from).strip()) && whole;
    }


    private static boolean put(Map<String, String> sentences, String name, String text) {
        return name == null ? text.isEmpty() : sentences.putIfAbsent(name, text) == null;
    }


    private static void compare(List<String> problems, String kind, Set<String> declared, Set<String> found) {
        new TreeSet<>(declared).stream().filter(name -> !found.contains(name)).forEach(name -> problems.add("없는 " + kind + ": " + name));
        found.stream().filter(name -> !declared.contains(name)).forEach(name -> problems.add("모르는 " + kind + ": " + name));
    }


    private static Set<String> found(Pattern pattern, String body) {
        Set<String> names = new TreeSet<>();
        Matcher matcher = pattern.matcher(body);
        while (matcher.find()) {
            names.add(matcher.group(1));
        }
        return names;
    }
}

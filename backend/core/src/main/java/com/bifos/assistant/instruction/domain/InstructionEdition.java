package com.bifos.assistant.instruction.domain;

import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 판 번호 문서의 내용이다. 지금 쓰는 모든 {@code <열쇠>@<모양 번호>} 와 그 {@code revision} 을 갖는다. 이 문서의 {@code revision} 이 판 번호다.
 *
 * <p>옛 모양 번호의 글도 목록에 남긴다. 앞 이미지로 되돌리면 그 코드가 자기 번호의 글을 찾는다.
 */
public record InstructionEdition(SortedMap<InstructionId, Integer> revisions) {

    private static final Pattern LINE = Pattern.compile("(\\S+) r([1-9]\\d{0,8})");


    public InstructionEdition {
        revisions = new TreeMap<>(revisions);
    }


    /**
     * 저장한 목록을 읽는다.
     *
     * @throws IllegalArgumentException 모양이 틀린 줄이 있을 때
     */
    public static InstructionEdition parse(String text) {
        SortedMap<InstructionId, Integer> revisions = new TreeMap<>();
        text.lines().filter(line -> !line.isBlank()).forEach(line -> {
            Matcher matcher = LINE.matcher(line);
            if (!matcher.matches() || revisions.put(InstructionId.parse(matcher.group(1)), Integer.parseInt(matcher.group(2))) != null) {
                throw new IllegalArgumentException("지시문의 판 목록을 읽지 못했다");
            }
        });
        return new InstructionEdition(revisions);
    }


    /** 지시문 하나의 버전만 바꾼 목록이다. */
    public InstructionEdition with(InstructionId id, int revision) {
        SortedMap<InstructionId, Integer> next = new TreeMap<>(revisions);
        next.put(id, revision);
        return new InstructionEdition(next);
    }


    /** 저장할 글이다. 한 줄에 하나씩 열쇠 순으로 적는다. */
    public String render() {
        return revisions.entrySet().stream().map(InstructionEdition::line).collect(Collectors.joining("\n"));
    }


    private static String line(Map.Entry<InstructionId, Integer> entry) {
        return entry.getKey() + " r" + entry.getValue();
    }
}

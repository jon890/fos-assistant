package com.bifos.assistant.instruction.domain;

import java.util.Comparator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 지시문 하나의 열쇠와 모양 번호다. {@code connected-facts@1} 처럼 적는다.
 *
 * <p>모양 번호마다 줄을 따로 둔다. 앞 이미지로 되돌린 코드가 자기 번호의 글을 찾게 하려는 것이다.
 *
 * @param key 지시문의 이름. 바꾸지 않는다
 * @param contract 모양 번호. 1 부터다
 */
public record InstructionId(String key, int contract) implements Comparable<InstructionId> {

    /** 지시문 문서의 key 앞에 붙는 글이다. */
    private static final String DOCUMENT_PREFIX = "instruction/";

    /** 판 번호 문서의 key 다. 지시문의 열쇠는 밑줄로 시작하지 않아 겹치지 않는다. */
    public static final String EDITION_DOCUMENT = DOCUMENT_PREFIX + "_edition";

    private static final Pattern KEY = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");

    private static final Pattern TEXT = Pattern.compile("(" + KEY.pattern() + ")@([1-9]\\d{0,5})");

    private static final Comparator<InstructionId> ORDER = Comparator.comparing(InstructionId::key).thenComparingInt(InstructionId::contract);


    public InstructionId {
        if (!KEY.matcher(key).matches() || contract < 1) {
            throw new IllegalArgumentException("지시문의 열쇠나 모양 번호가 틀렸다: " + key + "@" + contract);
        }
    }


    /**
     * {@code <열쇠>@<모양 번호>} 를 읽는다.
     *
     * @throws IllegalArgumentException 모양이 틀렸을 때
     */
    public static InstructionId parse(String text) {
        Matcher matcher = TEXT.matcher(text);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("지시문의 열쇠와 모양 번호를 읽지 못했다");
        }
        return new InstructionId(matcher.group(1), Integer.parseInt(matcher.group(2)));
    }


    /** {@code memory.document_key} 의 값이다. */
    public String documentKey() {
        return DOCUMENT_PREFIX + this;
    }


    /** 이 지시문의 다른 모양 번호다. */
    public InstructionId withContract(int other) {
        return new InstructionId(key, other);
    }


    @Override
    public int compareTo(InstructionId other) {
        return ORDER.compare(this, other);
    }


    @Override
    public String toString() {
        return key + "@" + contract;
    }
}

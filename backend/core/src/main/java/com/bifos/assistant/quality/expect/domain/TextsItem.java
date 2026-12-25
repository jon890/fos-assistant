package com.bifos.assistant.quality.expect.domain;

import java.util.List;
import java.util.stream.Stream;

/** 글 목록을 적는 항목이다. 빈 글과 모르는 자리를 막는다. */
abstract class TextsItem extends ExpectItem<List<String>> {

    TextsItem(ExpectKey<List<String>> key) {
        super(key);
    }


    @Override
    public String problem(List<String> expected) {
        for (String value : expected) {
            if (value.isBlank()) {
                return "has an empty expectation value";
            }
            String slot = SlotNames.problem(value);
            if (slot != null) {
                return slot;
            }
        }
        return null;
    }


    /** {@code |} 로 나누는 항목만 부른다. 양끝이나 이어진 {@code |} 는 빈 말을 만들어 어느 답에나 맞는다. */
    static String emptyAlternative(List<String> expected) {
        return expected.stream().flatMap(TextsItem::alternatives).anyMatch(String::isBlank) ? "has an empty alternative" : null;
    }


    /** {@code |} 로 나눈 말이다. 이 가운데 하나만 맞아도 그 항목을 채운다. */
    static Stream<String> alternatives(String item) {
        return Stream.of(item.split("\\|", -1));
    }
}

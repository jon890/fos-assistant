package com.bifos.assistant.quality.expect.domain;

import java.util.List;
import java.util.function.BiPredicate;

/** 답에 든 서비스 안 주소를 보는 항목이다. */
public final class LinkItem extends TextsItem {

    private final String code;
    /** 답의 주소가 적은 글 하나를 채우는가. */
    private final BiPredicate<List<String>, String> met;


    private LinkItem(ExpectKey<List<String>> key, String code, BiPredicate<List<String>, String> met) {
        super(key);
        this.code = code;
        this.met = met;
    }


    public static LinkItem exact() {
        return new LinkItem(ExpectKeys.LINKS, "MISSING_LINK", List::contains);
    }


    public static LinkItem prefix() {
        return new LinkItem(ExpectKeys.LINK_PREFIXES, "MISSING_LINK", (links, prefix) -> links.stream().anyMatch(link -> link.startsWith(prefix)));
    }


    public static LinkItem noPrefix() {
        return new LinkItem(ExpectKeys.NO_LINK_PREFIXES, "FORBIDDEN_LINK", (links, prefix) -> links.stream().noneMatch(link -> link.startsWith(prefix)));
    }


    /** 답에서 모은 주소는 경로만 남긴 것이라, 바깥 주소를 적으면 옳은 답도 늘 미달이고 없어야 할 주소는 늘 통과한다. */
    @Override
    public String problem(List<String> expected) {
        String problem = super.problem(expected);
        if (problem != null) {
            return problem;
        }
        return expected.stream().allMatch(value -> value.startsWith("/")) ? null : "expects a link that is not a service path";
    }


    @Override
    public List<String> misses(List<String> expected, ExpectSource source) {
        List<String> links = AnswerLinks.of(source.conversation().answer());
        return expected.stream().filter(value -> !met.test(links, value)).map(value -> code + ":" + value).toList();
    }
}

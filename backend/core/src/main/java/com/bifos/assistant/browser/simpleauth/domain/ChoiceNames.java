package com.bifos.assistant.browser.simpleauth.domain;

import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 화면의 글이 본인 정보의 두 선택지 가운데 하나인지 보는 기준이다. 브라우저 서비스의 {@code screen-parts.ts} 의 {@code choiceMatcher} 와 같게 둔다.
 *
 * <p>이름이 같거나 독립된 낱말로 든 글이 선택지다. 사이트가 선택 표시를 띄어쓰기 없이 붙이면 그 이름만 찾지 못해 남은 한쪽만 달라 보인다. 그때는 찾지 못한 이름이 든 글도
 * 선택지로 본다. 두 이름을 모두 찾지 못했을 때는 다른 낱말에 흔히 드는 한 글자 이름을 넓게 찾지 않는다.
 */
public final class ChoiceNames {

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static final String SPACE = "[\\s\\p{Z}]";

    private final List<Name> names;


    private record Name(Pattern word, Pattern part, boolean loose) {
    }


    private ChoiceNames(List<Name> names) {
        this.names = names;
    }


    /**
     * 함께 보이는 글로 기준을 정한다.
     *
     * @param pair 두 선택지의 원래 이름
     * @param texts 한 화면의 단추와 라디오 이름 전부, 또는 고르기 칸 하나의 선택지 전부
     */
    public static ChoiceNames of(List<String> pair, List<String> texts) {
        List<Pattern> words = pair.stream().map(name -> Pattern.compile(word(name), FLAGS)).toList();
        List<Boolean> clear = words.stream().map(word -> texts.stream().anyMatch(text -> word.matcher(text).find())).toList();
        return new ChoiceNames(IntStream.range(0, pair.size()).mapToObj(at -> {
            String name = pair.get(at);
            boolean loose = !clear.get(at) && (clear.contains(true) || name.codePointCount(0, name.length()) > 1);
            return new Name(words.get(at), Pattern.compile(Pattern.quote(name), FLAGS), loose);
        }).toList());
    }


    /** 앞뒤에 글자나 숫자가 붙지 않은 이름을 찾는 식이다. */
    public static String word(String name) {
        return "(?<![\\p{L}\\p{N}])" + Pattern.quote(name) + "(?![\\p{L}\\p{N}])";
    }


    /**
     * 본문에서 선택지 이름이 이어진 자리를 찾는 식이다. 선택 표시는 이름 앞뒤의 줄바꿈도 바꾸므로, 이름마다 가리면 남은 공백으로 어느 쪽에 붙었는지 안다. 요소의 이름은 공백을
     * 한 칸으로 줄여 오지만 본문에는 줄바꿈이 남아 공백의 종류는 보지 않는다.
     */
    public static Pattern run(Collection<String> names) {
        List<String> sorted = names.stream().sorted(Comparator.comparingInt(String::length).reversed()).toList();
        List<String> several = sorted.stream().filter(name -> name.codePointCount(0, name.length()) > 1).toList();
        String bounded = "(?<![\\p{L}\\p{N}])" + repeated(sorted) + "(?![\\p{L}\\p{N}])";
        return Pattern.compile(SPACE + "*(?:" + bounded + (several.isEmpty() ? "" : "|" + repeated(several)) + ")", FLAGS);
    }


    private static String repeated(List<String> names) {
        return names.stream().map(name -> Arrays.stream(name.split(SPACE + "+")).map(Pattern::quote).collect(Collectors.joining(SPACE + "+")))
            .collect(Collectors.joining("|", "(?:(?:", ")" + SPACE + "*)+"));
    }


    /** 두 선택지 가운데 하나인가. */
    public boolean matches(String text) {
        return names.stream().anyMatch(name -> is(name, text));
    }


    /** 두 선택지가 모두 든 목록인가. */
    public boolean allIn(List<String> texts) {
        return names.stream().allMatch(name -> texts.stream().anyMatch(text -> is(name, text)));
    }


    private boolean is(Name name, String text) {
        return name.word().matcher(text).find()
            || name.loose() && name.part().matcher(text).find() && names.stream().noneMatch(each -> each.word().matcher(text).find());
    }
}

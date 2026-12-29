package com.bifos.assistant.chat.turn.application.dto;

import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 메시지 안의 {@code /이름} 으로 부른 스킬 커맨드다. 근거는 ADR-035 에 있다.
 *
 * <p>이름 뒤에 공백이나 끝이 올 때만 커맨드다. {@code /usr/bin} 처럼 이름 뒤에 곧바로 다른 글자가 오면
 * 커맨드가 아니다. 이름 규칙은 올린 스킬의 이름 규칙과 같다.
 *
 * @param name 스킬 이름
 * @param rest 커맨드를 뺀 나머지 글
 */
public record SkillCommand(String name, String rest) {

    private static final Pattern COMMAND = Pattern.compile("^/([a-z0-9][a-z0-9-]{0,63})(\\s|$)");

    private static final Pattern CANDIDATE = Pattern.compile(
        "(?:^|(?<=[ \\t\\n\\x0B\\f\\r]))/([a-z0-9][a-z0-9-]{0,63})(?=[ \\t\\n\\x0B\\f\\r]|\\z)(?! · )");
    /** 울타리를 친 코드 블록과, 네 칸 이상이나 탭으로 들여 쓴 줄이다. 웹의 {@code skill-command.ts} 와 같다. */
    private static final Pattern CODE = Pattern.compile(
        "(?:^|(?<=[\\r\\n]))[ \\t]{0,3}(`{3,}|~{3,})[^\\r\\n]*(?:\\r\\n|[\\r\\n]|\\z)[\\s\\S]*?"
            + "(?:(?:^|(?<=[\\r\\n]))[ \\t]{0,3}\\1[`~]*[ \\t]*(?=[\\r\\n]|\\z)|\\z)"
            + "|(?:^|(?<=[\\r\\n]))(?: {4}| {0,3}\\t)[^\\r\\n]*");


    /** 사람이 쓴 글 하나에서 코드 블록을 건너뛰고 처음으로 켜진 스킬을 고른다. 후보가 있을 때만 이름 목록을 확인한다. */
    public static Optional<SkillCommand> findEnabled(String text, Predicate<String> enabled) {
        return text == null ? Optional.empty() : findEnabled(text, new SkillScope.Typed(List.of(new SkillScope.Span(0, text.length(), false))), enabled);
    }


    /**
     * 여러 글을 합친 본문에서 사람이 쓴 글만 하나씩 본다. 코드 블록도 글마다 따로 찾아, 앞 글이 닫지 않은 코드 블록이 뒤 글의 커맨드를 가리지 않는다. 고른 커맨드를 뺀 나머지는 본문 전체다.
     */
    public static Optional<SkillCommand> findEnabled(String text, SkillScope.Typed typed, Predicate<String> enabled) {
        for (SkillScope.Span span : typed.spans()) {
            Matcher found = candidateIn(text.substring(span.start(), span.end()), span.headOnly(), enabled);
            if (found != null) {
                String rest = text.substring(0, span.start() + found.start()) + text.substring(span.start() + found.end());
                return Optional.of(new SkillCommand(found.group(1), rest.strip()));
            }
        }
        return Optional.empty();
    }


    /** 글 하나에서 코드 블록 밖의 처음으로 켜진 후보다. 없으면 null 이다. */
    private static Matcher candidateIn(String text, boolean headOnly, Predicate<String> enabled) {
        Matcher candidates = CANDIDATE.matcher(text);
        Matcher blocks = CODE.matcher(text);
        boolean hasBlock = blocks.find();
        while (candidates.find() && (!headOnly || candidates.start() == 0)) {
            while (hasBlock && blocks.end() <= candidates.start()) {
                hasBlock = blocks.find();
            }
            if ((!hasBlock || candidates.start() < blocks.start()) && enabled.test(candidates.group(1))) {
                return candidates;
            }
        }
        return null;
    }


    /** 메시지가 커맨드 모양이면 그 이름과 나머지 글을 낸다. 아니면 빈 값이다. */
    public static Optional<SkillCommand> parse(String text) {
        if (text == null) {
            return Optional.empty();
        }
        Matcher matcher = COMMAND.matcher(text);
        if (!matcher.lookingAt()) {
            return Optional.empty();
        }
        return Optional.of(new SkillCommand(matcher.group(1), text.substring(matcher.end()).strip()));
    }


    /**
     * Hermes 에 보낼 입력이다. API server 는 입력의 {@code /} 를 해석하지 않으므로 모델이 {@code skill_view} 로
     * 스킬을 읽게 문장으로 바꾼다. 나머지 글이 없으면 스킬의 절차를 처음부터 진행하게 한다.
     */
    public String hermesInput() {
        String invoked = "사용자가 `" + name + "` 스킬을 호출했다. `skill_view(name=\"" + name + "\")` 로 스킬을 읽고 ";
        if (rest.isEmpty()) {
            return invoked + "스킬의 절차를 처음부터 진행한다.";
        }
        return invoked + "그 절차대로 다음을 한다: " + rest;
    }
}

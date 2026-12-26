package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.proactive.check.application.dto.CheckResultRead;
import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 살펴보기 답 끝의 {@code <fos-check-result>} 블록을 읽는다. 형식은 ADR-081 과 {@code docs/features/proactive/proactive/flow.md}
 * 의 「결과 계약」 이 갖는다. 여기서는 답에서 블록을 찾고, 블록 안의 칸과 상한은 {@link CheckResultFields} 가 읽는다.
 *
 * <p>상한을 넘는 글은 잘라 읽고 넘는 배열 원소는 버린다. 블록을 읽지 못한 것으로 보는 경우는 답이 비었거나, 블록이 없거나,
 * JSON 이 아니거나, {@code version} 이 1, 2, 3이 아니거나, {@code outcome} 이 없거나 모르는 값일 때뿐이고 그 까닭을
 * {@link CheckInvalidReason} 으로 돌려준다. 읽지 못해도 예외를 밖으로 던지지 않는다.
 *
 * <p>태그 글자 사이에 낀 보이지 않는 서식 문자(Unicode {@code Cf}. 폭 없는 공백, U+FEFF 등)는 무시한다. 모델이 여는 태그 가운데에
 * U+FEFF 를 끼워 낸 답이 운영에서 블록 없음으로 떨어진 적이 있다. 태그 밖의 글은 그대로 검사한다.
 */
@Component
public class CheckResultParser {

    public static final String OPEN_TAG = "<fos-check-result>";
    public static final String CLOSE_TAG = "</fos-check-result>";

    /** JSON 객체 뒤에 남는 글이 있으면 읽지 않는다. 여는 태그를 넓혀 볼 때 두 블록에 걸친 범위를 받지 않게 한다. */
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build();

    private static final Pattern LOOSE_OPEN_TAG = looseTag(OPEN_TAG);
    private static final Pattern LOOSE_CLOSE_TAG = looseTag(CLOSE_TAG);

    private static final String CODE_FENCE = "```";


    /**
     * 마지막 블록을 읽는다. 블록이 없거나 읽지 못하면 그 까닭을 돌려준다.
     *
     * <p>마지막 닫는 태그를 먼저 찾고 그 앞의 가장 가까운 여는 태그를 고른다. 블록 뒤의 모델 글이 여는 태그를 말해도 블록을 읽는다.
     * 그 사이가 JSON 객체 하나가 아니면 그 앞의 여는 태그로 하나씩 넓혀 본다. JSON 문자열 값이 여는 태그 글을 담아도 블록을 읽기
     * 위해서다. 넓힌 범위에 앞 블록의 닫는 태그가 들면 JSON 뒤에 남는 글이 있어 읽지 않으므로, 마지막 블록이 깨졌을 때 앞 블록을 대신
     * 읽지 않는다.
     */
    public CheckResultRead read(String answer) {
        if (answer == null || answer.isBlank()) {
            return CheckResultRead.invalid(CheckInvalidReason.EMPTY_ANSWER);
        }
        String text = canonicalTags(answer);
        int close = text.lastIndexOf(CLOSE_TAG);
        int open = close < 0 ? -1 : text.lastIndexOf(OPEN_TAG, close - OPEN_TAG.length());
        if (open < 0) {
            return CheckResultRead.invalid(CheckInvalidReason.NO_BLOCK);
        }
        for (; open >= 0; open = text.lastIndexOf(OPEN_TAG, open - 1)) {
            JsonNode root = objectOf(text.substring(open + OPEN_TAG.length(), close));
            if (root != null) {
                return CheckResultFields.blockOf(root);
            }
        }
        return CheckResultRead.invalid(CheckInvalidReason.NOT_JSON);
    }


    /**
     * 결과 블록 앞의 글이다. 첫 여는 태그부터 끝까지를 떼고 앞뒤 공백을 뗀다. 블록을 감싼 코드 펜스의 여는 줄이 끝에 남으면 그 줄도 뗀다. 태그가
     * 없으면 원문의 앞뒤 공백만 뗀다. 블록이 없거나 읽지 못한 승인 뒤 이어진 답을 자세히 보기에 둘 때, 블록의 JSON 이 보이지 않게 쓴다.
     */
    public String withoutBlock(String answer) {
        if (answer == null) {
            return "";
        }
        String text = canonicalTags(answer);
        int open = text.indexOf(OPEN_TAG);
        String before = (open < 0 ? text : text.substring(0, open)).strip();
        int lastLine = before.lastIndexOf('\n') + 1;
        if (open >= 0 && before.startsWith(CODE_FENCE, lastLine)) {
            before = before.substring(0, lastLine).strip();
        }
        return before;
    }


    /** 태그 글자 사이에 서식 문자가 몇 개든 끼어도 맞는 패턴이다. */
    private static Pattern looseTag(String tag) {
        return Pattern.compile(tag.chars()
            .mapToObj(ch -> Pattern.quote(Character.toString(ch)))
            .collect(Collectors.joining("\\p{Cf}*")));
    }


    /** 서식 문자가 낀 태그를 원래 태그로 바꾼다. 태그 밖의 글은 건드리지 않는다. */
    private static String canonicalTags(String answer) {
        String opened = LOOSE_OPEN_TAG.matcher(answer).replaceAll(Matcher.quoteReplacement(OPEN_TAG));
        return LOOSE_CLOSE_TAG.matcher(opened).replaceAll(Matcher.quoteReplacement(CLOSE_TAG));
    }


    /** 태그 사이의 글이 JSON 객체 하나이면 그 객체다. 아니면 null 이다. */
    private static JsonNode objectOf(String between) {
        String body = stripFence(between.strip());
        try {
            JsonNode root = JSON.readTree(body);
            return root != null && root.isObject() ? root : null;
        } catch (JacksonException ex) {
            return null;
        }
    }


    /** 앞뒤를 코드 울타리({@code ```json} 등)로 감쌌으면 벗긴다. */
    private static String stripFence(String body) {
        if (!body.startsWith(CODE_FENCE)) {
            return body;
        }
        int lineEnd = body.indexOf('\n');
        String inner = lineEnd < 0 ? "" : body.substring(lineEnd + 1).strip();
        return inner.endsWith(CODE_FENCE)
            ? inner.substring(0, inner.length() - CODE_FENCE.length()).strip()
            : inner;
    }
}

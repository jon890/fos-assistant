package com.bifos.assistant.proactive.check.domain;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 비서 제안의 근거 글이다. 숨김과 시작을 맞추는 열쇠로 쓴다. 답을 읽을 때({@link SuggestionBlock})와 카드를 저장할 때, 지난 제안을 입력에 보일 때 같은 꼴을 쓴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SuggestionBasis {

    static final int MAX = 120;
    private static final Pattern ALLOWED = Pattern.compile(
        "(?:knowledge|memory|mail|order|work|connector):\\S.*|ask:a\\d+|public:\\S.*@\\d{4}-\\d{2}(?:-\\d{2})?");
    private static final String ASK = "ask:";


    /** 지난 부탁 하나를 근거로 댄 카드의 부탁 번호다({@code a3}). 다른 종류의 근거면 비어 있다. 번호가 입력에 있는지는 받는 쪽이 본다. */
    public static Optional<String> askNumber(String basis) {
        return basis != null && basis.startsWith(ASK) ? Optional.of(basis.substring(ASK.length())) : Optional.empty();
    }


    /** 지난 부탁의 근거다. 날마다 바뀌는 입력의 번호 대신 메시지 번호로 적어, 숨김과 시작이 다음 날에도 같은 부탁에 걸린다. */
    public static String ofAsk(Long messageId) {
        return ASK + messageId;
    }


    /** 근거 글을 정규화한다. 앞뒤 빈칸을 떼고 소문자로 바꾼다. */
    static String normalize(String basis) {
        return basis.strip().toLowerCase(Locale.ROOT);
    }


    /** 정규화한 근거가 비서가 댈 수 있는 종류의 꼴이고 길이 안인가. 근거가 실제로 있는지는 보지 않는다. */
    static boolean allowed(String basis) {
        return basis.codePointCount(0, basis.length()) <= MAX && ALLOWED.matcher(basis).matches();
    }
}

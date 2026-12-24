package com.bifos.assistant.chat.search.application.dto;

import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.Sha256;
import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 지난 대화 찾기의 물음이다. 사용자나 대화를 가리키는 칸은 없다.
 *
 * @param query 찾을 낱말. 비면 null 이고 기간 안의 최근 이야기를 찾는다
 * @param from 찾을 첫날(서비스 시간대). 없으면 처음부터
 * @param to 찾을 마지막 날. 없으면 지금까지
 * @param cursor 앞 찾기가 준 이어 볼 자리. 없으면 null
 */
public record PastSearchQuery(String query, LocalDate from, LocalDate to, String cursor) {


    /** 앞은 새 구간의 자리({@code 줄}), 뒤는 고정한 구간의 자리({@code 첫 줄-마지막 줄-준 건수})다. 끝에 질문과 기간의 지문이 붙는다. */
    private static final Pattern CURSOR = Pattern.compile("(?:([0-9]{1,18})|([0-9]{1,18})-([0-9]{1,18})-([0-9]{1,4}))\\.([0-9a-f]{16})");

    /** 다음 찾기가 그 자리부터 잇게 하는 글이다. 자리와 질문, 기간의 지문만 담는다. */
    public String cursorAt(PastSearchPlace place) {
        String at = place.pinned() ? place.first() + "-" + place.last() + "-" + place.given() : String.valueOf(place.last());
        return at + "." + fingerprint();
    }


    /**
     * 이어 볼 자리다.
     *
     * @throws ApiException {@link ErrorCode#VALIDATION_FAILED}. 읽지 못하거나 질문이나 기간이 바뀐 자리일 때
     */
    public PastSearchPlace place() {
        if (cursor == null) {
            return PastSearchPlace.START;
        }
        Matcher matcher = CURSOR.matcher(cursor);
        if (!matcher.matches() || !matcher.group(5).equals(fingerprint())) {
            throw invalidCursor();
        }
        if (matcher.group(1) != null) {
            return PastSearchPlace.before(Long.parseLong(matcher.group(1)));
        }
        PastSearchPlace pinned = new PastSearchPlace(Long.parseLong(matcher.group(2)), Long.parseLong(matcher.group(3)), Integer.parseInt(matcher.group(4)));
        // 낱말 없는 찾기는 점수 순서가 없어 고정한 구간을 쓰지 않는다
        if (query == null || pinned.first() < pinned.last()) {
            throw invalidCursor();
        }
        return pinned;
    }


    public static ApiException invalidCursor() {
        return new ApiException(ErrorCode.VALIDATION_FAILED, "the search cursor does not match");
    }


    private String fingerprint() {
        return Sha256.hex(query + "\n" + from + "\n" + to).substring(0, 16);
    }
}

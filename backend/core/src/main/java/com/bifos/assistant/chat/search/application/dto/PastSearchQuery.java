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


    private static final Pattern CURSOR = Pattern.compile("([0-9]{1,18})\\.([0-9a-f]{16})");

    /** 그 줄까지 보았을 때의 이어 볼 자리다. 자리와 질문, 기간의 지문만 담는다. */
    public String cursorAt(long messageId) {
        return messageId + "." + fingerprint();
    }


    /**
     * 이어 볼 자리의 메시지 번호다. 자리가 없으면 상한 없는 값이다.
     *
     * @throws ApiException {@link ErrorCode#VALIDATION_FAILED}. 읽지 못하거나 질문이나 기간이 바뀐 자리일 때
     */
    public long before() {
        if (cursor == null) {
            return Long.MAX_VALUE;
        }
        Matcher matcher = CURSOR.matcher(cursor);
        if (!matcher.matches() || !matcher.group(2).equals(fingerprint())) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "the search cursor does not match");
        }
        return Long.parseLong(matcher.group(1));
    }


    private String fingerprint() {
        return Sha256.hex(query + "\n" + from + "\n" + to).substring(0, 16);
    }
}

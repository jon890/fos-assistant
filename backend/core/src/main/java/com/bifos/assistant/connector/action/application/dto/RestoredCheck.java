package com.bifos.assistant.connector.action.application.dto;

import java.util.List;

/**
 * 예약 작업이 쓰려는 대상을 되살린 기록과 견준 결과다.
 *
 * @param readable 견줄 수 있었는가. 거짓이면 쓰지 않는다
 * @param unreadableRecord 견주지 못한 까닭이 번호를 알 수 없는 되살린 기록인가. 거짓이면 이번 호출의 번호를 읽지 못했다
 * @param restored 이번 대상 가운데 되살린 번호
 */
public record RestoredCheck(boolean readable, boolean unreadableRecord, List<String> restored) {


    public static final RestoredCheck UNREADABLE_CALL = new RestoredCheck(false, false, List.of());
    public static final RestoredCheck UNREADABLE_RECORD = new RestoredCheck(false, true, List.of());

    public static RestoredCheck of(List<String> restored) {
        return new RestoredCheck(true, false, List.copyOf(restored));
    }
}

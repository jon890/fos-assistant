package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.domain.BrowserKey;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * 비서가 읽은 화면에서 고른 칸과 단추다. 값은 없다.
 *
 * @param work 일의 번호. 앞 실행을 알 수 없는 이어 가기면 null 이다
 * @param executionId 부른 실행. 작업 기록과 로그인 유지 기록에 남긴다
 * @param screen 고른 번호가 있는 화면
 * @param submitRef 누를 단추. 누르지 않으면 null 이다
 * @param keepRef 켤 로그인 유지 선택. 없으면 null 이다
 * @param humanHeld 로그인 카드가 지금 그 화면에서 사람을 기다리는가. 내기 바로 전에 다시 묻는다
 */
public record ValueFillRequest(BrowserKey browserKey, String work, Long executionId, ScreenRead screen, List<Field> fields, String submitRef,
    String keepRef, BooleanSupplier humanHeld) {

    public ValueFillRequest {
        fields = List.copyOf(fields);
    }


    /** 칸 하나와 넣을 값의 종류({@code username}, {@code password})다. */
    public record Field(String ref, String kind) {
    }
}

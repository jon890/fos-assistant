package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import java.util.Objects;

/**
 * 화면 조작 단계를 작업 기록에 남길 맥락이다(ADR-20261203 / work-log). 단계마다 키는 {@code keyPrefix + ":" + 단계 번호} 다.
 *
 * @param context 부르는 쪽의 실행 맥락. 승인 카드면 승인 줄의 origin 실행이다
 * @param keyPrefix 그 조작 하나를 가리키는 키. 승인 카드면 승인 줄 번호, 카드 없는 도구면 도구 호출 키다
 */
public record PageActLog(WorkLogContext context, String keyPrefix) {

    public PageActLog {
        Objects.requireNonNull(context, "page act log context");
        Objects.requireNonNull(keyPrefix, "page act log key");
    }
}

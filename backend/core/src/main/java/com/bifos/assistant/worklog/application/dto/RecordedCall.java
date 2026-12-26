package com.bifos.assistant.worklog.application.dto;

import com.bifos.assistant.worklog.domain.type.WorkLogResult;

/**
 * 작업 기록 한 줄의 결과와 푼 원문이다. 원문은 부르는 쪽이 필요한 칸만 꺼내 쓰고 로그에 남기지 않는다.
 *
 * @param target 기록할 때의 플러그인 이름
 * @param result 결과. 아직 오지 않았으면 null
 * @param raw 가린 인자 글. 원문을 지웠거나, 앞부분만 남겼거나, 풀지 못했으면 null
 * @param erased 대화를 지워 원문을 지웠는가
 */
public record RecordedCall(String target, WorkLogResult result, String raw, boolean erased) {

    @Override
    public String toString() {
        return "RecordedCall[target=" + target + ", result=" + result + ", erased=" + erased + "]";
    }
}

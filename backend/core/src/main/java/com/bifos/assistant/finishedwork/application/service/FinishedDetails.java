package com.bifos.assistant.finishedwork.application.service;

import com.bifos.assistant.shared.contract.chat.FinishedDetail;
import com.bifos.assistant.shared.contract.chat.FinishedLine;
import com.bifos.assistant.shared.contract.chat.FinishedMember;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 완료한 일 줄의 펼친 내용이다. 생성 record 에는 종류별 공장이 없어 여기 둔다.
 * 쓰지 않는 칸은 null 이나 빈 목록이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class FinishedDetails {

    /** 승인한 일이 결과 모름일 때, 원고 저장 카드가 보이던 안내다. */
    public static final String CONTENT_DRAFT_NOTICE = "CONTENT_DRAFT";

    /** 승인한 일이 결과 모름일 때, 원고 저장이 아닌 카드가 보이던 안내다. */
    public static final String ACTION_NOTICE = "ACTION";


    /** 맡긴 일이다. 결과 첫 문장, 실패 코드, 안 줄을 담는다. */
    public static FinishedDetail task(String result, String errorCode, List<FinishedLine> lines) {
        return new FinishedDetail(result, errorCode, null, null, null, null, lines, List.of());
    }


    /** 할 일이다. 기한만 담는다. */
    public static FinishedDetail followUp(Instant dueAt) {
        return new FinishedDetail(null, null, dueAt, null, null, null, List.of(), List.of());
    }


    /** 승인한 일이다. 플러그인 이름, 결과 모름 안내, 까닭 코드, 묶음 건을 담는다. */
    public static FinishedDetail approval(String target, String acknowledgeNotice, String errorCode, List<FinishedMember> members) {
        return new FinishedDetail(null, errorCode, null, target, acknowledgeNotice, null, List.of(), members);
    }


    /** 비서가 한 일이다. 부탁한 말과 쓰기마다 한 줄을 담는다. 대상은 줄이 갖는다. */
    public static FinishedDetail agent(String ask, List<FinishedLine> lines) {
        return new FinishedDetail(null, null, null, null, null, ask, lines, List.of());
    }
}

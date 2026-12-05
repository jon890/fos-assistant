package com.bifos.assistant.chat.nextturn.application.port;

import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.nextturn.application.dto.CheckSpotAnswer;
import java.util.Optional;

/**
 * 점검 자리에서 승인 뒤 이어진 살펴보기의 답을 기본 대화의 결과 메시지로 만든다(check-result-message 설계 「승인 뒤 이어진 답(PR2)」).
 * 결과 블록을 판정하는 {@code proactive} 가 구현한다.
 */
public interface CheckSpotAnswers {

    /**
     * 그 답의 결과 메시지다. 블록이 있으면 살펴보기와 같은 줄 규칙이고, 없으면 답 글을 자세히 보기에 둔다. 남길 것이 없으면 비어 있고, 그때는
     * 기본 대화에 아무것도 적지 않는다.
     */
    Optional<RoomResult> resultOf(CheckSpotAnswer answer);
}

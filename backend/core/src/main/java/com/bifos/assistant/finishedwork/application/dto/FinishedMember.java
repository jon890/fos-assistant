package com.bifos.assistant.finishedwork.application.dto;

import com.bifos.assistant.finishedwork.domain.type.FinishedState;
import java.util.UUID;

/**
 * 승인 묶음 줄의 한 건이다.
 *
 * @param label 대상 이름. 아직 채우지 않았거나 인자 본문이 지워졌으면 null 이고 화면이 「N번째」 를 보인다
 */
public record FinishedMember(UUID actionId, FinishedState state, String label) {
}

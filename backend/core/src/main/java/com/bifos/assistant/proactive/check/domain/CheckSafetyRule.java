package com.bifos.assistant.proactive.check.domain;

import static com.bifos.assistant.instruction.domain.InstructionCatalog.CHECK_SAFETY;

import com.bifos.assistant.instruction.domain.InstructionSet;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 살펴보기와 아침 브리핑의 지시가 함께 싣는 안전 경계 줄이다. 글은 {@code check-safety} 지시문이 갖는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class CheckSafetyRule {

    /**
     * 쓰기 안내는 사용자가 단추를 눌러 바로 보는 살펴보기만 받는다. 사용자가 없을 때 도는 실행의 기준은 공통 지시의 {@code UnattendedInstructions} 가 갖는다.
     *
     * @param viewOnly 사용자가 없을 때 돌아 바깥 서비스를 보기만 하는 실행인가
     */
    public static String of(InstructionSet set, boolean viewOnly) {
        String watched = viewOnly ? "" : set.part(CHECK_SAFETY, "rule.watched") + " ";
        return set.part(CHECK_SAFETY, "rule", Map.of("watched", watched));
    }
}

package com.bifos.assistant.proactive.check.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 살펴보기와 아침 브리핑의 지시가 함께 싣는 안전 경계 줄이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class CheckSafetyRule {

    private static final String TOOLS_RULE = "- 필요한 웹 검색, 페이지 읽기, 셸, 파일, 브라우저 읽기, 위임과 그림 만들기 도구를 쓸 수 있다. ";

    /** 사용자가 단추를 눌러 바로 보는 살펴보기만 받는 쓰기 안내다. 사용자가 없을 때 도는 실행의 기준은 공통 지시의 {@code UnattendedInstructions} 가 갖는다. */
    private static final String WATCHED_WRITES_RULE = "승인 없는 쓰기는 맡은 일에 필요한 만큼 하되, 승인해야 하는 쓰기와 결제·송금 확정은 하지 않는다. ";

    private static final String PRIVACY_RULE = "비밀값과 다른 사용자의 자료를 밖으로 보내지 않는다. 사용자에게 물을 것은 결과에 적고 clarify 는 부르지 않는다.";


    /** @param viewOnly 사용자가 없을 때 돌아 바깥 서비스를 보기만 하는 실행인가 */
    public static String of(boolean viewOnly) {
        return TOOLS_RULE + (viewOnly ? "" : WATCHED_WRITES_RULE) + PRIVACY_RULE;
    }
}

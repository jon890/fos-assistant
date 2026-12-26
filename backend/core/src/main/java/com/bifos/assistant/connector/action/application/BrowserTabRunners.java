package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.connector.action.application.dto.ControlPlaneActionOutcome;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * {@link BrowserPageActRunner} 가 쓰는 실행 직전 판정과 글이다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」). 실행 직전에
 * 스위치를 다시 보고, 꺼졌으면 아무것도 하지 않는다. 결과 글에 탭 제목과 주소를 넣지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BrowserTabRunners {
    static final String SWITCHED_OFF = "에이전트의 브라우저 조작이 꺼져 있어 하지 않았어요. 외부 서비스 연결 화면의 브라우저 칸에서 켠 뒤 다시 부탁해 주세요";
    static final String HELD = "직접 쓰고 계신 화면의 카드를 마친 뒤 다시 부탁해 주세요";


    /** 스위치가 꺼졌으면 실패 결과다. */
    static Optional<ControlPlaneActionOutcome> refused(BrowserAgentControl control, CurrentUser user) {
        return control.status(user).allowed() ? Optional.empty() : Optional.of(ControlPlaneActionOutcome.failed(SWITCHED_OFF, "switched_off"));
    }


    /** 사람 잠금이면 실패 결과로 바꾸고, 다른 오류는 그대로 던진다. 승인 서비스가 정해 둔 실패 글로 적는다. */
    static ControlPlaneActionOutcome held(ApiException ex) {
        if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD) {
            return ControlPlaneActionOutcome.failed(HELD, "human_held");
        }
        throw ex;
    }
}

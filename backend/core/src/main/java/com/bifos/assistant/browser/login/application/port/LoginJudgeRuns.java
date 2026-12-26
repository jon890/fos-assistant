package com.bifos.assistant.browser.login.application.port;

import com.bifos.assistant.browser.login.application.dto.LoginJudgeAnswer;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import java.util.Optional;

/**
 * 로그인 화면 판단을 모델에게 묻는 실행 하나다(docs/features/browser/in-chat-login/design.md 의 「PR8 판단 호출」, 설계 DECISION31). 실행과 에이전트는
 * {@code browser} 보다 위 패키지가 가지므로 {@code connector.handoff} 가 Hermes 실행으로 구현한다. 트랜잭션 밖에서 부른다.
 */
public interface LoginJudgeRuns {

    /**
     * 판단 실행 하나를 돌려 모델의 답 글을 받는다. 답 글은 부르는 쪽이 확인하고, 구현은 그 글과 입력을 실행 사건, 로그, 알림에 남기지 않는다.
     *
     * @return 답 글. 사용자 실행 한도, 20초 상한, 실행 실패, Hermes 가 아닌 에이전트, origin 실행을 찾지 못함은 빈 값이다
     */
    Optional<String> run(LoginJudgeRun run);


    /**
     * {@link #run} 과 같은 실행 하나를 돌리고, 답이 없으면 물었는데 받지 못한 것인지도 알린다. 다시 묻지는 않는다. 구분하지 못하는 구현은 받지 못한 것으로 보지
     * 않는다.
     */
    default LoginJudgeAnswer ask(LoginJudgeRun run) {
        return LoginJudgeAnswer.of(run(run).orElse(null));
    }
}

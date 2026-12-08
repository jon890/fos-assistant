package com.bifos.assistant.testsupport;

import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import com.bifos.assistant.browser.login.application.port.LoginJudgeRuns;
import com.bifos.assistant.connector.handoff.application.HandoffLoginJudgeRuns;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 로그인 판단 실행의 대역이다. 답을 정하지 않으면 운영 구현({@link HandoffLoginJudgeRuns})에 넘겨 다른 테스트가 지금처럼 돈다. 비서 탭의 조작 앞 판단처럼
 * 판단 답을 정해야 하는 테스트만 {@link #answer} 로 정하고, {@code IntegrationTestIsolation} 이 테스트마다 되돌린다.
 */
public final class SwitchableLoginJudgeRuns implements LoginJudgeRuns {

    private final HandoffLoginJudgeRuns real;
    private final AtomicReference<String> answer = new AtomicReference<>();


    public SwitchableLoginJudgeRuns(HandoffLoginJudgeRuns real) {
        this.real = real;
    }


    /** 판단 실행이 이 답 글을 돌려주게 한다. */
    public void answer(String text) {
        answer.set(text);
    }


    public void reset() {
        answer.set(null);
    }


    @Override
    public Optional<String> run(LoginJudgeRun run) {
        String fixed = answer.get();
        return fixed == null ? real.run(run) : Optional.of(fixed);
    }
}

package com.bifos.assistant.testsupport;

import com.bifos.assistant.browser.login.application.dto.LoginJudgeAnswer;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeRun;
import com.bifos.assistant.browser.login.application.port.LoginJudgeRuns;
import com.bifos.assistant.connector.handoff.application.HandoffLoginJudgeRuns;
import com.bifos.assistant.connector.payment.application.PaymentOrderJudge;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * 로그인 판단 실행의 대역이다. 답을 정하지 않으면 운영 구현({@link HandoffLoginJudgeRuns})에 넘겨 다른 테스트가 지금처럼 돈다. 비서 탭의 조작 앞 판단처럼
 * 판단 답을 정해야 하는 테스트만 {@link #answer} 로 정하고, {@code IntegrationTestIsolation} 이 테스트마다 되돌린다.
 *
 * <p>결제 내역 판정은 답을 정하지 않으면 테스트를 실패시킨다. 운영 구현에 넘기면 판정 실패가 애매로 바뀌어, 판정이 필요한 줄을 준 테스트가 까닭 없이 통과할 수 있다. 근거를 적은
 * 빈 내역만 정하지 않아도 비었다고 답한다.
 */
public final class SwitchableLoginJudgeRuns implements LoginJudgeRuns {

    private final HandoffLoginJudgeRuns real;
    private final AtomicReference<Function<LoginJudgeRun, String>> answer = new AtomicReference<>();


    public SwitchableLoginJudgeRuns(HandoffLoginJudgeRuns real) {
        this.real = real;
    }


    /** 판단 실행이 이 답 글을 돌려주게 한다. */
    public void answer(String text) {
        answer.set(run -> text);
    }


    /** 판단 실행이 도는 동안 할 일을 하고 답하게 한다. null 을 주면 시간이 넘은 판단처럼 답이 없다. 판단 사이에 다른 요청이 끼어드는 순서를 만들 때 쓴다. */
    public void answer(Function<LoginJudgeRun, String> run) {
        answer.set(run);
    }


    public void reset() {
        answer.set(null);
    }


    @Override
    public Optional<String> run(LoginJudgeRun run) {
        return Optional.ofNullable(ask(run).text());
    }


    /** 정한 답이 null 이면 물었지만 답을 받지 못한 것으로 본다. */
    @Override
    public LoginJudgeAnswer ask(LoginJudgeRun run) {
        Function<LoginJudgeRun, String> fixed = answer.get();
        if (fixed != null) {
            String text = fixed.apply(run);
            return text == null ? LoginJudgeAnswer.UNANSWERED : LoginJudgeAnswer.of(text);
        }
        if (PaymentOrderJudge.INSTRUCTIONS.equals(run.instructions())) {
            if (run.input().contains("\"lines\":[]")) {
                return LoginJudgeAnswer.of("{\"verdict\": \"NONE\", \"reason\": \"두 내역이 비었다\"}");
            }
            throw new AssertionError("결제 내역 판정의 답을 정하지 않았다. 내역 줄을 보고하는 테스트는 판정 답을 먼저 정한다");
        }
        return real.ask(run);
    }
}

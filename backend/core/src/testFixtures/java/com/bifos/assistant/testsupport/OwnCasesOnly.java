package com.bifos.assistant.testsupport;

import java.lang.reflect.Method;
import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * 하위 클래스가 직접 선언한 검사만 돌린다. 준비 코드를 쓰려고 다른 검사 클래스를 상속할 때 {@code @ExtendWith} 로 단다. JUnit 은 상위 클래스의 검사를 하위 클래스에서 모두
 * 다시 돌기 때문이다.
 */
public class OwnCasesOnly implements ExecutionCondition {

    @Override
    public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
        if (!(context.getElement().orElse(null) instanceof Method method) || method.getDeclaringClass().equals(context.getRequiredTestClass())) {
            return ConditionEvaluationResult.enabled("이 클래스의 검사다");
        }
        return ConditionEvaluationResult.disabled("상위 클래스에서 도는 검사다: " + method.getName());
    }
}

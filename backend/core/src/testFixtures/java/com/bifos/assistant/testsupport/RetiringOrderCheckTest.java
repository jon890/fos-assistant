package com.bifos.assistant.testsupport;

import com.bifos.assistant.connector.payment.application.port.RetiringOrderChecker;
import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** 이전 주문 종료 흐름에서 확인 결과만 대체하는 통합 검사 설정이다. */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@MockitoBean(types = RetiringOrderChecker.class)
public @interface RetiringOrderCheckTest {
}

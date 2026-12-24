package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.hermes.infra.HttpHermesConnectorClient;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

/**
 * 준비에 걸린 시간과 관계없는 금융 왕복 검사의 준비다. 준비 HTTP 가 제품의 읽기 제한 2초를 넘겨도 결과가 같게 한다.
 *
 * <p>제품의 읽기 제한은 밖에서 값을 받지 않아 이 검사의 클라이언트에서만 늘린다. 대시보드 plugin 이 준비 자식에 거는 2초는 늘리지 않으므로
 * 자식이 2초를 넘기면 여전히 실패한다. 제품의 두 제한은 {@link FinancialPrepareTimeLimitTest} 가 본다.
 */
abstract class UntimedPrepareTestBase extends FinancialConnectorTestBase {
    private static final String PREPARE_CLIENT = "prepareClient";
    private static final Duration UNTIMED = Duration.ofSeconds(30);
    private Object productPrepareClient;


    @Override
    @BeforeEach
    void setupProducer() throws Exception {
        super.setupProducer();
        productPrepareClient = ReflectionTestUtils.getField(client, PREPARE_CLIENT);
        liftReadTimeout(client);
    }


    /** 준비 HTTP 의 읽기 제한을 늘린다. */
    static void liftReadTimeout(HttpHermesConnectorClient client) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(UNTIMED);
        ReflectionTestUtils.setField(client, PREPARE_CLIENT, RestClient.builder().requestFactory(factory).build());
    }


    /** 이 검사만 준비 HTTP 를 제품의 읽기 제한으로 되돌린다. */
    void restoreReadTimeout() {
        ReflectionTestUtils.setField(client, PREPARE_CLIENT, productPrepareClient);
    }
}

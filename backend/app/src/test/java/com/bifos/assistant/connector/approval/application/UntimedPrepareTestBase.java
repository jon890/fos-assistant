package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.hermes.infra.HttpHermesConnectorClient;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClient;

/**
 * 준비에 걸린 시간과 관계없는 금융 왕복 검사의 준비다. 느린 컴퓨터에서 준비 자식이 제품의 2초 제한을 넘겨도 결과가 같게 한다.
 *
 * <p>제한은 Control Plane 의 준비 HTTP 와 대시보드 plugin 두 곳에 있고, 둘 다 밖에서 값을 받지 않는다. 제품 코드를 바꾸지 않고 이 검사의
 * 클라이언트와 plugin 프로세스에서만 늘린다. 제품의 2초 제한은 {@link FinancialPrepareTimeLimitTest} 와
 * {@link FinancialConditionalProducerRoundTripTest#slowPrepareStoresNothing()} 이 본다.
 */
abstract class UntimedPrepareTestBase extends FinancialConnectorTestBase {
    private static final String PREPARE_CLIENT = "prepareClient";
    private static final Duration UNTIMED = Duration.ofSeconds(35);
    /** 상위 클래스가 띄우는 fixture 디렉터리에서 이 패키지까지의 경로다. */
    private static final String HERE = "../../../../../backend/app/src/test/java/com/bifos/assistant/connector/approval/application/";
    private Object productPrepareClient;


    @Override
    @BeforeEach
    void setupProducer() throws Exception {
        super.setupProducer();
        productPrepareClient = ReflectionTestUtils.getField(client, PREPARE_CLIENT);
        liftReadTimeout(client);
    }


    @Override
    String pluginScript() {
        return untimed("untimed_producer_plugin.py");
    }


    static String untimed(String script) {
        return HERE + script;
    }


    /** 준비 HTTP 의 읽기 제한을 plugin 쪽 제한보다 길게 늘린다. */
    static void liftReadTimeout(HttpHermesConnectorClient client) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(UNTIMED);
        ReflectionTestUtils.setField(client, PREPARE_CLIENT, RestClient.builder().requestFactory(factory).build());
    }


    /** 이 검사만 준비 HTTP 를 제품의 읽기 제한으로 되돌린다. plugin 쪽 제한은 늘린 그대로라 읽기 제한만 걸린다. */
    void restoreReadTimeout() {
        ReflectionTestUtils.setField(client, PREPARE_CLIENT, productPrepareClient);
    }
}

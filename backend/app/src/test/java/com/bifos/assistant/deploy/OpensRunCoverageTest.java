package com.bifos.assistant.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.web.OpensRun;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * 받지 않는 동안 거절할 요청을 설계의 표로 고정한다(무중단 배포 설계 「막는 세 갈래와 마지막 그물」). 실행을 여는 요청을 새로 만들면 이 표와
 * 설계의 표를 함께 고친다.
 */
@BackendIntegrationTest
class OpensRunCoverageTest {

    private static final Set<String> EXPECTED = Set.of(
        "ChatController#send",
        "ChatController#stream",
        "ChatController#retryQuestion",
        "ChatController#retryDelivery",
        "PendingMessageController#enqueue",
        "PendingMessageController#send",
        "ConnectorActionController#approve",
        "ProductOfferController#choose",
        "ProductOfferController#preview",
        "ProductOfferController#commitChoice",
        "ProductOfferController#confirmPrice",
        "ProductOfferController#decidePurchase",
        "ConnectorActionController#reject",
        "ConnectorActionController#acknowledge",
        "WorkTreeController#retry",
        "SkillDelegationController#delegate",
        "ProactiveCheckController#start",
        "TaskController#runNow",
        "BriefingController#runNow",
        "QualityAdminController#startCheck",
        "QualityAdminController#retryCheck",
        "QualityAdminController#startEval",
        "QualityAdminController#startScenario");

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    RequestMappingHandlerMapping mappings;


    @Test
    @DisplayName("OpensRun 은 설계 표의 요청에만 붙어 있다")
    void annotatesExactlyTheDesignTable() {
        Set<String> annotated = new TreeSet<>();
        for (HandlerMethod method : mappings.getHandlerMethods().values()) {
            if (method.hasMethodAnnotation(OpensRun.class)) {
                annotated.add(method.getBeanType().getSimpleName() + "#" + method.getMethod().getName());
            }
        }
        assertThat(annotated).containsExactlyInAnyOrderElementsOf(EXPECTED);
    }
}

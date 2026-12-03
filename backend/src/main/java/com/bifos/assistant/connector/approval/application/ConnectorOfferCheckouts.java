package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.dto.OfferCheckout;
import com.bifos.assistant.connector.connection.application.ConnectorManifests;
import com.bifos.assistant.connector.connection.domain.HermesToolName;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionGuard;
import com.bifos.assistant.connector.financial.application.ConnectorExecutionSnapshot;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 상품 고르기 카드의 판매처 단추가 지금 주문서 준비 경로로 승인 카드를 연다(docs/features/connectors/purchase-flow/design.md 의 「PR3 상품
 * 고르기 카드」).
 *
 * <p>준비는 카드를 띄운 실행의 것으로 부르고, 주인과 바인딩, 연결, 금융 보호 확인은 모델의 준비 호출과 같게 다시 본다. 한 카드는 승인 줄
 * 하나만 연다. 같은 카드의 다시 오기는 카드 번호로 만든 중복 키가 같은 줄로 묶는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ConnectorOfferCheckouts {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConnectorFinancialProducer producer;
    private final ConnectorBindingRepository bindings;
    private final AgentExecutionRepository executions;
    private final ConnectorActionRepository actions;
    private final ConnectorExecutionGuard guard;
    private final HermesConnectorClient hermes;
    private final PlatformTransactionManager transactionManager;


    /**
     * 그 판매처의 상품 하나로 주문서 승인 카드를 연다. 트랜잭션 밖에서 부른다.
     *
     * @return 연 승인 줄. 준비가 거절되거나 승인 카드를 만들지 못했으면 빈 값이다
     */
    public Optional<OfferCheckout> open(UUID offerId, Long originExecutionId, Long bindingId, String url, List<String> options,
        int quantity) {
        try {
            var read = new TransactionTemplate(transactionManager);
            read.setReadOnly(true);
            var binding = read.execute(status -> bindings.findById(bindingId)
                .map(found -> new Target(found.connection().connectorId(), found.mcpServer(), found.agent().hermesProfile()))
                .orElseThrow());
            var manifest = ConnectorManifests.find(hermes, binding.connectorId()).orElseThrow();
            var contract = guard.read(manifest);
            String tool = contract.operations().keySet().stream()
                .filter(name -> ConnectorExecutionSnapshot.CHECKOUT.equals(contract.kind(name)))
                .findFirst().orElseThrow();
            ObjectNode args = JSON.createObjectNode().put("url", url).put("quantity", quantity);
            args.putArray("options").addAll(options.stream().map(JSON.getNodeFactory()::textNode).toList());
            var answer = producer.request(Sha256.hex("v1-product-offer\n" + offerId), () -> executions.findById(originExecutionId)
                .orElseThrow(), binding.profile(), HermesToolName.of(binding.mcpServer(), tool), tool,
                JSON.writeValueAsString(args));
            return Optional.ofNullable(answer.actionId())
                .flatMap(actions::findByPublicId)
                .map(action -> new OfferCheckout(action.id(), action.publicId()));
        } catch (RuntimeException ex) {
            // 예외 메시지에는 원격 응답과 인자가 섞일 수 있어 단계 코드와 종류만 남긴다.
            log.warn("상품 고르기 카드의 승인 카드를 열지 못했다 offerId={} stage={} kind={}", offerId,
                ConnectorFinancialIntake.stageOf(ex), ex.getClass().getSimpleName());
            return Optional.empty();
        }
    }


    private record Target(String connectorId, String mcpServer, String profile) {
    }
}

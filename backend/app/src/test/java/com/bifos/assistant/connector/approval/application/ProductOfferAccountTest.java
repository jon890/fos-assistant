package com.bifos.assistant.connector.approval.application;

import static com.bifos.assistant.testsupport.PersonalAccountChoice.providerOf;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.offer.application.dto.OfferChoice;
import com.bifos.assistant.hermes.StubHermesRunsClient;
import com.bifos.assistant.hermes.application.port.HermesRunsClient;
import com.bifos.assistant.testsupport.PersonalAccountChoice;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;

/** 상품 카드에서 판매처를 고르면 열리는 답이 카드를 띄운 실행의 AI 계정으로 도는지 본다. */
class ProductOfferAccountTest extends ProductOfferTestBase {

    @Autowired
    ApplicationContext context;

    @Autowired
    HermesRunsClient runs;

    @Autowired
    AgentRepository agentRows;

    private PersonalAccountChoice account;


    @AfterEach
    void tearDown() {
        account.clear();
    }


    @ParameterizedTest(name = "카드를 띄운 실행이 자기 구독 {0}")
    @ValueSource(booleans = {false, true})
    @DisplayName("판매처를 고르기 전에 대화의 계정을 바꿔도 이어지는 답은 카드를 띄운 실행의 계정으로 돈다")
    void choiceFollowsAccountOfCard(boolean personal) throws InterruptedException {
        var origin = owners.resolve(profile, session, session);
        account = new PersonalAccountChoice(context, user, agentRows.findById(origin.agentId()).orElseThrow());
        jdbc.update("update agent_execution set provider = ?, model_tier = 'MEDIUM', quota_scope = ? where id = ?",
            providerOf(personal), personal ? "PERSONAL" : "SHARED", origin.id());
        showCard(UUID.randomUUID().toString());
        account.choose(conversationId(), !personal);
        StubHermesRunsClient stub = (StubHermesRunsClient)runs;
        int before = stub.received().size();

        offers.choose(user, onlyCard().offerId(), new OfferChoice(0, Map.of("색상", "빨강"), 2));
        background.awaitIdle(Duration.ofSeconds(10));

        assertThat(stub.received().stream().skip(before)).singleElement()
            .satisfies(command -> assertThat(command.provider()).isEqualTo(providerOf(personal)));
    }
}

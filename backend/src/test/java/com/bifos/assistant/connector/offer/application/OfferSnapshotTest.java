package com.bifos.assistant.connector.offer.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 상품 고르기 카드 원문의 모양과 판매처 단추 예상 합계를 공유 사례 표로 본다. 대시보드는 같은 모양 표를
 * {@code test_connector_offer_validation.py} 로, 웹은 같은 합계 표를 {@code product-offer.test.ts} 로 본다.
 */
class OfferSnapshotTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("카드 원문 모양 사례 표의 통과와 거절을 대시보드와 같게 판정한다")
    void sharedShapeCases() throws Exception {
        JsonNode cases = JSON.readTree(Files.readString(Path.of("../test/resources/offer-snapshot-v1.json"))).get("cases");
        assertThat(cases.size()).isGreaterThan(2);
        for (JsonNode found : cases) {
            assertThat(OfferSnapshot.valid(found.get("payload"))).as(found.get("name").stringValue())
                .isEqualTo(found.get("valid").booleanValue());
        }
    }


    @Test
    @DisplayName("판매처 단추 예상 합계 사례 표를 웹과 같게 계산하고 고를 수 없는 값은 null 이다")
    void sharedTotalCases() throws Exception {
        JsonNode cases = JSON.readTree(Files.readString(Path.of("../test/resources/offer-total-v1.json"))).get("cases");
        for (JsonNode found : cases) {
            Map<String, String> options = new LinkedHashMap<>();
            found.get("options").properties().forEach(entry -> options.put(entry.getKey(), entry.getValue().stringValue()));
            var priced = OfferSnapshot.price(found.get("seller"), options, found.get("quantity").intValue());
            Long expected = found.get("total_krw").isNull() ? null : found.get("total_krw").longValue();
            assertThat(priced == null ? null : priced.totalKrw()).as(found.get("name").stringValue()).isEqualTo(expected);
        }
    }
}

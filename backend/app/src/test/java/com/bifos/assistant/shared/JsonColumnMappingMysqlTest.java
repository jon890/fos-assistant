package com.bifos.assistant.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.delivery.domain.DeliveryItem;
import com.bifos.assistant.chat.delivery.domain.ResultDelivery;
import com.bifos.assistant.testsupport.MysqlIntegrationTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON 매핑이 실제 MySQL 의 글자 칸({@code TEXT}, {@code VARCHAR})에서도 도는지 본다. Hibernate 는 MySQL 에 값을 {@code cast(? as json)} 으로 넘긴다.
 *
 * <p>그래서 새로 쓴 글은 MySQL 이 빈칸을 넣고 칸 순서를 바꾼다. 이 칸들은 글을 해시로 대조하지 않아 값이 같으면 된다.
 */
@MysqlIntegrationTest
class JsonColumnMappingMysqlTest extends JsonColumnMappingTest {

    @Test
    @DisplayName("MySQL 의 글자 칸에 새로 쓴 글은 빈칸이 들어가고 칸 순서가 바뀐다")
    void storesNormalizedText() {
        ResultDelivery delivery = ResultDelivery.opened(fixture.conversation().id(),
            List.of(new DeliveryItem("WORK", "work-7")), null, Instant.parse("2030-01-02T03:04:05Z"));
        entityManager.persist(delivery);
        entityManager.flush();

        assertThat(jdbc.queryForObject("SELECT items_json FROM result_delivery WHERE id = ?", String.class, delivery.id()))
            .isEqualTo("{\"items\": [{\"source\": \"WORK\", \"resultKey\": \"work-7\"}], \"version\": 1}");
    }


    @Override
    protected void assertSameJson(String stored, String expected) {
        assertThat(JsonMapper.shared().readTree(stored)).isEqualTo(JsonMapper.shared().readTree(expected));
    }
}

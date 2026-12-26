package com.bifos.assistant.chat.delivery.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * 전달 묶음에 든 결과 하나다.
 *
 * @param source 결과의 출처 이름
 * @param resultKey 그 출처 안에서 결과를 가리키는 이름
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeliveryItem(String source, String resultKey) {
}

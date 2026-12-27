package com.bifos.assistant.connector.accountcard.application.dto;

import java.util.Set;

/**
 * 번호 하나를 끝나지 않은 묻는 카드와 견준 결과다.
 *
 * @param same 같은 번호를 묻는 카드가 있는가
 * @param others 뒤 네 자리만 같고 번호가 다른 카드. {@code same} 이 참이면 다 보지 않았다
 */
public record AskedNumber(boolean same, Set<Long> others) {
}

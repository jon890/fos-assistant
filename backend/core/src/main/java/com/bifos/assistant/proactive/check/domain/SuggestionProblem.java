package com.bifos.assistant.proactive.check.domain;

import com.bifos.assistant.proactive.check.domain.type.SuggestionDropReason;

/**
 * 비서 제안 카드를 받지 못한 까닭 하나다. 비서가 고쳐 쓸 수 있게 칸과 고칠 점을 적는다.
 *
 * @param reason 로그에 세는 까닭 분류
 * @param field 고칠 칸의 이름. 여러 칸에 걸리면 쉼표로 잇는다
 * @param message 비서가 읽는 까닭과 고칠 점. 받은 값은 개인 정보일 수 있어 옮기지 않는다
 */
public record SuggestionProblem(SuggestionDropReason reason, String field, String message) {
}

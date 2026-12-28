package com.bifos.assistant.quality.expect.domain;

/**
 * 문항의 기대에서 틀린 점 하나다.
 *
 * @param key 틀린 칸의 이름. 기대 전체면 null 이다
 * @param reason 문항 이름 뒤에 붙는 문구
 */
public record ExpectProblem(String key, String reason) {
}

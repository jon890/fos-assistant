package com.bifos.assistant.skill.library.domain;

import java.nio.charset.StandardCharsets;

/**
 * 스킬의 참고 파일 하나다.
 *
 * @param path 스킬 디렉터리 안의 상대 경로. {@code references/…} 나 {@code templates/…} 다
 * @param content 본문. 텍스트만 받는다
 */
public record SkillFile(String path, String content) {

    /** 글의 UTF-8 바이트 수다. {@code null} 이면 0 이다. 스킬 크기 상한과 미리보기의 파일 크기가 이 값을 쓴다. */
    public static long utf8Bytes(String value) {
        return value == null ? 0 : value.getBytes(StandardCharsets.UTF_8).length;
    }
}

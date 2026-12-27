package com.bifos.assistant.mcp.tool.memory.domain;

import com.bifos.assistant.shared.util.Sha256;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * {@code memory_read} 가 본문 뒤에 붙이는 지문이다.
 *
 * <p>본문 SHA-256 의 앞 32자와, 그 32자의 해시 앞 8자를 {@code -} 로 잇는다. 제목, 요약, 종류, 덧붙인 줄은 넣지 않는다.
 * 잘못 옮긴 지문은 뒤 8자로 알아낸다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemoryFingerprint {

    /** 본문만으로 만든 지문이다. */
    public static String of(String body) {
        String prefix = Sha256.hex(body).substring(0, 32);
        String check = Sha256.hex(prefix).substring(0, 8);
        return prefix + "-" + check;
    }


    /** 본문 뒤에 붙일 지문 줄이다. 이 줄은 본문이 아니다. */
    public static String lineOf(String body) {
        return "\n\n[지문(fingerprint): " + of(body) + ". 이 줄은 본문이 아니다]";
    }
}

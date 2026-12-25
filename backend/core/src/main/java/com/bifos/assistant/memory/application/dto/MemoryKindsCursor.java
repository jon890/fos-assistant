package com.bifos.assistant.memory.application.dto;

import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.shared.util.Sha256;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 종류로 찾기의 다음 페이지 위치다. 준 종류의 지문과 앞 페이지의 마지막 번호만 담는다. 권한을 담지 않으므로 서명하지 않고, 페이지마다 그때의 권한으로 다시 고른다.
 *
 * @param afterId 이 번호보다 작은 줄부터 낸다. 첫 페이지면 null 이다
 */
public record MemoryKindsCursor(String fingerprint, Long afterId) {

    private static final Pattern ENCODED = Pattern.compile("k1:([0-9a-f]{16}):([0-9]{1,18})");


    /** 첫 페이지의 위치다. */
    public static MemoryKindsCursor first(MemoryKinds kinds) {
        return new MemoryKindsCursor(fingerprintOf(kinds), null);
    }


    public MemoryKindsCursor after(Long id) {
        return new MemoryKindsCursor(fingerprint, id);
    }


    public String encode() {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(("k1:" + fingerprint + ":" + afterId).getBytes(StandardCharsets.UTF_8));
    }


    /** 해독할 수 없거나 다른 종류로 찾던 커서면 빈 값이다. */
    public static Optional<MemoryKindsCursor> parse(String raw, MemoryKinds kinds) {
        if (raw.length() > 200) {
            return Optional.empty();
        }
        String plain;
        try {
            plain = new String(Base64.getUrlDecoder().decode(raw), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
        var matched = ENCODED.matcher(plain);
        return matched.matches() && matched.group(1).equals(fingerprintOf(kinds))
            ? Optional.of(new MemoryKindsCursor(matched.group(1), Long.valueOf(matched.group(2))))
            : Optional.empty();
    }


    private static String fingerprintOf(MemoryKinds kinds) {
        return Sha256.hex(String.join(",", kinds.keys())).substring(0, 16);
    }
}

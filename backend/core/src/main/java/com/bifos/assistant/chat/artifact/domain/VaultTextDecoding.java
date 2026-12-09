package com.bifos.assistant.chat.artifact.domain;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 「내 파일」 의 글 파일 바이트를 글로 푼다(docs/features/agent/file-space-read/design.md 의 「글 풀기」, 스펙 DECISION14).
 *
 * <p>UTF-8 BOM 이 있으면 빼고 UTF-8 로, 아니면 엄격한 UTF-8, 그다음 엄격한 CP949 차례로 풀어 본다. 한글 윈도우에서 만든 CSV 가 CP949 다.
 * UTF-16 은 보지 않는다. 보관할 때 글 형식의 머리 검사가 NUL 바이트를 거절해 받지 않는다.
 *
 * <p>푼 글은 줄바꿈을 {@code \n} 으로 맞추고 {@code \n}, {@code \t} 밖의 C0 제어 문자를 지운다. 모델에 쓸모없고 Hermes 가 글자마다 6자로 늘린다.
 * 같은 바이트는 늘 같은 글이 되므로 이어 읽기의 자리가 어긋나지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class VaultTextDecoding {
    private static final Charset CP949 = Charset.forName("x-windows-949");
    private static final byte[] UTF8_BOM = {(byte)0xEF, (byte)0xBB, (byte)0xBF};


    /** @return 정리한 글. UTF-8 로도 CP949 로도 풀리지 않으면 빈 값이다 */
    public static Optional<String> decode(byte[] body) {
        if (startsWithBom(body)) {
            return strict(ByteBuffer.wrap(body, UTF8_BOM.length, body.length - UTF8_BOM.length), StandardCharsets.UTF_8)
                .map(VaultTextDecoding::tidy);
        }
        return strict(ByteBuffer.wrap(body), StandardCharsets.UTF_8)
            .or(() -> strict(ByteBuffer.wrap(body), CP949))
            .map(VaultTextDecoding::tidy);
    }


    /** 줄바꿈을 {@code \n} 으로 맞추고 {@code \n}, {@code \t} 밖의 C0 제어 문자를 지운다. */
    static String tidy(String text) {
        StringBuilder out = new StringBuilder(text.length());
        for (int index = 0; index < text.length(); index++) {
            char ch = text.charAt(index);
            if (ch == '\r') {
                out.append('\n');
                if (index + 1 < text.length() && text.charAt(index + 1) == '\n') {
                    index++;
                }
            } else if (ch == '\n' || ch == '\t' || ch >= 0x20) {
                out.append(ch);
            }
        }
        return out.toString();
    }


    private static boolean startsWithBom(byte[] body) {
        return body.length >= UTF8_BOM.length
            && body[0] == UTF8_BOM[0] && body[1] == UTF8_BOM[1] && body[2] == UTF8_BOM[2];
    }


    private static Optional<String> strict(ByteBuffer bytes, Charset charset) {
        try {
            return Optional.of(charset.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(bytes)
                .toString());
        } catch (CharacterCodingException ex) {
            return Optional.empty();
        }
    }
}

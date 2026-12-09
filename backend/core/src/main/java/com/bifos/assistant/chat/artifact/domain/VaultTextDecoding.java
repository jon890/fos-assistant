package com.bifos.assistant.chat.artifact.domain;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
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
 *
 * <p>풀기와 정리는 작은 버퍼로 한 번에 훑는다. 정리한 글 전체를 만들지 않고 요청한 구간만 남기고 전체 글자 수는 센다. 25MiB 파일을 읽어도 메모리가
 * 파일 크기가 아니라 구간 크기에 비례하게 하려는 것이다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class VaultTextDecoding {
    private static final Charset CP949 = Charset.forName("x-windows-949");
    private static final byte[] UTF8_BOM = {(byte)0xEF, (byte)0xBB, (byte)0xBF};
    private static final int CHUNK = 8192;


    /**
     * 정리한 글의 한 구간이다.
     *
     * @param text {@code offset} 번째 코드 포인트부터 최대 {@code limit} 개
     * @param total 정리한 글 전체의 코드 포인트 수
     */
    public record Window(String text, int total) {
    }


    /** @return 정리한 글 전체. UTF-8 로도 CP949 로도 풀리지 않으면 빈 값이다 */
    public static Optional<String> decode(byte[] body) {
        return window(body, 0, Integer.MAX_VALUE).map(Window::text);
    }


    /**
     * 정리한 글의 {@code offset} 번째 코드 포인트부터 최대 {@code limit} 개를 남긴다.
     *
     * @return 구간과 전체 글자 수. UTF-8 로도 CP949 로도 풀리지 않으면 빈 값이다
     */
    public static Optional<Window> window(byte[] body, int offset, int limit) {
        return window(body, offset, limit, false);
    }


    /**
     * HTML 이면 정리한 글에서 {@link HtmlTextStream} 으로 보이는 글만 뽑은 뒤 그 글의 구간을 남긴다. {@link HtmlText#of} 와 같은 글이지만 원문과 뽑은 글
     * 전체를 메모리에 두지 않는다.
     *
     * @return 구간과 전체 글자 수. UTF-8 로도 CP949 로도 풀리지 않으면 빈 값이다
     */
    public static Optional<Window> window(byte[] body, int offset, int limit, boolean html) {
        if (startsWithBom(body)) {
            return scan(body, UTF8_BOM.length, StandardCharsets.UTF_8, offset, limit, html);
        }
        return scan(body, 0, StandardCharsets.UTF_8, offset, limit, html).or(() -> scan(body, 0, CP949, offset, limit, html));
    }


    private static Optional<Window> scan(byte[] body, int start, Charset charset, int offset, int limit, boolean html) {
        CharsetDecoder decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT);
        ByteBuffer in = ByteBuffer.wrap(body, start, body.length - start);
        CharBuffer out = CharBuffer.allocate(CHUNK);
        Collector collector = new Collector(offset, limit);
        HtmlTextStream visible = html ? new HtmlTextStream(collector) : null;
        Tidy tidy = new Tidy(visible == null ? collector : visible::accept);
        while (true) {
            CoderResult result = decoder.decode(in, out, true);
            if (result.isError()) {
                return Optional.empty();
            }
            drain(out, tidy);
            if (result.isUnderflow()) {
                break;
            }
        }
        while (decoder.flush(out).isOverflow()) {
            drain(out, tidy);
        }
        drain(out, tidy);
        if (visible != null) {
            visible.end();
        }
        return Optional.of(new Window(collector.kept.toString(), collector.count));
    }


    private static void drain(CharBuffer out, Tidy tidy) {
        out.flip();
        while (out.hasRemaining()) {
            tidy.accept(out.get());
        }
        out.clear();
    }


    private static boolean startsWithBom(byte[] body) {
        return body.length >= UTF8_BOM.length
            && body[0] == UTF8_BOM[0] && body[1] == UTF8_BOM[1] && body[2] == UTF8_BOM[2];
    }


    /** 푼 글자를 하나씩 받아 줄바꿈을 맞추고 제어 문자를 지운다. */
    private static final class Tidy {
        private final HtmlTextStream.CharSink out;
        private boolean afterCarriageReturn;


        Tidy(HtmlTextStream.CharSink out) {
            this.out = out;
        }


        void accept(char ch) {
            boolean lineFeedAfterReturn = afterCarriageReturn && ch == '\n';
            afterCarriageReturn = ch == '\r';
            if (lineFeedAfterReturn) {
                return;
            }
            if (ch == '\r') {
                out.accept('\n');
            } else if (ch == '\n' || ch == '\t' || ch >= 0x20) {
                out.accept(ch);
            }
        }
    }

    /** 코드 포인트를 세며 구간 안의 글자만 남긴다. 서로게이트 쌍의 뒤 글자는 앞 글자와 한 코드 포인트라 세지 않고 앞 글자와 같이 남기거나 버린다. */
    private static final class Collector implements HtmlTextStream.CharSink {
        private final int offset;
        private final int limit;
        private final StringBuilder kept = new StringBuilder();
        private int count;
        private boolean keeping;


        Collector(int offset, int limit) {
            this.offset = offset;
            this.limit = limit;
        }


        @Override
        public void accept(char ch) {
            if (!Character.isLowSurrogate(ch)) {
                keeping = count >= offset && count - offset < limit;
                count++;
            }
            if (keeping) {
                kept.append(ch);
            }
        }
    }
}

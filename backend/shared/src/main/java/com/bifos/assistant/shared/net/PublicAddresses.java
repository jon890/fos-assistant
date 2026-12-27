package com.bifos.assistant.shared.net;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 밖으로 나가는 요청의 주소 검사다. 내부망 차단을 기능마다 두 벌로 만들지 않으려고 한곳에 둔다.
 *
 * <p>스티커 받기, 링크 사진 받기, 평가의 출처 링크 열기가 쓴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class PublicAddresses {

    /** DNS 이름의 길이 상한이다. 이보다 긴 호스트는 있을 수 없고, 형식 정규식에 넣으면 라벨 수만큼 되부름이 쌓여 {@link StackOverflowError} 가 난다. */
    private static final int MAX_HOST_CHARS = 253;


    /**
     * 이름을 풀기 전의 주소 검사다. https(허락하면 http), 기본 포트, 사용자 정보와 조각 없음, 호스트 형식과 길이(IP 글자 금지), 제어 문자 없음을 본다.
     *
     * @param allowHttp http 와 포트 80 도 받을지
     * @return 검사한 호스트 이름
     * @throws PublicUrlRejectedException 검사에 걸렸을 때. 까닭은 {@code scheme}, {@code userinfo}, {@code fragment}, {@code port},
     * {@code host_format}, {@code control_character} 가운데 하나다
     */
    public static String checkUrl(URI source, boolean allowHttp) {
        String host = source == null ? null : source.getHost();
        boolean http = source != null && allowHttp && "http".equals(source.getScheme());
        if (source == null || !("https".equals(source.getScheme()) || http)) {
            throw PublicUrlRejectedException.refused("scheme", host);
        }
        if (source.getRawUserInfo() != null) {
            throw PublicUrlRejectedException.refused("userinfo", host);
        }
        if (source.getRawFragment() != null) {
            throw PublicUrlRejectedException.refused("fragment", host);
        }
        if (source.getPort() != -1 && source.getPort() != (http ? 80 : 443)) {
            throw PublicUrlRejectedException.refused("port", host);
        }
        if (host == null
            || host.length() > MAX_HOST_CHARS
            || host.endsWith(".")
            || host.indexOf(':') >= 0
            || host.matches("[0-9.]+")
            || !host
                .matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+")) {
            throw PublicUrlRejectedException.refused("host_format", host);
        }
        String raw = source.getRawPath() + (source.getRawQuery() == null ? "" : "?" + source.getRawQuery());
        String decoded = source.getPath() + (source.getQuery() == null ? "" : "?" + source.getQuery());
        if (hasControlCharacter(raw) || hasControlCharacter(decoded)) {
            throw PublicUrlRejectedException.refused("control_character", host);
        }
        return host;
    }


    /**
     * 페이지나 넘기기가 준 주소 글을 현재 주소 기준으로 푼다. {@code //} 는 https 로 풀고, ASCII 밖 문자와 공백은 UTF-8 퍼센트 인코딩한다.
     * 조각({@code #...})은 버린다.
     *
     * @return 풀지 못하면 빈 값이다
     */
    public static Optional<URI> resolve(URI base, String reference) {
        if (reference == null || reference.isBlank()) {
            return Optional.empty();
        }
        String text = reference.trim();
        int hash = text.indexOf('#');
        if (hash >= 0) {
            text = text.substring(0, hash);
        }
        if (text.startsWith("//")) {
            text = "https:" + text;
        }
        try {
            URI resolved = base.resolve(new URI(asciiEncoded(text)));
            return Optional.of(resolved);
        } catch (URISyntaxException | IllegalArgumentException ex) {
            return Optional.empty();
        }
    }


    /** ASCII 밖 문자, 공백, 제어 문자를 UTF-8 퍼센트 인코딩한다. 이미 있는 {@code %XX} 는 그대로 둔다. */
    public static String asciiEncoded(String text) {
        StringBuilder result = new StringBuilder();
        for (byte value : text.getBytes(StandardCharsets.UTF_8)) {
            int unsigned = value & 0xff;
            if (unsigned <= 0x20 || unsigned >= 0x7f || "\"<>\\^`{|}".indexOf(unsigned) >= 0) {
                result.append('%').append(String.format(Locale.ROOT, "%02X", unsigned));
            } else {
                result.append((char)unsigned);
            }
        }
        return result.toString();
    }


    /** 공개 IP 인가. 내부망, 루프백, 링크 로컬, 예약 대역, 6to4 와 Teredo 는 아니다. */
    public static boolean isPublic(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (address instanceof Inet6Address && bytes.length == 16 && isV4Mapped(bytes)) {
            return isPublicV4(bytes[12] & 255, bytes[13] & 255, bytes[14] & 255, bytes[15] & 255);
        }
        if (address instanceof Inet4Address) {
            return isPublicV4(bytes[0] & 255, bytes[1] & 255, bytes[2] & 255, bytes[3] & 255);
        }
        if (!(address instanceof Inet6Address)) {
            return false;
        }
        int first = bytes[0] & 255;
        if ((first & 0xe0) != 0x20) {
            return false;
        }
        if (is6to4(bytes) || isTeredo(bytes)) {
            return false;
        }
        return !address.isAnyLocalAddress()
            && !address.isLoopbackAddress()
            && !address.isLinkLocalAddress()
            && !address.isMulticastAddress()
            && !address.isSiteLocalAddress()
            && (first & 0xfe) != 0xfc
            && first != 0xff
            && !isReservedV6(bytes);
    }


    private static boolean isPublicV4(int a, int b, int c, int d) {
        if (a == 0
            || a == 10
            || a == 127
            || a >= 224
            || (a == 100 && b >= 64 && b <= 127)
            || (a == 169 && b == 254)
            || (a == 172 && b >= 16 && b <= 31)
            || (a == 192 && b == 168)
            || (a == 192 && b == 0 && c == 0 && d != 9 && d != 10)
            || (a == 192 && b == 88 && c == 99)
            || (a == 198 && (b == 18 || b == 19))
            || (a == 198 && b == 51 && c == 100)
            || (a == 203 && b == 0 && c == 113)) {
            return false;
        }
        return true;
    }


    private static boolean isV4Mapped(byte[] bytes) {
        for (int i = 0; i < 10; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return bytes[10] == (byte)0xff && bytes[11] == (byte)0xff;
    }


    private static boolean hasControlCharacter(String value) {
        return value.chars().anyMatch(character -> character <= 0x1f || character == 0x7f);
    }


    private static boolean is6to4(byte[] bytes) {
        return bytes[0] == 0x20 && bytes[1] == 0x02;
    }


    private static boolean isTeredo(byte[] bytes) {
        return bytes[0] == 0x20 && bytes[1] == 0 && bytes[2] == 0 && bytes[3] == 0;
    }


    private static boolean isReservedV6(byte[] bytes) {
        return (bytes[0] == 0x20
            && bytes[1] == 0x01
            && bytes[2] == 0x00
            && (bytes[3] == 0x02 || (bytes[3] & 0xf0) == 0x10 || (bytes[3] & 0xf0) == 0x20))
            || (bytes[0] == 0x20 && bytes[1] == 0x01 && bytes[2] == 0x0d && bytes[3] == (byte)0xb8);
    }


    /** 막을 IP 대역 하나다(예: {@code 203.0.113.0/24}). */
    public record Cidr(byte[] network, int prefix) {

        public static Cidr parse(String text) {
            int slash = text.indexOf('/');
            try {
                byte[] network = InetAddress.getByName(text.substring(0, slash)).getAddress();
                int prefix = Integer.parseInt(text.substring(slash + 1));
                if (prefix > network.length * 8) {
                    throw new IllegalStateException("blocked CIDR prefix is too long");
                }
                return new Cidr(network, prefix);
            } catch (UnknownHostException ex) {
                throw new IllegalStateException("blocked CIDR is invalid", ex);
            }
        }


        public boolean contains(InetAddress address) {
            byte[] bytes = address.getAddress();
            if (bytes.length != network.length) {
                return false;
            }
            for (int bit = 0; bit < prefix; bit++) {
                int mask = 0x80 >> (bit % 8);
                if ((bytes[bit / 8] & mask) != (network[bit / 8] & mask)) {
                    return false;
                }
            }
            return true;
        }
    }
}

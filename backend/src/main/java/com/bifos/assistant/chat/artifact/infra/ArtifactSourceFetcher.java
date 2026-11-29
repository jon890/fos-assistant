package com.bifos.assistant.chat.artifact.infra;

import com.bifos.assistant.shared.net.DnsResolver;
import com.bifos.assistant.shared.net.PinnedResponse;
import com.bifos.assistant.shared.net.PinnedSocketTransport;
import com.bifos.assistant.shared.net.SocketCancellation;
import com.bifos.assistant.chat.artifact.config.ArtifactSourceProperties;
import com.bifos.assistant.chat.artifact.domain.ArtifactSourceRejectedException;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import lombok.extern.slf4j.Slf4j;

/** 허용한 호스트를 검사한 공개 IP로만 HTTPS 이미지 하나를 가져온다. */
@Component
@Slf4j
public class ArtifactSourceFetcher {

    public static final int MAX_BYTES = 5 * 1024 * 1024;
    private final ArtifactSourceProperties properties;
    private final DnsResolver dnsResolver;
    private final ArtifactSourceTransport transport;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(
        0,
        4,
        30,
        TimeUnit.SECONDS,
        new SynchronousQueue<>(),
        daemonFactory(),
        new ThreadPoolExecutor.AbortPolicy());


    @Autowired
    public ArtifactSourceFetcher(ArtifactSourceProperties properties) {
        this(properties, InetAddress::getAllByName, new PinnedSocketTransport()::get);
    }


    public ArtifactSourceFetcher(
        ArtifactSourceProperties properties,
        DnsResolver dnsResolver,
        ArtifactSourceTransport transport) {
        this.properties = properties;
        this.dnsResolver = dnsResolver;
        this.transport = transport;
    }


    public byte[] fetch(URI source, String expectedContentType) {
        ValidSource valid = validate(source);
        SocketCancellation cancellation = new SocketCancellation();
        Future<byte[]> future;
        try {
            future = executor.submit(() -> fetchResolved(valid, expectedContentType, cancellation));
        } catch (RuntimeException ex) {
            throw failed("artifact source download is busy", ex);
        }
        try {
            return future.get(properties.totalTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            cancellation.close();
            throw failed("artifact source download interrupted", ex);
        } catch (TimeoutException ex) {
            future.cancel(true);
            cancellation.close();
            throw failed("artifact source download timed out", ex);
        } catch (ExecutionException ex) {
            throw failed("could not download artifact source", ex.getCause());
        }
    }


    private byte[] fetchResolved(
        ValidSource source, String expectedContentType, SocketCancellation cancellation) throws Exception {
        InetAddress[] addresses = dnsResolver.resolve(source.host());
        if (addresses == null || addresses.length == 0) {
            throw failed("artifact source host has no addresses", null);
        }
        List<InetAddress> publicAddresses = new ArrayList<>(addresses.length);
        for (InetAddress address : addresses) {
            if (!isPublic(address)) {
                throw failed("artifact source host resolves to a non-public address", null);
            }
            publicAddresses.add(address);
        }
        Throwable last = null;
        for (InetAddress address : publicAddresses) {
            try (PinnedResponse response = transport.get(
                address,
                source.host(),
                source.uri(),
                properties.connectTimeout(),
                properties.readTimeout(),
                cancellation)) {
                return validateResponse(response, expectedContentType);
            } catch (IOException ex) {
                last = ex;
            }
        }
        throw failed("could not connect to artifact source", last);
    }


    private static byte[] validateResponse(PinnedResponse response, String expectedContentType)
        throws IOException {
        if (response.status() != 200) {
            throw failed("artifact source did not return success", null);
        }
        String contentType = mediaType(response.headers().get("content-type"));
        if (!expectedContentType.equals(contentType) || response.headers().containsKey("content-encoding")) {
            throw failed("artifact source content type is invalid", null);
        }
        Long expectedLength = null;
        String length = response.headers().get("content-length");
        if (length != null) {
            long value;
            try {
                value = Long.parseLong(length);
            } catch (NumberFormatException ex) {
                throw failed("artifact source length is invalid", ex);
            }
            if (value < 0 || value > MAX_BYTES) {
                throw failed("artifact source is too large", null);
            }
            expectedLength = value;
        }
        return readLimited(response.body(), expectedLength);
    }


    private static byte[] readLimited(InputStream body, Long expectedLength) throws IOException {
        try (InputStream input = body;
            ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            while (true) {
                if (expectedLength != null && total == expectedLength) {
                    return output.toByteArray();
                }
                int wanted = Math.min(buffer.length, MAX_BYTES + 1 - total);
                if (expectedLength != null) {
                    wanted = Math.min(wanted, expectedLength.intValue() - total);
                }
                int read = input.read(buffer, 0, wanted);
                if (read < 0) {
                    if (expectedLength != null && total != expectedLength) {
                        throw failed("artifact source length is truncated", null);
                    }
                    return output.toByteArray();
                }
                total += read;
                if (total > MAX_BYTES) {
                    throw failed("artifact source is too large", null);
                }
                output.write(buffer, 0, read);
            }
        }
    }


    private ValidSource validate(URI source) {
        String host = checkSource(source);
        if (!properties.allowedHosts().contains(host)) {
            throw rejected("allowed_host", host);
        }
        return new ValidSource(source, host);
    }


    /**
     * 허용 목록 앞까지의 주소 검사다. https, 포트 443, 사용자 정보와 조각 없음, 호스트 형식(IP 글자 금지), 제어 문자 없음을 본다.
     * 링크 사진 받기({@link LinkImageFetcher})도 같은 검사를 쓴다. 내부망 차단을 두 벌로 만들지 않는다.
     *
     * @return 검사한 호스트 이름
     * @throws ArtifactSourceRejectedException 검사에 걸렸을 때. 까닭은 {@link ArtifactSourceRejectedException#reason()} 이다
     */
    static String checkSource(URI source) {
        String host = source == null ? null : source.getHost();
        if (source == null || !"https".equals(source.getScheme())) {
            throw rejected("scheme", host);
        }
        if (source.getRawUserInfo() != null) {
            throw rejected("userinfo", host);
        }
        if (source.getRawFragment() != null) {
            throw rejected("fragment", host);
        }
        if (source.getPort() != -1 && source.getPort() != 443) {
            throw rejected("port", host);
        }
        if (host == null
            || host.endsWith(".")
            || host.indexOf(':') >= 0
            || host.matches("[0-9.]+")
            || !host
                .matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+")) {
            throw rejected("host_format", host);
        }
        String raw = source.getRawPath() + (source.getRawQuery() == null ? "" : "?" + source.getRawQuery());
        String decoded = source.getPath() + (source.getQuery() == null ? "" : "?" + source.getQuery());
        if (hasControlCharacter(raw) || hasControlCharacter(decoded)) {
            throw rejected("control_character", host);
        }
        return host;
    }


    private static ApiException rejected(String reason, String host) {
        log.warn("artifact source rejected reason={} host={}", reason, host);
        return new ArtifactSourceRejectedException(reason);
    }


    /** 공개 IP 인가. 내부망, 루프백, 링크 로컬, 예약 대역, 6to4 와 Teredo 는 아니다. */
    static boolean isPublic(InetAddress address) {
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


    private static String mediaType(String value) {
        return value == null ? "" : value.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
    }


    private static ApiException failed(String message, Throwable cause) {
        return cause == null
            ? new ApiException(ErrorCode.INTERNAL_ERROR, message)
            : new ApiException(ErrorCode.INTERNAL_ERROR, message, cause);
    }


    private static ThreadFactory daemonFactory() {
        return runnable -> {
            Thread thread = new Thread(runnable, "artifact-source-fetcher");
            thread.setDaemon(true);
            return thread;
        };
    }


    private record ValidSource(URI uri, String host) {
    }
}

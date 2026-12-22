package com.bifos.assistant.browser.login.infra;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SiteIconPng;
import com.bifos.assistant.shared.net.LinkPageParts;
import com.bifos.assistant.shared.net.PinnedResponse;
import com.bifos.assistant.shared.net.PinnedSocketTransport;
import com.bifos.assistant.shared.net.PublicAddresses;
import com.bifos.assistant.shared.net.PublicUrlReader;
import com.bifos.assistant.shared.net.PublicUrlRejectedException;
import com.bifos.assistant.shared.net.PublicUrlRestrictions;
import com.bifos.assistant.shared.net.SocketCancellation;
import java.io.IOException;
import java.net.IDN;
import java.net.InetAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** 로그인 탭의 표시 후보를 사용자 인증 없이 받은 공개 문서와 대조한다. */
@Component
public class PublicLoginSiteDisplay {

    private static final int MAX_HTML_BYTES = 256 * 1024;
    private static final int MAX_HEADER_BYTES = 64 * 1024;
    private static final int MAX_NAME = 64;
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final Duration BACKOFF = Duration.ofMinutes(10);
    private static final Pattern SPACE = Pattern.compile("[\\p{Z}\\s]+");
    private static final Pattern CONTROLS = Pattern.compile("[\\p{Cc}\\p{Cf}]");
    private static final Pattern HOST_LIKE = Pattern.compile("(?iu)[\\p{L}\\p{N}-]+(?:[.。．｡][\\p{L}\\p{N}-]+)+");
    private static final Map<String, String> DOCUMENT_HEADERS = Map.of("Accept", "text/html");
    private static final Map<String, String> IMAGE_HEADERS = Map.of("Accept", "image/png,image/jpeg,image/x-icon");

    private final PublicUrlReader documents;
    private final PublicUrlReader images;
    private final Clock clock;
    private final Map<String, Instant> blockedUntil = new ConcurrentHashMap<>();


    @Autowired
    public PublicLoginSiteDisplay(PublicUrlRestrictions restrictions, Clock clock) {
        this(
            new PublicUrlReader(InetAddress::getAllByName, new PinnedSocketTransport(),
                restrictions.policy(false, 3, TIMEOUT, TIMEOUT, MAX_HEADER_BYTES)),
            new PublicUrlReader(InetAddress::getAllByName, new PinnedSocketTransport(),
                restrictions.policy(false, 0, TIMEOUT, TIMEOUT, MAX_HEADER_BYTES)),
            clock);
    }


    PublicLoginSiteDisplay(PublicUrlReader documents, PublicUrlReader images, Clock clock) {
        this.documents = documents;
        this.images = images;
        this.clock = clock;
    }


    /** 카드에서 확인한 도메인과 로그인 호스트를 받아 공개 표시만 반환한다. */
    public Display confirm(String site, String host, Candidate candidate, SocketCancellation cancellation) {
        Instant now = clock.instant();
        blockedUntil.entrySet().removeIf(row -> !row.getValue().isAfter(now));
        if (blockedUntil.containsKey(site) || LoginSites.site(host).filter(site::equals).isEmpty()) {
            return Display.EMPTY;
        }
        try {
            URI root = URI.create("https://" + host + "/");
            PublicUrlReader.Opened document = documents.open(root, DOCUMENT_HEADERS, 0, cancellation,
                uri -> "https".equals(uri.getScheme()) && host.equals(uri.getHost()));
            LinkPageParts.SiteHead head;
            try (PinnedResponse response = document.response()) {
                if (backOff(site, response.status()) || !isHtml(response)) {
                    return Display.EMPTY;
                }
                byte[] html = limited(response, MAX_HTML_BYTES);
                if (html.length == 0) {
                    return Display.EMPTY;
                }
                head = LinkPageParts.siteHead(new String(html, StandardCharsets.UTF_8));
            }
            String name = matchingName(head.name(), candidate.name(), site);
            URI base = PublicAddresses.resolve(document.uri(), head.base()).filter(PublicLoginSiteDisplay::httpsAddress)
                .orElse(document.uri());
            List<URI> publicIcons = head.icons().stream()
                .flatMap(href -> PublicAddresses.resolve(base, href).stream())
                .filter(PublicLoginSiteDisplay::httpsAddress)
                .toList();
            byte[] icon = icon(site, candidate.iconUrls(), publicIcons, cancellation);
            return new Display(name, icon);
        } catch (IOException | PublicUrlRejectedException | IllegalArgumentException ignored) {
            return Display.EMPTY;
        }
    }


    private byte[] icon(String site, List<String> candidates, List<URI> publicIcons, SocketCancellation cancellation) {
        for (String candidate : candidates) {
            if (Thread.currentThread().isInterrupted()) {
                return null;
            }
            try {
                URI uri = URI.create(candidate);
                if (!publicIcons.contains(uri)) {
                    continue;
                }
                try (PinnedResponse response = images.open(uri, IMAGE_HEADERS, 0, cancellation).response()) {
                    if (backOff(site, response.status())) {
                        return null;
                    }
                    if (response.status() != 200) {
                        continue;
                    }
                    Optional<byte[]> icon = SiteIconPng.convert(limited(response, SiteIconPng.MAX_INPUT_BYTES));
                    if (icon.isPresent()) {
                        return icon.get();
                    }
                }
            } catch (IOException | PublicUrlRejectedException | IllegalArgumentException ignored) {
                // 다른 후보를 읽을 수 있다.
            }
        }
        return null;
    }


    private boolean backOff(String site, int status) {
        if (status != 403 && status != 429) {
            return false;
        }
        blockedUntil.put(site, clock.instant().plus(BACKOFF));
        return true;
    }


    private static boolean isHtml(PinnedResponse response) {
        return response.status() == 200 && "text/html".equals(LinkPageParts.mediaType(response.headers().get("content-type")));
    }


    private static boolean httpsAddress(URI uri) {
        try {
            PublicAddresses.checkUrl(uri, false);
            return true;
        } catch (PublicUrlRejectedException invalid) {
            return false;
        }
    }


    private static byte[] limited(PinnedResponse response, int limit) throws IOException {
        if (response.headers().containsKey("content-encoding")) {
            return new byte[0];
        }
        String length = response.headers().get("content-length");
        if (length != null && (!length.matches("[0-9]{1,10}") || Long.parseLong(length) > limit)) {
            return new byte[0];
        }
        byte[] bytes = response.body().readNBytes(limit + 1);
        return bytes.length <= limit ? bytes : new byte[0];
    }


    private static String matchingName(String publicName, String candidate, String site) {
        String name = cleanName(publicName);
        if (name == null || !Objects.equals(name, cleanName(candidate)) || name.contains("://") || isDifferentHost(name, site)) {
            return null;
        }
        int end = name.offsetByCodePoints(0, Math.min(name.codePointCount(0, name.length()), MAX_NAME));
        return name.substring(0, end);
    }


    private static String cleanName(String raw) {
        if (raw == null) {
            return null;
        }
        String name = CONTROLS.matcher(SPACE.matcher(raw).replaceAll(" ")).replaceAll("").strip();
        return name.isBlank() ? null : name;
    }


    private static boolean isDifferentHost(String name, String site) {
        if (!HOST_LIKE.matcher(name).matches()) {
            return false;
        }
        try {
            return !IDN.toASCII(name).equalsIgnoreCase(site);
        } catch (IllegalArgumentException invalid) {
            return true;
        }
    }


    public record Candidate(String name, List<String> iconUrls) {
        public Candidate {
            iconUrls = List.copyOf(iconUrls);
        }
    }


    public record Display(String name, byte[] png) {
        static final Display EMPTY = new Display(null, null);
    }
}

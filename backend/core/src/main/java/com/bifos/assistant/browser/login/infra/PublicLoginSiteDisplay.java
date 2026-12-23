package com.bifos.assistant.browser.login.infra;

import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.PublicSiteDisplay;
import com.bifos.assistant.browser.login.domain.SiteDisplayCandidate;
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
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** 로그인 탭의 표시 후보를 사용자 인증 없이 받은 공개 문서와 대조한다. */
@Component
@Slf4j
public class PublicLoginSiteDisplay {

    private static final int MAX_HTML_BYTES = 256 * 1024;
    private static final int MAX_HEADER_BYTES = 64 * 1024;
    private static final int MAX_NAME = 64;
    private static final int MAX_CANDIDATE_NAME = 256;
    private static final Duration TIMEOUT = Duration.ofSeconds(3);
    private static final Duration BACKOFF = Duration.ofMinutes(10);
    private static final Pattern SPACE = Pattern.compile("[\\p{Z}\\s]+");
    private static final Pattern CONTROLS = Pattern.compile("[\\p{Cc}\\p{Cf}]");
    /** 정규화한 뒤에도 남는 점과 점처럼 보이는 글자다. 다른 도메인을 흉내 낸 이름을 찾을 때만 점으로 본다. */
    private static final String DOT_SHAPES = ".\u3002\u00b7\u02d9\u0660\u06f0\u0701\u0702\u16eb\u2022\u2027\u2219\u22c5\u2e31\u2e33\u30fb\ua4f8\ua78f";
    private static final Pattern DOTS = Pattern.compile(" *+[" + DOT_SHAPES + "][ " + DOT_SHAPES + "]*+");
    private static final Pattern HOST_LIKE = Pattern.compile("(?<![\\p{L}\\p{N}-])[\\p{L}\\p{N}-]++(?:\\.[\\p{L}\\p{N}-]++)++");
    private static final String MARKUP_DELIMITERS = "[]()<>";
    private static final Map<String, String> DOCUMENT_HEADERS = Map.of("Accept", "text/html", "Accept-Encoding", "identity");
    private static final Map<String, String> IMAGE_HEADERS = Map.of("Accept", "image/png,image/jpeg,image/x-icon", "Accept-Encoding", "identity");
    private static final PublicSiteDisplay EMPTY = new PublicSiteDisplay(null, null);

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
    public PublicSiteDisplay confirm(String site, String host, SiteDisplayCandidate candidate, SocketCancellation cancellation) {
        Instant now = clock.instant();
        blockedUntil.entrySet().removeIf(row -> !row.getValue().isAfter(now));
        if (LoginSites.site(host).filter(site::equals).isEmpty()) {
            return EMPTY;
        }
        if (blockedUntil.containsKey(site)) {
            return missed(host, "backoff");
        }
        try {
            URI root = URI.create("https://" + host + "/");
            PublicUrlReader.Opened document = documents.open(root, DOCUMENT_HEADERS, 0, cancellation,
                uri -> "https".equals(uri.getScheme()) && host.equals(uri.getHost()));
            LinkPageParts.SiteHead head;
            try (PinnedResponse response = document.response()) {
                if (backOff(site, response.status())) {
                    return missed(host, "access_limited");
                }
                if (!isHtml(response)) {
                    return missed(host, "document_response");
                }
                byte[] html = limited(response, MAX_HTML_BYTES);
                if (html.length == 0) {
                    return missed(host, "document_body");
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
            byte[] icon = icon(site, host, candidate.iconUrls(), publicIcons, cancellation);
            return name == null && icon == null ? missed(host, "unconfirmed") : new PublicSiteDisplay(name, icon);
        } catch (PublicUrlRejectedException ex) {
            return missed(host, ex.reason());
        } catch (IOException | IllegalArgumentException ignored) {
            return missed(host, "document_read");
        }
    }


    private byte[] icon(String site, String host, List<String> candidates, List<URI> publicIcons, SocketCancellation cancellation) {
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
                        log.info("login site display unconfirmed host={} reason=icon_access_limited", host);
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


    private static PublicSiteDisplay missed(String host, String reason) {
        log.info("login site display unconfirmed host={} reason={}", host, reason);
        return EMPTY;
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
        if (name == null || !Objects.equals(name, cleanName(candidate)) || name.contains("://")
            || name.chars().anyMatch(character -> MARKUP_DELIMITERS.indexOf(character) >= 0) || includesDifferentHost(name, site)
            || impersonatesLabel(name, site)) {
            return null;
        }
        int end = name.offsetByCodePoints(0, Math.min(name.codePointCount(0, name.length()), MAX_NAME));
        return name.substring(0, end);
    }


    private static String cleanName(String raw) {
        if (raw == null || raw.codePointCount(0, raw.length()) > MAX_CANDIDATE_NAME) {
            return null;
        }
        String normalized = Normalizer.normalize(raw, Normalizer.Form.NFKC);
        String name = CONTROLS.matcher(SPACE.matcher(normalized).replaceAll(" ")).replaceAll("").strip();
        // 보이지 않는 글자나 결합 문자가 하나라도 남으면 다른 이름처럼 보일 수 있어 통째로 버린다
        return !name.isEmpty() && name.codePoints().allMatch(codePoint -> codePoint == ' ' || visible(codePoint)) ? name : null;
    }


    private static boolean visible(int codePoint) {
        if (codePoint == 0x115f || codePoint == 0x1160 || codePoint == 0x2800
            || Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)) {
            return false;
        }
        return switch (Character.getType(codePoint)) {
            case Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK, Character.FORMAT,
                Character.CONTROL, Character.UNASSIGNED, Character.SURROGATE, Character.PRIVATE_USE -> false;
            default -> true;
        };
    }


    /** 이름표의 이름을 그 이름의 등록 도메인이나 서비스 도메인이 아닌 곳이 쓰면 버린다. */
    private static boolean impersonatesLabel(String name, String site) {
        return LoginSites.siteOfName(name).filter(owner -> !LoginSites.serviceDomains(owner).contains(site)).isPresent();
    }


    private static boolean includesDifferentHost(String name, String site) {
        var matches = HOST_LIKE.matcher(DOTS.matcher(name).replaceAll("."));
        while (matches.find()) {
            if (isDifferentHost(matches.group(), site)) {
                return true;
            }
        }
        return false;
    }


    private static boolean isDifferentHost(String name, String site) {
        try {
            String host = IDN.toASCII(name);
            return !LoginSites.site(host).orElse(host).equalsIgnoreCase(site);
        } catch (IllegalArgumentException invalid) {
            return true;
        }
    }
}

package com.bifos.assistant.browser.application;

import com.bifos.assistant.browser.domain.BlockedSites;
import java.net.InetAddress;
import java.util.function.Predicate;
import tools.jackson.databind.JsonNode;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 브라우저가 접근할 수 있는 공개 웹 주소를 판정한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class BrowserWebAddress {

    /** 0 으로 시작하지 않는 네 마디 십진 IPv4 표기다. */
    private static final Pattern IPV4 = Pattern.compile("^((25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])\\.){3}(25[0-5]|2[0-4][0-9]|1[0-9]{2}|[1-9]?[0-9])$");
    /** 마디가 모두 숫자나 0x 16진수인 호스트다. 브라우저가 IP 로 읽는다. */
    /** 받는 호스트 모양이다. 괄호 든 IPv6 이거나 소문자 ASCII 이름이다. */
    private static final Pattern HOST = Pattern.compile("^(\\[[0-9a-f:.]+]|[a-z0-9._-]+)$");
    private static final Pattern NUMERIC = Pattern.compile("^(0x[0-9a-f]*|[0-9]+)(\\.(0x[0-9a-f]*|[0-9]+))*$");


    /**
     * 사람이 보는 웹 주소인지 본다. {@code http}, {@code https} 이고, 브라우저 망 안이나 그 기계를 가리키는 주소(localhost, 점 없는 호스트,
     * loopback·사설·link-local IP)가 아니어야 한다. 이름 풀이는 하지 않는다. 막는 사이트는 {@link BrowserSiteBlocks} 가 따로 본다.
     *
     * <p>{@code URI} 로 읽지 않는다. Chrome 은 쿼리의 {@code |} 같은 글자를 그대로 두고 열어, {@code URI} 로 읽으면 공개 페이지를 읽지
     * 못한다. 호스트는 {@link BlockedSites#host} 로 꺼내고 ASCII 글자, 숫자, 점, 하이픈, 밑줄과 괄호 든 IPv6 만 받는다. {@code %} 로 숨긴
     * 숫자 꼴 호스트를 Chrome 이 풀어 내부 주소로 가는 길을 막는다.
     */
    public static void requireWebAddress(String url) {
        String address = url == null ? "" : url.strip();
        int separator = address.indexOf("://");
        String scheme = separator < 0 ? "" : address.substring(0, separator).toLowerCase(Locale.ROOT);
        String host = BlockedSites.host(address);
        if (!("http".equals(scheme) || "https".equals(scheme)) || address.chars().anyMatch(c -> c < 0x21 || c == 0x7f)
            || !HOST.matcher(host).matches() || internalHost(host)) {
            throw new IllegalArgumentException("browser tab url is not a public web address");
        }
    }


    /** 끝의 점을 떼고 본다. 숫자 꼴의 호스트는 0 으로 시작하지 않는 네 마디 십진 표기만 받는다. Chrome 이 8진수와 16진수로 읽기 때문이다. */
    private static boolean internalHost(String raw) {
        String host = raw.replaceAll("\\.+$", "");
        if (NUMERIC.matcher(host).matches() && !IPV4.matcher(host).matches()) {
            return true;
        }
        if (host.startsWith("[") || IPV4.matcher(host).matches()) {
            try {
                // IP 표기라 이름 풀이 없이 읽는다. 표기가 틀려 풀이로 넘어가 실패하면 내부 주소로 본다
                InetAddress address = InetAddress.getByName(host.startsWith("[") ? host.substring(1, host.length() - 1) : host);
                return address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress()
                    || address.isAnyLocalAddress() || address.isMulticastAddress() || uniqueLocal(address);
            } catch (UnknownHostException | IllegalArgumentException ex) {
                return true;
            }
        }
        return !host.contains(".") || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal");
    }


    /** IPv6 의 사설 범위(fc00::/7)다. {@link InetAddress#isSiteLocalAddress()} 는 옛 fec0::/10 만 본다. */
    private static boolean uniqueLocal(InetAddress address) {
        byte[] bytes = address.getAddress();
        return bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
    }


    /**
     * 끼워진 화면들이 지금 있는 주소가 모두 읽어도 되는 주소인가. 페이지가 꾸미지 못하는 CDP 의 frame 주소라, 끼운 뒤 다른 곳으로 옮겨 간 화면도
     * 잡는다. 빈 화면({@code about:blank}, {@code about:srcdoc})은 끼운 문서와 같은 출처라 읽기 식이 안을 본다.
     */
    static boolean framesReadable(JsonNode tree, Predicate<String> readable) {
        for (JsonNode child : tree.path("childFrames")) {
            String url = child.path("frame").path("url").asString("");
            if (!(url.equals("about:blank") || url.equals("about:srcdoc") || readable.test(url)) || !framesReadable(child, readable)) {
                return false;
            }
        }
        return true;
    }
}

package com.bifos.assistant.shared.net;

import com.bifos.assistant.shared.net.PublicUrlReader.Policy;
import java.time.Duration;
import java.util.List;

/** 공개 주소를 읽는 기능이 함께 쓰는 금지 목록이다. 시간과 크기 상한은 읽는 기능이 정한다. */
public record PublicUrlRestrictions(List<String> hosts, List<String> cidrs, boolean allowWithoutBlocklist) {

    public PublicUrlRestrictions {
        hosts = List.copyOf(hosts);
        cidrs = List.copyOf(cidrs);
    }


    public boolean blocksEverything() {
        return hosts.isEmpty() && cidrs.isEmpty() && !allowWithoutBlocklist;
    }


    public Policy policy(boolean allowHttp, int maxRedirects, Duration connectTimeout, Duration readTimeout, int maxHeaderBytes) {
        return new Policy(hosts, cidrs, blocksEverything(), allowHttp, maxRedirects, connectTimeout, readTimeout, maxHeaderBytes);
    }
}

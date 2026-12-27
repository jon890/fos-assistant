package com.bifos.assistant.usage.execution.domain;

import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 읽은 웹 주소의 호스트가 밖에서 열 수 없는 내부 호스트인지 정한다.
 *
 * <p>작업 과정 줄의 사이트 이름({@link ToolDetailPolicy})과 답이 읽은 원문 주소가 함께 쓴다. 내부 호스트는 어느 쪽에도 보이지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class InternalHosts {

    /** 점이 없는 이름, 숫자와 점뿐인 IPv4 꼴, 콜론이 든 IPv6, 안에서만 쓰는 이름이다. */
    private static final Pattern INTERNAL = Pattern.compile("[^.]*|[\\d.]+|.*:.*|.*\\.(?:localhost|local|internal)");


    /** 내부 호스트인가. 소문자로 바꾸고 끝의 점을 뗀 호스트를 받는다. */
    public static boolean contains(String host) {
        return INTERNAL.matcher(host).matches();
    }
}

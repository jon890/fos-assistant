package com.bifos.assistant.connector.connection.domain;

import com.bifos.assistant.agent.domain.AgentIntroduction;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 연결 하나만 맡는 새 전문 에이전트의 이름과 소개 기본값이다. 자동 만들기와 승인 카드의 만들기가 같은 값을 쓴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class SpecialistIntroductions {

    /** 새 전문 에이전트의 아이콘이다. 운영 코드는 특정 플러그인을 모르므로 플러그인과 상관없이 같다. */
    public static final String ICON = "🤖";


    /** 「<서비스> 담당」 이다. 이름 상한을 넘으면 자른다. */
    public static String name(String connectorTitle) {
        String name = connectorTitle + " 담당";
        return name.length() <= AgentIntroduction.MAX_NAME_CHARS ? name : name.substring(0, AgentIntroduction.MAX_NAME_CHARS);
    }


    /** 사용자가 예전 기본 소개를 그대로 쓰는지 대조하는 글이다. */
    public static String legacyDescription(String connectorTitle) {
        return connectorTitle + " 일을 맡아요";
    }


    /** 플러그인 설명을 한 줄로 쓰고 소개 상한 안에서 줄인다. 설명이 없으면 서비스 이름을 쓴다. */
    public static String description(String connectorTitle, String manifestDescription) {
        String line = manifestDescription.replaceAll("\\s+", " ").strip();
        int limit = AgentIntroduction.MAX_DESCRIPTION_CHARS;
        if (line.isEmpty()) {
            String legacy = legacyDescription(connectorTitle);
            return legacy.length() <= limit ? legacy : null;
        }
        if (line.length() <= limit) {
            return line;
        }
        StringBuilder summary = new StringBuilder();
        for (String sentence : line.split("[.] ")) {
            String part = sentence.split(",", 2)[0].strip();
            int separator = summary.isEmpty() ? 0 : 2;
            if (!part.isEmpty() && summary.length() + separator + part.length() <= limit) {
                if (!summary.isEmpty()) {
                    summary.append(", ");
                }
                summary.append(part);
            }
        }
        if (!summary.isEmpty()) {
            return summary.toString();
        }
        int end = limit - 1;
        if (Character.isHighSurrogate(line.charAt(end - 1))) {
            end--;
        }
        int wordEnd = line.lastIndexOf(' ', end);
        return line.substring(0, wordEnd > end / 2 ? wordEnd : end).stripTrailing() + "…";
    }
}

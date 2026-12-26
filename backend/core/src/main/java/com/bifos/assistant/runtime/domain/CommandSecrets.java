package com.bifos.assistant.runtime.domain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** JSON 으로 다시 쓴 실패 인자 글에서 셸 명령의 옵션으로 준 비밀번호와 쿠키, 토큰을 가린다. 가릴 명령과 옵션이 늘면 이 파일을 고친다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class CommandSecrets {
    /**
     * 명령 이름과 옵션, 옵션과 값 사이의 빈칸 한 글자다. JSON 으로 다시 쓴 글의 탭과 캐리지 리턴은 {@code \t}, {@code \r} 두 글자라
     * 따로 본다. 다시 쓴 줄바꿈 {@code \n} 은 명령이 끝난 것으로 보아 넣지 않는다.
     */
    private static final String BLANK = "(?:\\s|\\\\[tr])";

    /** 옵션 값이다. 작은따옴표 값, JSON 으로 다시 쓴 글의 {@code \"..\"} 값, 공백까지의 값 중 하나다. */
    private static final String OPTION_VALUE = "(?:'[^']*'|\\\\\"[^\"\\\\]*\\\\\"|[^\\s\"\\\\]+)";

    /** {@code curl -u 사용자:값} 의 사용자와 값이다. 같은 명령 안에서만 찾는다. */
    private static final Pattern CURL_USER = Pattern.compile(
        "(" + commandName("curl") + commandGap(commandName("curl")) + BLANK + "(?:-u|--user)(?:" + BLANK + "+|=))" + OPTION_VALUE);

    /** {@code curl -b 이름=값} 과 {@code curl --cookie 이름=값} 의 쿠키 값이다. */
    private static final Pattern CURL_COOKIE = Pattern.compile(
        "(" + commandName("curl") + commandGap(commandName("curl")) + BLANK + "(?:-b|--cookie)(?:" + BLANK + "+|=))" + OPTION_VALUE);

    /** {@code sshpass -p 값} 과 {@code sshpass -p값} 의 값이다. */
    private static final Pattern SSHPASS_PASSWORD = Pattern.compile(
        "(" + commandName("sshpass") + commandGap(commandName("sshpass")) + BLANK + "-p" + BLANK + "*)" + OPTION_VALUE);

    /** {@code docker login -p 값} 의 값이다. */
    private static final Pattern DOCKER_LOGIN_PASSWORD = Pattern.compile(
        "(" + commandName("docker\\s+login") + commandGap(commandName("docker\\s+login")) + BLANK + "-p(?:" + BLANK + "+|=))" + OPTION_VALUE);

    /**
     * 띄어 쓰거나 {@code =} 로 붙인 비밀 옵션의 값이다. 끝 낱말이 password, token, secret, key 인 합성 옵션({@code --client-secret},
     * {@code --db-password})도 본다. {@code --password-stdin} 처럼 이름이 더 이어지는 옵션은 값을 받지 않아 건드리지 않는다.
     */
    private static final Pattern SECRET_OPTION = Pattern.compile(
        "(?i)((?<![\\w-])--(?:[a-z0-9]{1,32}[-_]){0,6}(?:password|passwd|token|secret|key|apikey)(?:\\s+|=))" + OPTION_VALUE);

    /** MySQL 계열 명령의 {@code -p값} 이다. {@code -p} 뒤에 붙여 쓴 값만 가린다. 띄어 쓴 {@code -p} 는 값을 묻는 뜻이다. */
    private static final Pattern MYSQL_PASSWORD = Pattern.compile(
        "(" + commandName("(?:mysql|mysqldump|mysqladmin|mariadb)") + commandGap(commandName("(?:mysql|mysqldump|mysqladmin|mariadb)")) + BLANK + "-p)" + OPTION_VALUE);


    /** 명령마다 정한 옵션의 값을 먼저 가리고, 이름이 비밀인 옵션의 값을 가린다. 따옴표 밖으로 넘지 않는다. */
    static String maskOptions(String text) {
        String masked = text;
        for (Pattern option : List.of(CURL_USER, CURL_COOKIE, DOCKER_LOGIN_PASSWORD, SSHPASS_PASSWORD, MYSQL_PASSWORD)) {
            masked = maskOptionOfEachCommand(option, masked);
        }
        return SECRET_OPTION.matcher(masked).replaceAll(match -> Matcher.quoteReplacement(match.group(1) + ToolDetailRedactor.HIDDEN));
    }


    /**
     * 명령 이름이 나오는 자리마다 따로 옵션 값을 찾아 모두 가린다. 따옴표 덩어리가 안쪽 명령 치환({@code "$(curl -u 값 …)"})까지 바깥 명령의
     * 앞부분으로 읽어도, 안쪽 명령의 자리에서 다시 찾으므로 안쪽 값과 바깥 값이 함께 가려진다. {@code replaceAll} 은 찾은 글 뒤에서만 다시
     * 찾아 안쪽 값을 놓친다.
     */
    private static String maskOptionOfEachCommand(Pattern option, String text) {
        Matcher matcher = option.matcher(text);
        List<int[]> values = new ArrayList<>();
        int from = 0;
        while (from < text.length() && matcher.find(from)) {
            values.add(new int[] {matcher.end(1), matcher.end()});
            from = matcher.start() + 1;
        }
        if (values.isEmpty()) {
            return text;
        }
        values.sort(Comparator.comparingInt(range -> range[0]));
        StringBuilder masked = new StringBuilder(text.length());
        int written = 0;
        for (int[] range : values) {
            if (range[1] <= written) {
                continue;
            }
            masked.append(text, written, Math.max(written, range[0])).append(ToolDetailRedactor.HIDDEN);
            written = range[1];
        }
        return masked.append(text, written, text.length()).toString();
    }


    /**
     * 명령 이름이다. 앞이 낱말 글자가 아니거나 JSON 으로 다시 쓴 글의 {@code \n}, {@code \t}, {@code \r} 이면 명령의 시작으로 본다.
     * 다시 쓴 글에서 줄바꿈은 역슬래시와 {@code n} 두 글자라 {@code \b} 만으로는 그 뒤 명령 이름의 앞 경계를 얻지 못한다. 원문이 역슬래시와
     * {@code n} 이었던 글도 경계로 읽어 더 가리는 쪽을 고른다.
     */
    private static String commandName(String name) {
        return "(?:(?<!\\w)|(?<=\\\\[nrt]))" + name + "\\b";
    }


    /**
     * 명령 이름에서 옵션까지 사이의 글이다. 같은 명령 안에서만 찾도록 따옴표, 줄바꿈, {@code |}, {@code ;}, {@code &} 와 같은 명령 이름이 다시
     * 나오는 곳에서 멈추고 길이 상한을 둔다. 둘이 없으면 명령 이름이 여러 번 나오는 긴 글에서 시간이 길이의 제곱으로 는다. 작은따옴표 덩어리와 JSON
     * 으로 다시 쓴 글의 {@code \"..\"} 덩어리(200자까지)는 한 번에 건너뛰어 주소 질의의 {@code &} 에서 멈추지 않는다. 짝이 없는 따옴표는 한 글자로
     * 읽는다. 덩어리마다 한 가지로만 읽어 실패한 찾기가 되돌아가며 경우를 늘리지 않는다.
     */
    private static String commandGap(String commandName) {
        return "(?:(?!" + commandName + ")(?>'(?:[^'\"\\\\\\n]|\\\\[^n]){0,200}'|\\\\\"(?:[^\"\\\\\\n]|\\\\[^n\"]){0,200}\\\\\""
            + "|[^\"\\\\\\n|;&]|\\\\[^n])){0,1000}?";
    }
}

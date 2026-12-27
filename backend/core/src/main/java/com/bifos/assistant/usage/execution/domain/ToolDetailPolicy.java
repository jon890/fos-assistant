package com.bifos.assistant.usage.execution.domain;

import com.bifos.assistant.runtime.domain.PersonalDataPatterns;
import com.bifos.assistant.runtime.domain.WithheldToolContent;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 도구 사건의 {@code detail} 을 보는 사람에게 실어 보낼지 정한다.
 *
 * <p>명령 원문은 {@code ADMIN} 역할에게만 보낸다. {@code MEMBER} 역할에게는 검색어와 사진에 던진 질문처럼
 * 사람 말로 쓰인 도구만 보낸다. 근거는 ADR-038 에 있다.
 *
 * <p>숨길 도구가 아니라 보일 도구를 적는다. 새 도구가 생기면 기본으로 숨게 하기 위해서다. 도구 이름은
 * 전체로 비교한다. 다른 MCP 서버가 같은 이름을 붙인 도구는 공개하지 않는다.
 *
 * <p>대화 스트림과 실행 트리 조회가 이 판정을 함께 쓴다. 저장은 바꾸지 않고 응답을 만들 때만 뺀다.
 *
 * <p>대화 화면의 작업 과정 줄에 붙이는 덧붙임은 {@link #shown} 이 정한다. 비서가 한 일과 맡긴 일의 목록이 같이 쓰고, 관리자에게도 원문을 주지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ToolDetailPolicy {

    /** {@code MEMBER} 역할에게도 {@code detail} 을 싣는 도구다. */
    static final Set<String> PUBLIC_TOOLS = Set.of("web_search", "vision_analyze");

    /** 읽은 주소가 시작 사건에 실리는 도구다. 주소에서 사이트 이름만 보인다. */
    private static final String PAGE_READ_TOOL = "web_extract";

    /** 검색어나 읽은 주소가 시작 사건에만 있는 웹 도구다. 끝 줄만 읽는 쪽은 그 호출의 시작 줄을 함께 읽는다. */
    public static final Set<String> STARTED_TARGET_TOOLS = Set.of("web_search", PAGE_READ_TOOL);

    /** 웹 주소에서 호스트만 잡는다. 사용자 정보와 port, 경로, 질의는 잡지 않는다. */
    private static final Pattern WEB_ADDRESS = Pattern.compile(
        "(?is)https?://(?:[^/?#\\\\\\s]*@)?([\\p{L}\\p{N}-]+(?:\\.[\\p{L}\\p{N}-]+)+)\\.?(?::\\d*)?(?:[/?#\\\\].*)?");

    /** 밖에서 열 수 없는 호스트다. IP 주소와 내부 이름이다. */
    private static final Pattern INTERNAL_HOST = Pattern.compile("[\\d.]+|.*\\.(?:localhost|local|internal)");

    /** 저장할 때 내용을 통째로 가려 남긴 자리 글이다. 덧붙임이 저장되지 않은 줄로 본다. */
    private static final Pattern WITHHELD_WHOLE = Pattern.compile("\\[[^\\[\\]]*가림[^\\[\\]]*]");


    /** 이 사람에게 이 도구의 {@code detail} 을 실어도 되는가. 도구 이름이 없으면 싣지 않는다. */
    public static boolean visibleTo(CurrentUser viewer, String toolName, boolean completed) {
        if (viewer.isAdmin()) {
            return true;
        }
        // 브라우저 도구의 detail 은 사건 스트림이 버리고 서버가 적은 사이트 이름만 둔다(docs/features/browser/agent-browser/design.md 의 「PR4 도구 줄의 사이트 이름」)
        return toolName != null && !WithheldToolContent.simpleAuth(toolName) && (PUBLIC_TOOLS.contains(toolName) || WithheldToolContent.browser(toolName)
            || completed && WithheldToolContent.taskKnowledgeRead(toolName));
    }


    /** 이 사람에게 싣는 {@code detail} 이다. 관리자가 아니면 개인 식별 값 형식을 가린다. 실을 수 없으면 null 이다. */
    public static String detailFor(CurrentUser viewer, String toolName, String detail, boolean completed) {
        if (!visibleTo(viewer, toolName, completed)) {
            return null;
        }
        return viewer.isAdmin() ? detail : PersonalDataPatterns.mask(detail);
    }


    /**
     * 작업 과정 줄에 보여도 되는 덧붙임이다. 보는 사람의 역할과 상관없이 같다. 없으면 null 이다.
     *
     * <p>검색어와 사진 질문은 시작 사건의 것만 쓴다. 끝 사건의 {@code detail} 은 도구 결과일 수 있다. 페이지 읽기는 주소에서 사이트 이름만 꺼내고, 브라우저 도구와
     * 작업 지식 읽기는 서버가 끝 사건에 적은 글을 쓴다. 모두 개인 식별 값 형식을 가린다. 저장할 때 통째로 가린 내용은 없는 것으로 본다.
     */
    public static String shown(String toolName, String detail, boolean completed) {
        if (toolName == null || detail == null || detail.isBlank() || WITHHELD_WHOLE.matcher(detail.strip()).matches()) {
            return null;
        }
        if (PAGE_READ_TOOL.equals(toolName)) {
            return completed ? null : PersonalDataPatterns.mask(host(detail));
        }
        boolean recorded = WithheldToolContent.browser(toolName) && !WithheldToolContent.simpleAuth(toolName)
            || WithheldToolContent.taskKnowledgeRead(toolName);
        return (completed ? recorded : PUBLIC_TOOLS.contains(toolName)) ? PersonalDataPatterns.mask(detail) : null;
    }


    /** 주소의 호스트다. 웹 주소가 아니거나 밖에서 열 수 없는 호스트면 null 이다. */
    private static String host(String address) {
        Matcher matcher = WEB_ADDRESS.matcher(address.strip());
        if (!matcher.matches()) {
            return null;
        }
        String host = matcher.group(1).toLowerCase(Locale.ROOT);
        return INTERNAL_HOST.matcher(host).matches() ? null : host;
    }
}

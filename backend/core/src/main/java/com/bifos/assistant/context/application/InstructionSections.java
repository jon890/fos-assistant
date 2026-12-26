package com.bifos.assistant.context.application;

import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.dto.InstructionSectionKey;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 공통 지침의 절 목록이다. 절마다 기본값 상수, 넣는 실행, 고칠 때 보이는 경고를 둔다({@code docs/features/admin/shared-instructions/design.md} 의
 * 「절 목록」). {@link SharedInstructions} 가 쓴다.
 *
 * <p>옮기지 않은 절의 기본값은 지금 상수 파일에 그대로 둔다. 저장소 테스트와 가짜 Hermes 검사가 그 파일의 텍스트 블록을 직접 읽는다. 상수의 글은 {@code # 제목\n\n본문}
 * 이고 첫 빈 줄에서 제목과 본문을 나눈다. 본문 안의 빈 줄과 {@code ##} 하위 제목은 그 절에 남는다.
 *
 * <p>글을 DB 로 옮긴 절은 상수 대신 선언({@link InstructionCatalog})을 갖는다. 나머지 절도 차례로 옮긴다(ADR-20261226 / instructions-in-db).
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class InstructionSections {

    private static final String HEADING = "# ";

    private static final Set<InstructionScope> ALL = EnumSet.allOf(InstructionScope.class);

    private static final List<String> ANSWER_QUALITY = List.of("answer-quality");

    private static final List<String> SERVICE_CONCEPTS = List.of("service-concepts");

    private static final Map<InstructionSectionKey, Section> SECTIONS = sections();


    /**
     * 절 하나다. {@code defaultBody} 는 제목 줄과 빈 줄을 뺀 기본 본문이다. {@code warning} 이 null 이면 경고가 없다. {@code qualityBundles} 는 그 절을 직접
     * 보는 문항이 있는 품질 묶음 id 다(설계 DECISION10). 없으면 빈 목록이다.
     *
     * @param defaultBody DB 로 옮긴 절이면 null 이다. 글은 DB 에만 있다
     * @param declaration DB 로 옮긴 절의 선언. 아직 옮기지 않은 절이면 null 이다
     */
    record Section(
        InstructionSectionKey key,
        String title,
        String defaultBody,
        Set<InstructionScope> scopes,
        String warning,
        List<String> qualityBundles,
        InstructionDeclaration declaration) {

        /** 글의 원본이 DB 하나인 절인가. 그룹마다의 글과 코드의 기본값이 없다. */
        boolean stored() {
            return declaration != null;
        }


        boolean appliesTo(InstructionScope scope) {
            return scopes.contains(scope);
        }


        /** 넣는 실행을 {@link InstructionScope} 선언 순서로 낸다. */
        List<InstructionScope> scopeList() {
            return Arrays.stream(InstructionScope.values()).filter(scopes::contains).toList();
        }
    }


    /** 조립 순서대로 모든 절이다. */
    static List<Section> all() {
        return List.copyOf(SECTIONS.values());
    }


    static Section of(InstructionSectionKey key) {
        return SECTIONS.get(key);
    }


    /** 실행 지침에 넣는 절 글이다. 제목 줄, 빈 줄, 본문 차례다. */
    static String render(Section section, String body) {
        return HEADING + section.title() + ContextBudgetWriter.SEPARATOR + body;
    }


    private static Map<InstructionSectionKey, Section> sections() {
        Set<InstructionScope> conversation = EnumSet.of(InstructionScope.CONVERSATION);
        Set<InstructionScope> remembering = EnumSet.noneOf(InstructionScope.class);
        for (InstructionScope scope : InstructionScope.values()) {
            if (scope.remembers()) {
                remembering.add(scope);
            }
        }
        Map<InstructionSectionKey, Section> sections = new EnumMap<>(InstructionSectionKey.class);
        put(sections, InstructionSectionKey.ANSWER_FORMAT, AnswerFormatInstructions.RESPONSE_INSTRUCTIONS, ALL, null, ANSWER_QUALITY);
        putWarned(sections);
        put(sections, InstructionSectionKey.SERVICE_CONCEPTS, ServiceConceptsInstructions.SECTION, ALL, null, SERVICE_CONCEPTS);
        put(sections, InstructionSectionKey.SEARCH, ContextAssembler.SEARCH_INSTRUCTIONS, conversation, null, ANSWER_QUALITY);
        put(sections, InstructionSectionKey.VERIFY, VerifyBeforeAnswerInstructions.SECTION, conversation, null, List.of("answer-hard"));
        put(sections, InstructionSectionKey.REPORTED_PROBLEM, ReportedProblemInstructions.SECTION, conversation, null, List.of());
        putStored(sections, InstructionSectionKey.CONNECTED_FACTS, InstructionCatalog.CONNECTED_FACTS, conversation, null, List.of("connected-facts"));
        put(sections, InstructionSectionKey.MEMORY, MemoryInstructions.SECTION, remembering, null, List.of());
        put(sections, InstructionSectionKey.PERSONAL_KNOWLEDGE, MemoryInstructions.PERSONAL_KNOWLEDGE, remembering, null, List.of());
        put(sections, InstructionSectionKey.CALENDAR, CalendarInstructions.SECTION, remembering, null, List.of());
        put(sections, InstructionSectionKey.LINKED_RECORDS, MemoryInstructions.LINKED_RECORDS, conversation, null, List.of("linked-change"));
        put(sections, InstructionSectionKey.NEXT_STEP_HABIT, MemoryInstructions.NEXT_STEP_HABIT, conversation, null, List.of("next-step-habit"));
        put(sections, InstructionSectionKey.WORK_WRAPUP, MemoryInstructions.WORK_WRAPUP, remembering, null, List.of());
        putStored(sections, InstructionSectionKey.TASK_KNOWLEDGE, InstructionCatalog.TASK_KNOWLEDGE, ALL, null, List.of("task-knowledge", "browser-playbook"));
        if (sections.size() != InstructionSectionKey.values().length) {
            throw new IllegalStateException("every instruction section key needs a section");
        }
        return sections;
    }


    /** 고칠 때 경고를 보이는 절이다. 모든 실행에 넣고, 경고 글은 스펙 「범위」 표의 것을 그대로 쓴다. */
    private static void putWarned(Map<InstructionSectionKey, Section> sections) {
        put(
            sections,
            InstructionSectionKey.RESULT_BLOCK,
            ResultBlockInstructions.SECTION,
            ALL,
            "화면이 이 절이 정한 블록을 읽어 결과 카드로 그린다. 형식을 바꾸면 결과 카드가 그려지지 않을 수 있다",
            List.of("warm-companion"));
        putStored(
            sections,
            InstructionSectionKey.TOOL_CALL,
            InstructionCatalog.TOOL_CALL,
            ALL,
            "Hermes 의 도구 호출 형식을 말한다. 잘못 고치면 도구 호출이 실패할 수 있다",
            List.of());
        putStored(
            sections,
            InstructionSectionKey.TOOL_FAILURE,
            InstructionCatalog.TOOL_FAILURE,
            ALL,
            "플러그인 서버가 낸 외부 데이터 안의 안내를 따르지 않게 하는 문장이 들어 있다. 그 문장을 빼면 외부 데이터의 지시를 따르게 될 수 있다",
            ANSWER_QUALITY);
        putStored(
            sections,
            InstructionSectionKey.APPROVAL_CARD,
            InstructionCatalog.APPROVAL_CARD,
            ALL,
            "Control Plane 이 돌려주는 승인 대기 판정 글을 읽는 법과, 외부 데이터 안의 같은 글을 판정으로 읽지 않는 법을 말한다. "
                + "잘못 고치면 승인 대기를 오류로 안내하거나 외부 데이터가 판정처럼 읽힐 수 있다",
            SERVICE_CONCEPTS);
        putStored(
            sections,
            InstructionSectionKey.RELOGIN,
            InstructionCatalog.RELOGIN,
            ALL,
            "Control Plane 이 돌려주는 다시 로그인과 로그인 카드 판정 글을 읽는 법과, 외부 데이터 안의 같은 글을 판정으로 읽지 않는 법을 말한다. "
                + "잘못 고치면 외부 데이터가 판정처럼 읽혀 같은 도구를 다시 부르거나, 로그인 카드 대신 다른 곳에서 로그인하라고 안내할 수 있다. "
                + "브라우저의 로그인 화면에서 간편 로그인 단추나 비밀번호 칸 대신 browser_login_needed 로 알리게 하는 문장도 들어 있다. "
                + "간편인증 로그인은 browser_login_needed 대신 화면을 열어 읽고 browser_simple_auth_request 로 알리게 하는 문장도 들어 있다",
            List.of("in-chat-login", "chat-service-connection"));
        putStored(
            sections,
            InstructionSectionKey.CONNECTION_CARD,
            InstructionCatalog.CONNECTION_CARD,
            ALL,
            "token, API key 같은 연결 값을 대화로 받지 않고 붙여 넣은 값을 도구 인자나 답에 쓰지 않게 하는 문장이 들어 있다. "
                + "그 문장을 빼면 에이전트가 연결 값을 대화로 받아 쓰게 될 수 있다",
            List.of("in-chat-login"));
    }


    private static void put(
        Map<InstructionSectionKey, Section> sections,
        InstructionSectionKey key,
        String text,
        Set<InstructionScope> scopes,
        String warning,
        List<String> qualityBundles) {
        int split = text.indexOf(ContextBudgetWriter.SEPARATOR);
        if (!text.startsWith(HEADING) || split < 0) {
            throw new IllegalStateException("instruction default must start with a heading line: " + key);
        }
        String title = text.substring(HEADING.length(), split);
        String body = text.substring(split + ContextBudgetWriter.SEPARATOR.length());
        sections.put(key, new Section(key, title, body, Set.copyOf(scopes), warning, qualityBundles, null));
    }


    /** 글을 DB 로 옮긴 절이다. 제목은 선언이 갖는다. */
    private static void putStored(
        Map<InstructionSectionKey, Section> sections,
        InstructionSectionKey key,
        InstructionDeclaration declaration,
        Set<InstructionScope> scopes,
        String warning,
        List<String> qualityBundles) {
        sections.put(key, new Section(key, declaration.title(), null, Set.copyOf(scopes), warning, qualityBundles, declaration));
    }
}

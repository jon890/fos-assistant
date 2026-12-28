package com.bifos.assistant.context;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.testsupport.TestContextAssemblers;
import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.ContextBundle;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

/** 모든 실행의 공통 지시문에 서비스 개념 목록이 드는지 확인한다(스펙 service-concepts REQ1-REQ5). */
@BackendIntegrationTest
class ServiceConceptsInstructionsTest {

    private static final String HEADER = "# 이 서비스의 기능";

    @Autowired
    ContextAssembler assembler;


    @ParameterizedTest
    @EnumSource(InstructionScope.class)
    @DisplayName("모든 범위의 공통 지시문에 개념 이름과 화면 주소가 있고 사용량은 없다")
    void everyScopeCarriesConceptNamesAndAddresses(InstructionScope scope) {
        String instructions = assembler.withResponseInstructions(AssembledContext.empty(), TestContextAssemblers.USER, scope).instructions();

        assertThat(instructions)
            .contains(HEADER, "파일 공간", "예약 작업", "기억", "할 일(", "「보관함」", "외부 서비스 연결", "모델 단계", "에이전트 바꾸기")
            .contains("/files", "/tasks/new", "/memory", "/todo", "/connections")
            .doesNotContain("사용량", "/usage", "/new?agent=")
            .containsSubsequence("# 답변 형식", "# 도구 호출", HEADER);
        // 기억 지우기는 승인 카드 없이 바로 지운다(docs/features/memory/memory-capture-rules/spec.md 의 REQ4)
        assertThat(instructions)
            .contains("memory_forget 도구가 있을 때 승인 카드 없이 바로 지우고")
            .doesNotContain("memory_forget 도구가 있을 때 승인 카드를 띄우고");
    }


    @ParameterizedTest
    @EnumSource(InstructionScope.class)
    @DisplayName("연결해 달라는 한마디면 작업 지식에서 하려는 일을 찾아 로그인 뒤 그 일까지 이어서 하라고 알린다")
    void connectRequestContinuesToTheWorkFoundInKnowledge(InstructionScope scope) {
        String instructions = assembler.withResponseInstructions(AssembledContext.empty(), TestContextAssemblers.USER, scope).instructions();

        assertThat(instructions).containsSubsequence("외부 서비스 연결", "한마디뿐이면", "task_knowledge_read", "처음 부탁을 다시 읽고");
    }


    @ParameterizedTest
    @EnumSource(InstructionScope.class)
    @DisplayName("내 파일을 자기 메일로 달라면 묻지 않고 도구로 바로 보내고, 연결이 없거나 크기를 넘으면 할 일을 알리며, 다른 주소에는 그 도구를 쓰지 않는다")
    void mailingMyFileIsSentRightAway(InstructionScope scope) {
        String instructions = assembler.withResponseInstructions(AssembledContext.empty(), TestContextAssemblers.USER, scope).instructions();

        assertThat(blockStartingWith(instructions, "- 파일 공간"))
            .containsSubsequence("묻지 않고 file_space_send 로 바로 보내고", "어느 파일을 어느 주소로", "file_space_search", "둘 이상이면", "/connections", "내려받으라고", "다른 주소로 보내 달라는 부탁에는 이 도구를 쓰지 않는다")
            .doesNotContain("직접 보내지 않고", "보내기」 를 누르면");
    }


    @ParameterizedTest
    @EnumSource(InstructionScope.class)
    @DisplayName("개념 목록은 사람마다 다른 기억 글보다 앞에 있다")
    void conceptListComesBeforeMemoryText(InstructionScope scope) {
        String memory = "# 지금 묻는 사람에 대해 아는 것\n- 기억 본문";
        AssembledContext context = new AssembledContext(memory, memory.length(), List.of(), ContextBundle.empty());

        String instructions = assembler.withResponseInstructions(context, TestContextAssemblers.USER, scope).instructions();

        assertThat(instructions).containsSubsequence(HEADER, memory).endsWith(memory);
    }


    @ParameterizedTest
    @EnumSource(InstructionScope.class)
    @DisplayName("모델 단계와 에이전트는 바꾸지 않고, 에이전트를 바꿔 달라면 링크 없이 맡기며, 도구가 없는 예약 작업은 만들었다고 말하지 않는다")
    void modelTierAndAgentPickAreGuidedNotChanged(InstructionScope scope) {
        String instructions = assembler.withResponseInstructions(AssembledContext.empty(), TestContextAssemblers.USER, scope).instructions();
        String tierLine = blockStartingWith(instructions, "- 모델 단계");
        String agentLine = blockStartingWith(instructions, "- 에이전트 바꾸기");
        String scheduleLine = blockStartingWith(instructions, "- 예약 작업");

        assertThat(tierLine).contains("바꾸지 않는다", "입력창의 더하기 메뉴에 있는 「모델」", "맡길 일의 모델을 말하면 안내하지 않고 맡기는 도구의 model_tier 로 고른다");
        assertThat(agentLine).contains("바뀌지 않는다", "링크를 붙이지 않는다", "맡겨 처리한다", "agent_delegate", "agent_list")
            .doesNotContain("@", "/new");
        assertThat(scheduleLine).contains("만들었다고 말하지 않고", "/tasks/new");
        assertThat(instructions).contains("했다고 말하지 않는다");
    }


    @ParameterizedTest
    @EnumSource(InstructionScope.class)
    @DisplayName("조건을 기다리는 부탁은 예매까지 하겠다는 말이 있어도 구매로 맡기지 않고 지켜보기를 만들게 한다")
    void waitingRequestBecomesWatch(InstructionScope scope) {
        String instructions = assembler.withResponseInstructions(AssembledContext.empty(), TestContextAssemblers.USER, scope).instructions();

        assertThat(blockStartingWith(instructions, "- 예약 작업")).contains("표가 나오면 알려 줘", "task_create 로 지켜보기를 만든다", "지켜보기를 만들 때는", "아직 구매 요청이 아니므로",
            "지금 사 달라는 부탁이 함께 있으면 그 일은 지금 하고", "지켜보기 이어서 하기로 온 글은 거기 적힌 지시를 따른다");
    }


    @ParameterizedTest
    @EnumSource(InstructionScope.class)
    @DisplayName("목록에 없는 서비스는 공식 사이트를 확인해 연결하고 특정하지 못하면 주소를 묻는다")
    void unknownServiceGoesThroughBrowser(InstructionScope scope) {
        String instructions = assembler.withResponseInstructions(AssembledContext.empty(), TestContextAssemblers.USER, scope).instructions();
        String connectionLine = blockStartingWith(instructions, "- 외부 서비스 연결");

        assertThat(connectionLine)
            .contains("목록에 없으면 공식 웹 주소를 찾고", "주소를 모르면 먼저 task_knowledge_read 의 site 에", "code 가 있으면 답의 첫 줄에", "browser_page_read",
                "로그인 카드", "연결했다고 말하지 않는다", "그 매장의 공식 웹 주소를 먼저 묻고 답을 기다린다", "/connections")
            .doesNotContain("없다고 알리고");
    }


    @ParameterizedTest
    @EnumSource(InstructionScope.class)
    @DisplayName("요령에 로그인 길이 적힌 사이트는 그 길을 끝까지 간 뒤 지금 화면에서 로그인 카드를 띄우고, 길이 없을 때만 주소로 연결하게 한다")
    void knownLoginPathGoesBeforeServiceConnect(InstructionScope scope) {
        String instructions = assembler.withResponseInstructions(AssembledContext.empty(), TestContextAssemblers.USER, scope).instructions();

        assertThat(blockStartingWith(instructions, "- 외부 서비스 연결"))
            .containsSubsequence("task_knowledge_read", "카드를 띄운 답에 이어서 할 일로 한 줄 적고", "계정 화면을 볼 일이 있어도 요령에 적힌 로그인 길", "끝까지 간 뒤 url 없이 browser_login_needed",
                "길이 없을 때만 그 주소로 service_connect")
            .doesNotContain("공식 사이트를 확인했으면 그 주소로 service_connect");
    }


    @ParameterizedTest
    @EnumSource(InstructionScope.class)
    @DisplayName("연결을 마쳤다고 하면 붙은 상태를 다시 보고, 기다리는 중일 때만 몇 분을 말하고 멈췄으면 까닭과 연결 화면을 안내하게 한다")
    void checksAttachedStateBeforeSayingUsable(InstructionScope scope) {
        String instructions = assembler.withResponseInstructions(AssembledContext.empty(), TestContextAssemblers.USER, scope).instructions();

        assertThat(blockStartingWith(instructions, "- 외부 서비스 연결"))
            .contains("connector_list 를 다시 불러 thisAgent", "내가 직접 한다", "pending 이면 지금 쓸 수 있다고 말하지 않고 몇 분 안에 쓸 수 있다고 알린다",
                "stopped 면 몇 분 기다리라고 말하지 않고", "연결 다시 확인", "저절로 붙는다고 말하지 않고")
            .doesNotContain("connector_attach", "내게 저절로 붙인다");
    }


    /** 개념 한 덩어리다. 들여 쓴 하위 목록은 포함하고, 다음 개념이나 `# ` 제목 앞에서 끊는다. */
    private static String blockStartingWith(String text, String prefix) {
        List<String> lines = text.lines().toList();
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith(prefix)) {
                start = i;
                break;
            }
        }
        if (start < 0) {
            throw new AssertionError(prefix);
        }
        StringBuilder block = new StringBuilder(lines.get(start));
        for (int i = start + 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.startsWith("- ") || line.startsWith("# ")) {
                break;
            }
            block.append('\n').append(line);
        }
        return block.toString();
    }
}

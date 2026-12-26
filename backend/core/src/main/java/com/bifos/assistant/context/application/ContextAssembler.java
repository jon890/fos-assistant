package com.bifos.assistant.context.application;

import com.bifos.assistant.context.domain.ResultHeader;
import com.bifos.assistant.context.application.dto.AssembledContext;
import com.bifos.assistant.context.application.dto.ComposedInstructions;
import com.bifos.assistant.context.application.dto.ContextBodyMode;
import com.bifos.assistant.context.application.dto.ContextBundle;
import com.bifos.assistant.context.domain.ContextFreshness;
import com.bifos.assistant.context.application.dto.ContextItem;
import com.bifos.assistant.context.application.dto.ContextSelection;
import com.bifos.assistant.context.application.dto.ContextSource;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.dto.MemorySearchPlacement;
import com.bifos.assistant.context.config.ContextProperties;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.memory.application.port.MemoryContextBudgets;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryContextBudget;
import com.bifos.assistant.memory.application.port.OmittedMemories;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 실행 하나에 넣을 instructions 를 조립한다.
 *
 * <p>Memory 를 먼저 문맥 묶음의 항목으로 만들고, 그 항목을 지금과 같은 글로 옮긴다(ADR-071). 같은 이름의 개인 문서와 그룹
 * 문서에 붙는 충돌 표시를 빼면 글이 바뀌지 않아 {@code instructions_hash} 도 그대로다.
 *
 * <p>지침의 층은 그룹 항상 층, 개인 항상 층, 요약 구역, 색인 층 순서다. 요약 구역은 요약 줄이 있는 개인 항목의
 * 요약만 싣는다({@code docs/features/memory/memory/flow.md} 의 「요약 구역」). 요약 구역에 실은 항목은 색인에서 뺀다.
 *
 * <p>질문과 관련된 기억 구역은 질문이 있을 때만 관련 있는 항목을 본문까지 싣고(ADR-20261015 / memory-hybrid-selection) 요약 구역에 든 항목도
 * 후보다. 이 구역은 지침이 아니라 {@link AssembledContext#turnMemory()} 로 따로 내어 이번 입력 앞에 붙는다. 지침은 질문과 상관없이 같아야
 * 그 뒤의 대화 기록이 prompt cache 에 맞는다. 그래서 색인도 번호 순으로 고정하고, 구역에 실은 항목도 색인에 제목으로 남긴다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ContextAssembler implements OmittedMemories {
    static final String GROUP_HEADER = "# 우리 그룹이 함께 아는 것";
    static final String USER_HEADER = "# 지금 묻는 사람에 대해 아는 것";
    static final String TOOL_CALL_INSTRUCTIONS = """
            # 도구 호출

            로컬 MCP 등록 이름이 mcp__... 인 도구를 tool_call 로 호출할 때 calls 배열에는 name 과 arguments 를 담은 정확히 한 항목만 넣는다.
            같은 서버의 읽기 도구도 여러 개를 묶지 말고 도구마다 별도 호출한다.
            MCP 서버 연결이 HTTP 여도 로컬 등록 이름이면 이 단건 규칙을 따른다. connectors__... HTTP 원격 도구 서버는 해당 서버의 계약을 따른다.
            """.stripTrailing();
    /**
     * 대화 실행에 넣는 검색과 출처 지침이다. 에이전트에 {@code web} 이 켜졌는지로 나누지 않고 한 벌의 글이 두 경우를 함께 말한다. 켜진 toolset 은 Hermes 만
     * 알아, 나누려면 답마다 Hermes 조회가 하나 더 든다({@code docs/features/chat/answer-quality/flow.md} 의 「지침」).
     */
    static final String SEARCH_INSTRUCTIONS = """
            # 최신 정보와 출처

            가격, 재고, 영업시간, 일정, 뉴스, 시세, 날씨, 제품 사양, 제도와 법처럼 시간이 지나면 바뀌는 사실은 web_search 도구가 있으면 기억으로 답하지 않고 검색해 확인한다. 추천과 계획에 쓰는 사실도 같다.
            어떤 출처를 볼지는 질문과 틀렸을 때의 피해를 보고 정한다. 검색 결과의 요약만으로 모자라면 web_extract 로 페이지를 읽는다.
            검색해 확인한 사실에는 web_search 와 web_extract 가 돌려준 주소로 출처 링크를 단다. 주소를 지어내지 않고, 적은 이름과 링크가 같은 곳을 가리키는지 확인한다.
            최종 답은 그 답만 읽어도 되게 한 메시지로 합쳐 쓴다.
            도구를 부르는 사이에 쓴 글은 실행이 끝나면 화면과 대화에서 사라진다. 사용자가 남겨 달라고 한 원문이나 목록은 최종 답에 그대로 넣고, 사이에 쓴 글을 위에 남겼다고 가리키지 않는다.

            ## 도구 쓰는 법

            서로 기대지 않는 검색과 페이지 읽기는 따로 불러 한 응답에 함께 담는다. 하나씩 부르거나 한 호출에 주소를 여럿 담으면 느리다. execute_code 안에서 반복문으로 부르지 않는다.
            web_search 와 web_extract 는 사용자 브라우저의 로그인 없이 읽는다. 사용자 계정의 화면(주문 내역, 장바구니, 내 정보)은 브라우저 도구로 열고, 두 도구의 결과로 로그인 여부를 정하지 않는다.
            조사를 맡길 때는 확인한 사실의 원문 주소와 찾지 못한 조건을 함께 받아 모자란 것을 찾는다. 일부가 막혀도 확인한 근거는 다음 단계에 넘긴다.
            위임 결과로 받은 근거와 결과 카드에 넣은 상품 주소도 답의 근거로 썼으면 출처 링크를 단다.

            ## 검색이 안 되면

            바뀌는 사실을 물었는데 끝내 결과가 없거나 web_search 도구가 없으면 맡긴 조사의 근거도 확인한다. 둘 다 근거가 없으면 답 첫 줄에 검색으로 확인하지 못했다는 것과 아는 정보의 기준 시점을 밝히고 아는 만큼 답한다.
            플러그인이나 브라우저 같은 다른 도구로 이번 실행에서 확인한 사실에는 확인하지 못했다는 말을 붙이지 않는다.
            """.stripTrailing();
    /**
     * 요약 구역의 머리 줄과 안내 글이다. 구역을 고르는 규칙은 {@code docs/features/memory/memory/flow.md} 의 「요약 구역」 이, 계획과 세금 답에 사정을 먼저 쓰라는 안내는
     * {@code docs/features/chat/answer-quality/spec.md} 의 DECISION40 이 갖는다.
     */
    static final String FACTS_HEADER = """
            # 지금 묻는 사람에 대해 기억한 것

            아래는 이 사람에 대해 기억한 것의 요약이다. 요약만으로 답할 수 있으면 그 줄의 상세를 읽는 memory_read 는 부르지 않는다. 상세가 필요하면 줄의 번호로 memory_read 를 불러 읽는다.
            일 맡기기, 이직과 경력, 돈과 지출, 여행과 일정처럼 이 사람의 사정이 답을 바꾸는 질문이면 답하기 전에 관련 줄의 상세를 읽는다.
            여행, 행사, 구매 계획과 세금 답은 일반론보다 아래 사실(사는 곳, 가족과 아이 나이, 맞벌이 여부, 소득)을 먼저 반영하고, 반영한 사실을 답에 한 줄로 밝힌다. 아래에 없는 사실은 지어내지 않는다.
            요약이 없는 줄은 주제만 적었다. 그 상세(지원 현황, 예약 같은 진행 중인 일)가 필요하면 memory_read 로 읽는다.
            """.stripTrailing();

    /**
     * 받는 기억 영역 목록의 머리 줄과 안내 글이다. 그룹이 고칠 수 있는 기억 절과 따로 둔다. 목록은 실행마다 그 에이전트가 받는 영역으로 만든다
     * ({@code docs/features/memory/memory-topic-thread/design.md} 의 「모델이 영역을 고르는 길(PR1)」).
     */
    static final String AREAS_HEADER = """
            # 받는 기억 영역

            이 실행이 읽고 남길 수 있는 기억 영역이다. 아래 줄의 괄호 안 key 가 그 기억이 있는 영역이다. 새로 남길 때는 주제에 맞는 영역의 key 를 collection 으로 준다.
            """.stripTrailing();

    static final String INDEX_HEADER = """
            # 더 물어볼 수 있는 것

            아래는 제목만 적은 것이다. 필요하면 memory_read 도구로 본문을 읽는다.
            """.stripTrailing();

    /** 지금 조립의 층마다 고르는 규칙이다. 값의 뜻은 {@link ContextSelection} 이 갖는다. */
    private static final Map<ContextSource, String> SELECTORS = Map.of(
        ContextSource.MEMORY_ALWAYS, ContextSelection.ALWAYS_BY_ID,
        ContextSource.MEMORY_FACTS, ContextSelection.FACTS_RECENT,
        ContextSource.MEMORY_INDEX, ContextSelection.INDEX_BY_ID);

    private final MemoryService memories;
    private final ContextProperties properties;
    private final MemoryContextBudgets budgets;
    private final Clock clock;
    private final MemorySearchSection searchSection;
    private final SharedInstructions sharedInstructions;
    private final UserProfileInstructions profileInstructions;


    /**
     * 모든 에이전트 실행에 요청자 그룹의 공통 지침({@link SharedInstructions})을 넣고 그 뒤에 요청자의 프로필 구역({@link UserProfileInstructions})과 이 실행의 기억 글을 붙인다. 절마다 넣는 실행은 절 목록이
     * 정한다. 대화 실행은 검색과 출처 절과 확인 절을, {@code memory_remember} 를 받는 실행은 기억 절을 더 받는다(ADR-20261204 / memory-auto-save).
     *
     * <p>맡긴 하위 실행과 먼저 살펴보기가 쓴다. 「이어서 할 일」 절은 넣지 않는다.
     *
     * @param user 실행을 요청한 사용자. 그 그룹이 고친 절이 기본값 대신 들어간다
     * @param scope 실행을 여는 쪽이 정한 범위다. 먼저 살펴보기는 기억 지침도 받지 않는다
     */
    public AssembledContext withResponseInstructions(AssembledContext context, CurrentUser user, InstructionScope scope) {
        return withResponseInstructions(context, user, scope, false);
    }


    /**
     * 대화 답이 쓰는 조립이다.
     *
     * @param personStartedAnswer 「딸린 기록 맞추기」 와 「이어서 할 일」 절을 넣는가. 사람이 시작한 일의 대화 답과 결과 답이면 범위와 상관없이 참이다
     */
    public AssembledContext withResponseInstructions(AssembledContext context, CurrentUser user, InstructionScope scope, boolean personStartedAnswer) {
        return withResponseInstructions(context, user, scope, personStartedAnswer, null);
    }


    /**
     * 실행의 다른 글을 이미 만든 지시문 한 벌로 공통 지침도 만드는 조립이다.
     *
     * @param set 이 실행이 고른 한 벌. null 이면 지금 판이다
     */
    public AssembledContext withResponseInstructions(
        AssembledContext context, CurrentUser user, InstructionScope scope, boolean personStartedAnswer, InstructionSet set) {
        // 범위마다 다른 절과 기억 글을 뒤에 두어 실행마다 같은 앞부분을 길게 한다
        ComposedInstructions shared = sharedInstructions.compose(user.groupId(), scope, personStartedAnswer, set);
        String instructions = shared.text() + profileInstructions.sectionFor(user.id(), scope);
        if (context.instructions() != null && !context.instructions().isBlank()) {
            instructions += ContextBudgetWriter.SEPARATOR + context.instructions();
        }
        return context.withInstructions(instructions).withInstructionSet(shared.instructionSetRef());
    }


    /**
     * 고르는 자리를 여기 하나로 모은다. 항목이 많아지면 이 클래스에서 검색으로 바꾼다.
     *
     * <p>색인 층에 쓸 자리를 먼저 떼어 두고 항상 층과 요약 구역을 담은 뒤 색인 층을 담는다. 그러지 않으면 본문이 긴
     * 항목 하나가 상한을 거의 채워 색인이 통째로 빠지고, 색인이 없으면 {@code memory_read} 로 읽을 번호도 사라져 에이전트가
     * 나머지 Memory 에 닿을 길이 없어진다. 요약 구역은 떼어 둔 자리를 쓰지 않으므로, 색인 전체가 몫(상한의 1/4) 안에 들 때는
     * 색인을 밀어내지 못한다. 몫보다 긴 색인은 몫까지만 떼어 두므로 남는 줄이 빠질 수 있다.
     *
     * <p>싣는 것은 요청자가 볼 수 있고 그 에이전트가 받는 collection 의 항목뿐이다(ADR-053). 커넥터 에이전트와
     * 찾지 못한 에이전트는 아무것도 받지 않는다.
     *
     * @param agentId 이 실행을 도는 에이전트의 번호
     */
    public AssembledContext assemble(CurrentUser user, Long agentId) {
        return assemble(user, agentId, null);
    }


    /**
     * 질문과 관련된 기억 구역까지 싣는 조립이다. 질문이 null 이거나 공백뿐이면 {@link #assemble(CurrentUser, Long)} 와 같은 글을 낸다.
     *
     * @param question 사용자가 보낸 turn 의 글이나 위임받은 실행의 작업 글
     */
    public AssembledContext assemble(CurrentUser user, Long agentId, String question) {
        return assemble(user, agentId, question, false);
    }


    /**
     * 실행을 여는 쪽이 쓰는 조립이다. 사람이 시작하지 않은 일의 실행이면 이어서 할 일 습관 문서와 예매의 묶음을 요약, 색인, 질문 관련 구역에서 모두 뺀다.
     *
     * @param fromUnattendedWork 사람이 시작하지 않은 일에서 나온 실행인가. 실행 줄에도 같은 값을 적는다
     */
    public AssembledContext assemble(CurrentUser user, Long agentId, String question, boolean fromUnattendedWork) {
        return assembleIn(user, memories.accessOf(agentId).startedBy(fromUnattendedWork), question);
    }


    /**
     * 사용자가 자기 Memory 목록을 볼 때의 조립이다. collection 을 거르지 않는다.
     *
     * <p>실행에 보내지 않는다. 목록에서 자리가 없어 빠질 항목에 표시를 다는 데만 쓴다.
     */
    public AssembledContext assembleForOwner(CurrentUser user) {
        return assembleIn(user, MemoryAccess.owner(), null);
    }


    @Override
    public Set<Long> omittedFor(CurrentUser user) {
        return Set.copyOf(assembleForOwner(user).omittedMemoryIds());
    }


    /** 정한 범위의 조립이다. 하루 정리 실행은 {@code MemoryAccess.organize} 로 그 collection 하나의 개인 기억만 받는다(ADR-20261204 / memory-job-runs). */
    public AssembledContext assembleIn(CurrentUser user, MemoryAccess access, String question) {
        Instant now = clock.instant();
        List<Memory> always = memories.alwaysInjectedFor(user, access);
        List<Memory> indexed = memories.indexedFor(user, access);
        MemoryContextBudget budget = budgets.budgetFor(user.groupId());
        long maxChars = budget.maxChars();
        // 개인 사실 후보를 빼기 전의 색인 전체로 몫을 정한다. 색인 전체가 몫(상한의 1/4) 안에 들 때는 구역에 실린 항목이
        // 색인에서 빠지므로 색인은 떼어 둔 자리보다 길어지지 않는다
        long indexBudget = Math.min(indexLength(indexed, sameNameDocuments(indexed)), maxChars / properties.indexBudgetRatio());

        ContextBudgetWriter builder = new ContextBudgetWriter(maxChars);
        builder.limit(maxChars - indexBudget);
        appendAlways(builder, GROUP_HEADER, always, MemoryScope.GROUP, now);
        appendAlways(builder, USER_HEADER, always, MemoryScope.USER, now);
        // 다른 범위에 같은 이름의 짝이 있는 문서는 요약 구역과 질문 관련 구역에 싣지 않는다. 한 줄 형식에는 충돌 표시를 붙일 자리가 없어 색인에 둔다
        Set<Long> conflicting = sameNameDocuments(indexed).keySet();
        SummaryPlacement summaries = appendFacts(
            builder, indexed.stream().filter(memory -> !conflicting.contains(memory.id())).toList(), budget.summaryMaxChars(), now);
        // 요약 구역에 든 기억도 질문과 관련되면 상세가 질문 관련 구역에 든다. 구역은 지침 밖이라 지침의 예산을 쓰지 않는다
        MemorySearchPlacement search = searchSection.place(question, indexed, conflicting, memory -> memoryFreshness(memory, now));
        // 요약 구역에 든 기억은 색인에 다시 놓지 않는다. 색인은 질문과 상관없이 번호 순이다
        List<Memory> indexOrder = search.indexOrder().stream()
            .filter(memory -> !summaries.placed().contains(memory.id()))
            .toList();
        builder.limit(maxChars);
        appendIndex(builder, indexOrder, search, summaries.overBudget(), sameNameDocuments(indexOrder), now);
        return withAreas(withSelections(withTurnMemory(builder.build(), search)), areasOf(user, access));
    }


    /** 받는 영역 목록 글이다. 영역마다 {@code - key: 이름} 한 줄이고 그룹 목록 순서다. 목록에 없는 key 는 key 만 적는다. 거르지 않는 범위와 빈 범위는 빈 글이다. */
    private String areasOf(CurrentUser user, MemoryAccess access) {
        if (access.unrestricted() || access.collections().isEmpty()) {
            return "";
        }
        Map<String, String> names = new LinkedHashMap<>();
        memories.collectionsFor(user).forEach(collection -> names.put(collection.key(), collection.displayName()));
        List<String> lines = new ArrayList<>();
        names.forEach((key, name) -> {
            if (access.collections().contains(key)) {
                lines.add("- " + key + ": " + name);
            }
        });
        access.collections().stream().filter(key -> !names.containsKey(key)).sorted().forEach(key -> lines.add("- " + key));
        return AREAS_HEADER + "\n" + String.join("\n", lines);
    }


    /** 받는 영역 목록을 기억 글 맨 앞에 둔다. 지침 예산 밖이라 고르는 규칙과 빠진 항목은 바뀌지 않는다. */
    private static AssembledContext withAreas(AssembledContext context, String areas) {
        if (areas.isEmpty()) {
            return context;
        }
        String instructions = context.instructions() == null || context.instructions().isBlank()
            ? areas
            : areas + ContextBudgetWriter.SEPARATOR + context.instructions();
        return new AssembledContext(instructions, context.chars() + instructions.length() - lengthOf(context.instructions()),
            context.omittedMemoryIds(), context.bundle(), context.turnMemory());
    }


    private static long lengthOf(String text) {
        return text == null ? 0 : text.length();
    }


    /** 질문과 관련된 기억 구역의 글을 입력 앞 기억 글로, 그 항목을 묶음 끝에 더한다. 지침은 바꾸지 않고 길이에 구역 글을 더한다. */
    private static AssembledContext withTurnMemory(AssembledContext context, MemorySearchPlacement search) {
        if (search.items().isEmpty()) {
            return context;
        }
        List<ContextItem> items = new ArrayList<>(context.bundle().items());
        items.addAll(search.items());
        long chars = context.chars() + search.section().length();
        return new AssembledContext(context.instructions(), chars, context.omittedMemoryIds(), new ContextBundle(items), search.section());
    }


    /**
     * Memory 항목마다 고른 규칙과 {@code source} 안의 순위를 붙인다(ADR-20261015 / memory-eval-gate). 빠진 항목도 순위를 받는다.
     *
     * <p>묶음 항목에만 붙고 글로 옮기지 않으므로 {@code instructions} 와 그 지문은 바뀌지 않는다. 순위는 그 {@code source} 안의 차례이고,
     * 담을 때 이미 근거를 붙인 항목도 차례를 센다.
     */
    private static AssembledContext withSelections(AssembledContext context) {
        Map<ContextSource, Integer> ranks = new EnumMap<>(ContextSource.class);
        List<ContextItem> items = context.bundle().items().stream().map(item -> {
            String selector = SELECTORS.get(item.source());
            int rank = ranks.merge(item.source(), 1, Integer::sum);
            // 요약 구역과 질문으로 고른 항목은 고른 규칙과 순위가 항목마다 달라 담을 때 이미 근거를 붙였다
            if (selector == null || item.selection() != null) {
                return item;
            }
            return item.withSelection(ContextSelection.ranked(selector, rank));
        }).toList();
        return new AssembledContext(
            context.instructions(), context.chars(), context.omittedMemoryIds(), new ContextBundle(items), context.turnMemory());
    }


    /**
     * 요약 구역을 담고 실은 항목과 예산을 넘겨 빠진 항목의 번호를 돌려준다.
     *
     * <p>예산은 항상 층 뒤에 남은 자리와 {@code summaryMaxChars} 가운데 작은 쪽이다. 고르기는 한 번만 하고, 고른 항목을 번호 순으로
     * 담는다. 고르기와 담기가 같은 길이 계산을 쓰므로 고른 항목은 모두 들어간다. 그래도 들어가지 않는 항목은 빠진 항목으로 세지 않고
     * 색인으로 돌린다. 고르지 못한 후보는 색인에 제목으로 남고 {@value ContextSelection#SUMMARY_OVER_BUDGET} 근거를 받는다.
     */
    private SummaryPlacement appendFacts(ContextBudgetWriter builder, List<Memory> indexed, long summaryMaxChars, Instant now) {
        List<Memory> candidates = indexed.stream().filter(ContextAssembler::factCandidate).toList();
        long budget = Math.min(builder.room(), summaryMaxChars);
        if (budget <= 0) {
            return new SummaryPlacement(Set.of(), ids(candidates));
        }
        List<Memory> chosen = chooseFacts(candidates, budget, builder.isEmpty());
        Set<Long> placed = new HashSet<>();
        Map<Long, Integer> chosenRanks = new HashMap<>();
        chosen.forEach(memory -> chosenRanks.put(memory.id(), chosenRanks.size() + 1));
        chosen.stream().sorted(Comparator.comparing(Memory::id)).forEach(memory -> {
            // 순위는 고른 차례(최근에 고친 순)다. 싣는 차례(번호 순)가 아니다
            ContextItem item = MemoryItems.item(
                memory,
                ContextSource.MEMORY_FACTS,
                ContextBodyMode.INLINE,
                List.of(),
                memory.title(),
                memory.summary(),
                memoryFreshness(memory, now))
                .withSelection(ContextSelection.ranked(ContextSelection.FACTS_RECENT, chosenRanks.get(memory.id())));
            if (builder.appendIfFits(FACTS_HEADER, MemoryItems.summaryLine(memory), item)) {
                placed.add(memory.id());
            } else {
                log.warn("memory summary returned an item to the index memoryId={}", memory.id());
            }
        });
        Set<Long> overBudget = new HashSet<>(ids(candidates));
        overBudget.removeAll(placed);
        return new SummaryPlacement(placed, overBudget);
    }


    private static Set<Long> ids(List<Memory> memories) {
        return memories.stream().map(Memory::id).collect(Collectors.toSet());
    }


    /**
     * 색인에 오를 항목 가운데 개인 맥락 주제 문서(기억과 개인 지식 문서)가 요약 구역의 후보다. 요약이 없으면 주제만 싣는다. 예매의 묶음은 빼고 색인에 제목만 둔다. 예매가 늘면
     * 가족 사실과 취향이 요약 구역에서 밀려난다(linked-change 설계 「요약 구역에서 빼기」).
     */
    private static boolean factCandidate(Memory memory) {
        return MemoryTopics.personal(memory) && memory.readable() && !MemoryTopics.linkedRecord(memory.documentKey());
    }


    /**
     * 최근에 고친 것부터, 같으면 번호가 큰 것부터 보며 머리와 구분 줄을 포함한 구역 글이 예산 안이면 담고 아니면 건너뛴다.
     *
     * @param startsEmpty 구역 앞에 담은 글이 없다. 글이 있으면 구역 앞의 구분 줄도 센다
     */
    private static List<Memory> chooseFacts(List<Memory> candidates, long budget, boolean startsEmpty) {
        Comparator<Memory> recentFirst = Comparator.comparing(
            Memory::updatedAt, Comparator.nullsFirst(Comparator.<Instant>naturalOrder()))
            .thenComparing(Memory::id)
            .reversed();
        List<Memory> chosen = new ArrayList<>();
        long used = 0;
        for (Memory memory : candidates.stream().sorted(recentFirst).toList()) {
            boolean first = chosen.isEmpty();
            long cost = ContextBudgetWriter.next(startsEmpty && first, !first, FACTS_HEADER, MemoryItems.summaryLine(memory))
                .length();
            if (used + cost <= budget) {
                chosen.add(memory);
                used += cost;
            }
        }
        return chosen;
    }


    /** 요약 구역의 결과다. {@code overBudget} 은 요약이 있지만 예산을 넘겨 들지 못한 항목 번호다. */
    private record SummaryPlacement(Set<Long> placed, Set<Long> overBudget) {
    }


    private void appendAlways(
        ContextBudgetWriter builder, String header, List<Memory> memories, MemoryScope scope, Instant now) {
        memories.stream()
            .filter(memory -> memory.scope() == scope)
            .filter(ContextAssembler::plainOrSkipped)
            .sorted(Comparator.comparing(Memory::id))
            .forEach(memory -> {
                ContextItem item = alwaysItem(memory, now);
                builder.append(memory.id(), header, "- " + item.body(), item);
            });
    }


    /** 항상 층의 줄은 본문까지 싣는다. */
    private ContextItem alwaysItem(Memory memory, Instant now) {
        return MemoryItems.item(
            memory,
            ContextSource.MEMORY_ALWAYS,
            ContextBodyMode.INLINE,
            List.of(),
            null,
            memory.content(),
            memoryFreshness(memory, now));
    }


    /** 색인 층의 줄은 제목만 싣는다. 본문은 {@code memory_read} 로만 읽는다. */
    private ContextItem indexItem(Memory memory, List<Memory> sameNames, Instant now) {
        List<String> conflictsWith = sameNames.stream()
            .map(other -> ContextItem.memoryRef(other.id()))
            .toList();
        return MemoryItems.item(
            memory,
            ContextSource.MEMORY_INDEX,
            ContextBodyMode.TITLE_ONLY,
            conflictsWith,
            memory.title(),
            null,
            memoryFreshness(memory, now));
    }


    /** collection 별 기준을 먼저 보고, 0 이하 기준은 신선도 판정을 끈다. */
    private ContextFreshness memoryFreshness(Memory memory, Instant now) {
        Duration staleAfter = properties
            .memoryCollectionStaleAfter()
            .getOrDefault(memory.collection(), properties.memoryStaleAfter());
        if (staleAfter == null || staleAfter.isZero() || staleAfter.isNegative()) {
            return ContextFreshness.UNKNOWN;
        }
        return ResultHeader.freshnessOf(memory.updatedAt(), now, staleAfter);
    }


    /**
     * 풀지 못한 줄은 싣지 않는다(ADR-20261103 / memory-encryption). 번호만 경고로 남긴다.
     */
    private static boolean plainOrSkipped(Memory memory) {
        if (!memory.readable()) {
            log.warn("memory context skipped an unreadable always item memoryId={}", memory.id());
            return false;
        }
        return true;
    }


    /**
     * 색인 층을 {@code order} 차례로 담는다. 요약 예산을 넘겨 빠진 항목에는 그 근거를, 질문으로 점수를 받은 항목에는 점수 근거를 붙인다.
     * 요약 예산 근거가 앞선다. 넘친 요약 수를 실행 기록에서 세게 하려는 것이다.
     */
    private void appendIndex(
        ContextBudgetWriter builder,
        List<Memory> order,
        MemorySearchPlacement search,
        Set<Long> overBudget,
        Map<Long, List<Memory>> sameNames,
        Instant now) {
        int[] overBudgetRank = {0};
        order.forEach(memory -> {
            List<Memory> others = sameNames.getOrDefault(memory.id(), List.of());
            ContextItem item = indexItem(memory, others, now);
            ContextSelection scored = search.indexSelections().get(memory.id());
            if (overBudget.contains(memory.id())) {
                overBudgetRank[0]++;
                item = item.withSelection(ContextSelection.ranked(ContextSelection.SUMMARY_OVER_BUDGET, overBudgetRank[0]));
            } else if (scored != null) {
                item = item.withSelection(scored);
            }
            builder.append(memory.id(), INDEX_HEADER, indexLine(memory.id(), memory.collection(), item.title(), others), item);
        });
    }


    /**
     * 색인 한 줄이다. 번호 뒤에 영역 key 를 적어 모델이 그 문서의 영역을 알게 한다. 제목의 줄바꿈은 공백 하나로 바꾼다. 같은 이름의 문서가 다른 범위에 있으면 그 번호를 줄
     * 끝에 적는다.
     */
    private static String indexLine(Long memoryId, String collection, String title, List<Memory> sameNames) {
        StringBuilder line = new StringBuilder("- [" + memoryId + "] (" + collection + ") " + MemoryItems.oneLine(title));
        for (Memory other : sameNames) {
            String kind = other.scope() == MemoryScope.GROUP ? "그룹" : "개인";
            line.append(" (같은 이름의 ")
                .append(kind)
                .append(" 문서 [")
                .append(other.id())
                .append("] 가 있다)");
        }
        return line.toString();
    }


    /**
     * 색인에 함께 오른 개인 문서와 그룹 문서 가운데 collection 과 document_key 가 같은 것을 서로 짝짓는다(ADR-071).
     *
     * <p>Control Plane 이 구조로 알 수 있는 충돌만 찾는다. 두 글의 뜻이 어긋나는지는 보지 않는다. 짝이 없는 항목은 맵에 없다.
     *
     * @return 항목 번호마다 범위가 다른 같은 이름 문서들. 번호 오름차순이다
     */
    private static Map<Long, List<Memory>> sameNameDocuments(List<Memory> indexed) {
        Map<List<String>, List<Memory>> byName = indexed.stream()
            .filter(memory -> memory.entryType() == MemoryEntryType.DOCUMENT && memory.documentKey() != null)
            .collect(Collectors.groupingBy(memory -> List.of(memory.collection(), memory.documentKey())));
        Map<Long, List<Memory>> sameNames = new HashMap<>();
        byName.values()
            .forEach(documents -> documents.forEach(document -> {
                List<Memory> others = documents.stream()
                    .filter(other -> other.scope() != document.scope())
                    .sorted(Comparator.comparing(Memory::id))
                    .toList();
                if (!others.isEmpty()) {
                    sameNames.put(document.id(), others);
                }
            }));
        return sameNames;
    }


    /**
     * 색인 층을 통째로 실을 때 늘어나는 글자 수다.
     *
     * <p>항상 층 뒤에 붙으므로 그 사이의 구분 줄까지 센다. 색인할 항목이 없으면 0 이고, 그때는 떼어
     * 두는 자리도 없다.
     */
    private static long indexLength(List<Memory> memories, Map<Long, List<Memory>> sameNames) {
        if (memories.isEmpty()) {
            return 0;
        }
        StringBuilder rendered = new StringBuilder();
        Set<String> headers = new HashSet<>();
        memories.stream().sorted(Comparator.comparing(Memory::id)).forEach(memory -> {
            List<Memory> others = sameNames.getOrDefault(memory.id(), List.of());
            String line = indexLine(memory.id(), memory.collection(), memory.title(), others);
            ContextBudgetWriter.appendTo(rendered, headers, INDEX_HEADER, line);
        });
        return rendered.length() + ContextBudgetWriter.SEPARATOR.length();
    }

}

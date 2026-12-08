package com.bifos.assistant.memory;

import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.context.application.ContextAssembler;
import com.bifos.assistant.memory.application.KnowledgeDocuments;
import com.bifos.assistant.memory.application.MemoryMerges;
import com.bifos.assistant.memory.application.MemoryProvenanceLinks;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.MemorySources;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.presentation.MemoryController;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.memory.profilehold.application.MemoryProfileHolds;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold.Segment;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 기억 목록 응답의 옮기는 중 표시({@code profileMoving})를 확인한다(docs/features/memory/user-profile/design.md 의 「기억 화면 표시(PR2 서버, PR3 화면)」, REQ7).
 *
 * <p>「늘 아는 것」 은 실제로 매 실행에 들어가는 기억이다. 그래서 통째로 빠지는 기억이 조립된 지시문에 없고 자리 표시도 받지 않는지를 함께 본다.
 */
@BackendIntegrationTest
@Transactional
class MemoryProfileMovingApiTest {

    private static final String NAME_QUOTE = "지수라고 불러 줘.";
    private static final String FOOD = " 매운 건 못 먹어";
    private static final String WHOLE_TITLE = "호칭 전부-5521";
    private static final String MIXED_TITLE = "호칭과 음식-5522";

    @Autowired
    MemoryService memories;

    @Autowired
    MemoryProfileHolds holds;

    @Autowired
    ContextAssembler assembler;

    @Autowired
    MemorySources sources;

    @Autowired
    KnowledgeDocuments knowledge;

    @Autowired
    MemoryProvenanceLinks provenance;

    @Autowired
    MemoryMerges merges;

    @Autowired
    MemoryExecutionReads executionReads;

    @Autowired
    AppUserRepository users;

    @Autowired
    JsonMapper json;

    private CurrentUser user;
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        String email = "profile-moving-" + UUID.randomUUID() + "@example.test";
        AppUser saved = users.saveAndFlush(AppUser.of(email, "사용자", 1L, UserRole.MEMBER));
        // 그룹 기억이 섞이지 않게 그룹 없는 요청자로 읽는다
        user = new CurrentUser(saved.id(), email, "사용자", null, UserRole.MEMBER);
        CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
        when(currentUser.require()).thenReturn(user);
        mvc = MockMvcBuilders.standaloneSetup(
            new MemoryController(memories, assembler, sources, currentUser, knowledge, provenance, null, null, merges, executionReads))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
    }


    @Test
    @DisplayName("칸 내용뿐인 기억은 whole 이고 늘 아는 것(조립된 지시문)에 없으며, 다른 내용이 남는 기억은 칸만 표시하고 늘 아는 것에 남는다")
    void wholeLeavesAlwaysKnownAndMixedStays() throws Exception {
        Memory whole = memories.create(user, MemoryScope.USER, WHOLE_TITLE, "나를 지수라고 불러", true);
        holds.write(whole, MemoryProfileHold.split(whole.revision(), List.of(new Segment("name", "나를 지수라고 불러")), "", null));
        Memory mixed = memories.create(user, MemoryScope.USER, MIXED_TITLE, NAME_QUOTE + FOOD, true);
        holds.write(mixed, MemoryProfileHold.split(mixed.revision(),
            List.of(new Segment("name", NAME_QUOTE), new Segment(null, FOOD)), "음식", "매운 것을 못 먹는다"));

        JsonNode list = readList();

        JsonNode wholeView = itemOf(list, whole.id());
        assertThat(wholeView.get("profileMoving").get("whole").asBoolean()).isTrue();
        assertThat(fields(wholeView)).containsExactly("name");
        assertThat(wholeView.get("omittedFromContext").asBoolean()).isFalse();
        JsonNode mixedView = itemOf(list, mixed.id());
        assertThat(mixedView.get("profileMoving").get("whole").asBoolean()).isFalse();
        assertThat(fields(mixedView)).containsExactly("name");
        // 늘 아는 것은 실행용 읽기를 지난 조립 결과다. 통째로 빠지는 기억은 없고 섞인 기억은 가린 글로 있다
        String instructions = assembler.assembleForOwner(user).instructions();
        assertThat(instructions).doesNotContain(WHOLE_TITLE).doesNotContain("지수").contains("매운 건 못 먹어");
    }


    @Test
    @DisplayName("나눈 뒤 바뀐 기억은 칸을 표시한 채 whole 이고, 나누지 못한 기억은 칸 목록이 빈 whole 이다")
    void staleAndUnsplitAreWhole() throws Exception {
        Memory stale = memories.create(user, MemoryScope.USER, "생일 낡음", "지수 생일은 3월이고 고양이를 좋아한다", false);
        holds.write(stale, MemoryProfileHold.split(stale.revision() - 1,
            List.of(new Segment("name", "지수"), new Segment(null, " 생일은 3월이고 고양이를 좋아한다")), "생일", null));
        Memory unsplit = memories.create(user, MemoryScope.USER, "못 나눔", "지수는 고양이와 산다", false);
        holds.write(unsplit, MemoryProfileHold.unsplitAt(unsplit.revision()));

        JsonNode list = readList();

        JsonNode staleView = itemOf(list, stale.id());
        assertThat(staleView.get("profileMoving").get("whole").asBoolean()).isTrue();
        assertThat(fields(staleView)).containsExactly("name");
        JsonNode unsplitView = itemOf(list, unsplit.id());
        assertThat(unsplitView.get("profileMoving").get("whole").asBoolean()).isTrue();
        assertThat(fields(unsplitView)).isEmpty();
    }


    @Test
    @DisplayName("가림이 없는 기억은 profileMoving 이 null 이고, 가린 기억도 목록 제목과 본문은 원문이다")
    void plainHasNoMarkAndBodyStaysOriginal() throws Exception {
        Memory plain = memories.create(user, MemoryScope.USER, "강아지 산책", "강아지와 아침마다 산책한다", false);
        Memory mixed = memories.create(user, MemoryScope.USER, MIXED_TITLE, NAME_QUOTE + FOOD, false);
        holds.write(mixed, MemoryProfileHold.split(mixed.revision(),
            List.of(new Segment("name", NAME_QUOTE), new Segment(null, FOOD)), "음식", "매운 것을 못 먹는다"));

        JsonNode list = readList();

        assertThat(itemOf(list, plain.id()).get("profileMoving").isNull()).isTrue();
        JsonNode mixedView = itemOf(list, mixed.id());
        assertThat(mixedView.get("title").asString()).isEqualTo(MIXED_TITLE);
        assertThat(mixedView.get("content").asString()).isEqualTo(NAME_QUOTE + FOOD);
    }


    private JsonNode readList() throws Exception {
        String body = mvc.perform(get("/api/v1/memories"))
            .andExpect(status().isOk())
            .andExpect(matchesContract("memory"))
            .andReturn().getResponse().getContentAsString();
        return json.readTree(body);
    }


    private static JsonNode itemOf(JsonNode list, Long id) {
        for (JsonNode item : list) {
            if (item.get("id").asLong() == id) {
                return item;
            }
        }
        throw new AssertionError("memory " + id + " is not in the list");
    }


    private static List<String> fields(JsonNode item) {
        return item.get("profileMoving").get("fields").valueStream().map(JsonNode::asString).toList();
    }
}

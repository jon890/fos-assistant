package com.bifos.assistant.usecase.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.dto.BoundAgentSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorSummary;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.hermes.application.dto.ConnectorUseCase;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usecase.application.dto.UseCaseBoard;
import com.bifos.assistant.usecase.application.dto.UseCaseCard;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * 사용 사례 탭의 위·아래 묶음을 정한다(docs/features/chat/single-chat-ui/design.md 의 「사용 사례(PR1, PR2)」). 읽기만 한다.
 *
 * <p>플러그인이 필요 없는 사례는 자원 파일 {@value #GENERAL} 하나가 갖고, 플러그인의 사례는 카탈로그의 선언에서 온다. 위 묶음은 기본 비서를
 * 포함해 요청자가 쓸 수 있는 에이전트에 지금 쓸 수 있는 바인딩이 있는 사례다. 「시작하기」 는 기본 대화로 가고, 비서는 자기에게 붙은 연결을
 * 직접 쓰거나 전문 에이전트에게 맡긴다({@code ConnectorAttachRequester} 와 같은 기준, spec DECISION48).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class UseCases {

    static final String GENERAL = "use-cases/general.json";

    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9-]{0,63}");
    /** 범주와 아이콘 이름의 형식이다. 대시보드 plugin 의 검사와 같다. */
    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]{0,39}");
    private static final int TITLE_MAX = 40;
    private static final int PROMPT_MAX = 300;
    private static final int DESCRIPTION_MAX = 80;
    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .build();

    /** 클래스를 읽을 때 한 번 읽는다. 틀리면 빈을 만들지 못해 기동이 멈춘다. */
    private static final List<UseCaseCard> GENERAL_CARDS = loadGeneral();

    private final ConnectorConnectionService connections;
    private final AgentService agents;


    /** 플러그인이 필요 없는 사례다. 파일 순서다. */
    public List<UseCaseCard> general() {
        return GENERAL_CARDS;
    }


    /**
     * 요청자의 묶음이다. 카탈로그를 읽지 못하면 플러그인이 필요 없는 사례만 위에 두고 아래는 비운다. 탭이 통째로 실패하지 않게 하려는 것이다.
     */
    public UseCaseBoard board(CurrentUser user) {
        List<ConnectorSummary> catalog;
        try {
            catalog = connections.catalog(user);
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.CONNECTOR_UNAVAILABLE) {
                throw ex;
            }
            log.warn("사용 사례 탭이 카탈로그를 읽지 못해 플러그인이 필요 없는 사례만 보인다");
            return new UseCaseBoard(GENERAL_CARDS, List.of());
        }
        Set<String> usable = agents.readableBy(user).stream()
            .map(Agent::code)
            .collect(Collectors.toCollection(HashSet::new));
        List<UseCaseCard> available = new ArrayList<>(GENERAL_CARDS);
        List<UseCaseCard> connectable = new ArrayList<>();
        for (ConnectorSummary summary : catalog) {
            // 실험 플러그인의 사례는 연결 여부와 관계없이 두 묶음 모두에 넣지 않는다(connector-tiers 설계).
            if (!summary.available() || !summary.appearance().stable()) {
                continue;
            }
            List<UseCaseCard> cards = summary.useCases().stream().map(found -> card(summary, found)).toList();
            (usableNow(summary, usable) ? available : connectable).addAll(cards);
        }
        return new UseCaseBoard(available, connectable);
    }


    /** 연결이 준비됐고, 쓸 수 있는 에이전트(기본 비서 포함)에 지금 쓸 수 있는 바인딩이 있다. */
    static boolean usableNow(ConnectorSummary summary, Set<String> usableAgents) {
        return summary.myStatus() == ConnectionStatus.READY
            && summary.bindings().stream().anyMatch(binding -> usableAgents.contains(binding.agentCode()) && ready(binding));
    }


    private static boolean ready(BoundAgentSummary binding) {
        return binding.status() == BindingStatus.READY && !binding.restartRequired();
    }


    private static UseCaseCard card(ConnectorSummary summary, ConnectorUseCase found) {
        return new UseCaseCard(summary.id(), summary.title(), found.id(), found.title(), found.prompt(), found.description(),
            found.category(), found.icon(), found.steps());
    }


    /**
     * 자원 파일을 읽고 검사한다. 틀리면 기동을 멈춘다. 틀린 사례가 조용히 빠지면 품질 묶음과 탭이 어긋난 것을 모른다. 이 파일의 사례는 모두 단계를
     * 둔다. 칸이 없거나 비었거나 null 이면 틀린 것이다(대시보드 plugin 은 빈 칸과 null 을 거절한다).
     */
    static List<UseCaseCard> loadGeneral() {
        List<ConnectorUseCase> declared;
        try (InputStream input = new ClassPathResource(GENERAL).getInputStream()) {
            declared = List.of(JSON.readValue(input, ConnectorUseCase[].class));
        } catch (IOException | JacksonException ex) {
            throw new IllegalStateException("플러그인이 필요 없는 사용 사례 파일을 읽지 못했다: " + GENERAL, ex);
        }
        Set<String> ids = new HashSet<>();
        List<UseCaseCard> cards = new ArrayList<>();
        for (ConnectorUseCase item : declared) {
            if (item.id() == null || !ID.matcher(item.id()).matches() || !ids.add(item.id())
                || !fits(item.title(), TITLE_MAX) || !fits(item.prompt(), PROMPT_MAX)
                || (item.description() != null && !fits(item.description(), DESCRIPTION_MAX))
                || !named(item.category()) || !named(item.icon()) || item.steps().isEmpty() || !ConnectorUseCase.validSteps(item.steps())) {
                throw new IllegalStateException("플러그인이 필요 없는 사용 사례가 틀렸다: " + item.id());
            }
            cards.add(new UseCaseCard(null, null, item.id(), item.title(), item.prompt(), item.description(), item.category(),
                item.icon(), item.steps().stream().map(String::strip).toList()));
        }
        return List.copyOf(cards);
    }


    /** 범주와 아이콘은 선언하지 않아도 되고, 선언했으면 이름 형식이다. */
    private static boolean named(String value) {
        return value == null || NAME.matcher(value).matches();
    }


    private static boolean fits(String value, int max) {
        return value != null && !value.isBlank() && value.strip().length() <= max;
    }
}

package com.bifos.assistant.mcp.application;

import com.bifos.assistant.browser.login.config.SavedLoginProperties;
import com.bifos.assistant.instruction.application.InstructionSets;
import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.browser.application.McpBrowserLoginNeededTool;
import com.bifos.assistant.mcp.browser.application.McpBrowserSimpleAuthRequestTool;
import com.bifos.assistant.mcp.browser.application.McpBrowserTurnWaitTool;
import com.bifos.assistant.mcp.browser.application.McpServiceConnectTool;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.McpToolRegistry;
import com.bifos.assistant.mcp.registry.application.dto.McpToolDefinition;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.server.presentation.McpSdkServer;
import com.bifos.assistant.mcp.tool.connector.application.port.ConnectorListing;
import com.bifos.assistant.mcp.tool.contentdraft.application.support.ContentDraftCalls;
import com.bifos.assistant.mcp.tool.conversation.application.support.PastConversationCalls;
import com.bifos.assistant.mcp.tool.mediaobservation.application.support.MediaObservationCalls;
import com.bifos.assistant.mcp.tool.userprofile.application.support.UserProfileReplies;
import com.bifos.assistant.mcp.tool.worktree.application.support.WorkTreeCalls;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.lang.reflect.Constructor;
import java.lang.reflect.Parameter;
import java.lang.reflect.Type;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.beans.BeanInstantiationException;
import org.springframework.beans.BeanUtils;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.info.BuildProperties;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.type.filter.AssignableTypeFilter;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;
import tools.jackson.databind.json.JsonMapper;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** 실제 도구 서비스의 정의로 만든 도구 목록이다. 정의를 만들 때 부르지 않는 협력 객체는 비워 둔다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestToolCatalogs {
    static final DelegationProperties SETTINGS = new DelegationProperties(2, 4, 16, Duration.ofSeconds(30), 1000, Duration.ofSeconds(20), Duration.ZERO);
    private static final Type DELEGATION_SETTINGS = new ParameterizedTypeReference<LiveProperties<DelegationProperties>>() {
    }.getType();
    private static final List<Class<?>> TOOLS = toolClasses();


    /** 요청을 실제 MCP SDK 로 읽고 답하는 서버다. */
    public static McpSdkServer server() {
        Properties build = new Properties();
        build.setProperty("version", "test");
        return new McpSdkServer(new BuildProperties(build), JsonMapper.builder().build());
    }


    public static McpToolCatalog catalog(LiveProperties<DelegationProperties> properties) {
        return catalog(registry(properties));
    }


    /** 준 등록부의 도구와 아직 옮기지 않은 도구를 모은 목록이다. */
    public static McpToolCatalog catalog(McpToolRegistry registry) {
        var resources = new McpBrowserTabDefinitions();
        Map<Type, Object> given = Map.of(McpBrowserTabDefinitions.class, resources, SavedLoginProperties.class, new SavedLoginProperties(true, true));
        return new McpToolCatalog(create(McpApprovalResumeTool.class, given), create(McpServiceConnectTool.class, given),
            create(McpBrowserTurnWaitTool.class, given), create(McpBrowserLoginNeededTool.class, given),
            create(McpBrowserSimpleAuthRequestTool.class, given), registry, resources);
    }


    /**
     * 실제 도구의 정의를 가진 등록부다. 도구가 쓰는 서비스는 비워 두어 부르면 실패한다.
     *
     * @param stubs 부른 것을 확인할 가짜 도구. 같은 클래스의 도구 자리에 들어간다. {@link McpTool} 이면 정의는 실제 도구가 답하고 호출만 받는다
     */
    public static McpToolRegistry registry(Object... stubs) {
        return registry(LiveProperties.fixed(DelegationProperties.class, SETTINGS), stubs);
    }


    /** 그 도구의 지금 정의다. 비서가 받는 목록에 없으면 실패한다. */
    public static McpToolDefinition definition(McpToolRegistry registry, McpToolName name) {
        return registry.definitions().stream().filter(tool -> tool.name() == name).findFirst().orElseThrow();
    }


    /** 준 자리에서 지시문을 읽는 등록부다. 도구와 {@code stubs} 는 {@link #registry(Object...)} 와 같다. */
    public static McpToolRegistry registryReading(InstructionSets sets, Object... stubs) {
        return started(sets, stubbed(LiveProperties.fixed(DelegationProperties.class, SETTINGS), stubs));
    }


    /** 인터페이스로 옮긴 도구를 모두 빼고 그 옛 선언을 넣은 등록부다. */
    static McpToolRegistry registryBefore(Object moved) {
        List<Object> tools = tools(LiveProperties.fixed(DelegationProperties.class, SETTINGS));
        tools.removeIf(McpTool.class::isInstance);
        tools.add(moved);
        return registryOf(tools.toArray());
    }


    /** 서버가 등록하는 도구를 모두 만든다. 도구를 더하거나 생성자를 바꿔도 여기를 고치지 않는다. */
    private static List<Object> tools(LiveProperties<DelegationProperties> properties) {
        Map<Type, Object> given = collaborators(properties);
        return TOOLS.stream().<Object>map(type -> create(type, given)).collect(Collectors.toCollection(ArrayList::new));
    }


    /**
     * 등록부의 도구에 비우지 않고 주는 협력 객체를 생성자 인자의 형으로 찾는 표다. 정의를 만들 때 부르는 형이 새로 생기면 여기에 더한다.
     *
     * <p>아직 등록부로 옮기지 않은 도구는 이 표를 쓰지 않는다. 그 도구의 협력 객체는 {@link #catalog(McpToolRegistry)} 의 {@code given} 에 더한다.
     */
    private static Map<Type, Object> collaborators(LiveProperties<DelegationProperties> properties) {
        Map<Type, Object> given = new HashMap<>();
        given.put(DELEGATION_SETTINGS, properties);
        given.put(ServiceTimeProperties.class, new ServiceTimeProperties("Asia/Seoul"));
        given.put(ConnectorListing.class, mock(ConnectorListing.class));
        for (Class<?> type : List.of(UserProfileReplies.class, WorkTreeCalls.class, PastConversationCalls.class, MediaObservationCalls.class,
            ContentDraftCalls.class)) {
            given.put(type, create(type, Map.of()));
        }
        return given;
    }


    /**
     * 하나뿐인 생성자로 만든다. {@code given} 에 형이 없는 인자는 비워 둔다.
     *
     * @throws IllegalStateException 만들지 못할 때. 클래스와 비워 둔 인자를 말한다
     */
    private static <T> T create(Class<T> type, Map<Type, Object> given) {
        Constructor<?>[] constructors = type.getDeclaredConstructors();
        if (constructors.length != 1) {
            throw new IllegalStateException("%s 의 생성자가 %d개라 고르지 못한다".formatted(type.getName(), constructors.length));
        }
        Parameter[] parameters = constructors[0].getParameters();
        Object[] arguments = Stream.of(parameters).map(parameter -> given.get(parameter.getParameterizedType())).toArray();
        try {
            return type.cast(BeanUtils.instantiateClass(constructors[0], arguments));
        } catch (BeanInstantiationException e) {
            String blank = IntStream.range(0, parameters.length).filter(i -> arguments[i] == null).mapToObj(i -> parameters[i].toString())
                .collect(Collectors.joining(", "));
            throw new IllegalStateException("%s 를 만들지 못했다. 필요한 인자의 형을 TestToolCatalogs 의 협력 객체에 더한다. 비워 둔 인자: %s. 까닭: %s"
                .formatted(type.getName(), blank, e.getCause()), e);
        }
    }


    /** 서버가 등록부에 넣는 것과 같은 조건으로 찾는다. {@link McpTool} 을 구현했어도 bean 이 아닌 클래스는 비서가 받지 않는다. */
    private static List<Class<?>> toolClasses() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter(new AssignableTypeFilter(McpTool.class));
        scanner.addExcludeFilter((reader, factory) -> !reader.getAnnotationMetadata().isAnnotated(Component.class.getName()));
        return scanner.findCandidateComponents("com.bifos.assistant.mcp").stream().map(BeanDefinition::getBeanClassName).sorted()
            .<Class<?>>map(name -> ClassUtils.resolveClassName(name, null)).toList();
    }


    private static McpToolRegistry registry(LiveProperties<DelegationProperties> properties, Object... stubs) {
        return registryOf(stubbed(properties, stubs));
    }


    private static Object[] stubbed(LiveProperties<DelegationProperties> properties, Object... stubs) {
        List<Object> tools = tools(properties);
        for (Object stub : stubs) {
            tools.replaceAll(tool -> !tool.getClass().isInstance(stub) ? tool : tool instanceof McpTool<?> real ? new Stubbed<>(real, stub) : stub);
        }
        return tools.toArray();
    }


    /** 준 도구만으로 시작을 마친 등록부다. */
    public static McpToolRegistry registryOf(Object... tools) {
        return started(InstructionTestSupport.sets(), tools);
    }


    private static McpToolRegistry started(InstructionSets sets, Object... tools) {
        List<McpTool<?>> implemented = new ArrayList<>();
        var beans = new StaticListableBeanFactory();
        for (int i = 0; i < tools.length; i++) {
            if (tools[i] instanceof McpTool<?> tool) {
                implemented.add(tool);
            } else {
                beans.addBean("tool" + i, tools[i]);
            }
        }
        var registry = new McpToolRegistry(implemented, beans, sets);
        registry.afterSingletonsInstantiated();
        return registry;
    }


    /** 정의는 실제 도구가 답하고 호출은 가짜가 받는다. */
    private record Stubbed<A extends Record>(McpTool<A> real, McpTool<A> stub) implements McpTool<A> {

        @SuppressWarnings("unchecked")
        Stubbed(McpTool<A> real, Object stub) {
            this(real, (McpTool<A>)stub);
        }


        @Override
        public McpToolName name() {
            return real.name();
        }


        @Override
        public int order() {
            return real.order();
        }


        @Override
        public Set<McpToolRule> rules() {
            return real.rules();
        }


        @Override
        public Class<A> arguments() {
            return real.arguments();
        }


        @Override
        public ToolVariant variant() {
            return real.variant();
        }


        @Override
        public McpToolResult call(McpCaller caller, A arguments) {
            return stub.call(caller, arguments);
        }
    }


    /** 가짜 도구 서비스가 부를 수 있는 조건만은 실제 선언으로 답하게 한다. */
    public static void answerRules(McpToolService tools) {
        McpToolCatalog catalog = catalog(LiveProperties.fixed(DelegationProperties.class, SETTINGS));
        doAnswer(call -> catalog.rulesOf(call.getArgument(0))).when(tools).rulesOf(any());
    }
}

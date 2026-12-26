package com.bifos.assistant.mcp.registry.application;

import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.domain.McpToolRule;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.registry.application.port.VariableTools;
import com.bifos.assistant.mcp.registry.domain.McpToolMethod;
import com.bifos.assistant.mcp.registry.domain.NoArguments;
import com.bifos.assistant.shared.domain.type.McpToolName;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.UndeclaredThrowableException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.aop.support.AopUtils;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;

/** 표시를 붙인 메서드로 등록하는 옛 도구를 {@link McpTool} 로 보이게 한다. 도구를 모두 인터페이스로 옮기면 지운다. */
final class AnnotatedTool implements McpTool<Record> {
    private final Object bean;
    private final Method method;
    private final McpToolMethod tool;
    private final Class<Record> arguments;


    /** @throws IllegalStateException 메서드의 모양이 맞지 않을 때. 서버가 시작하지 않는다 */
    @SuppressWarnings("unchecked")
    private AnnotatedTool(Object bean, Method method, McpToolMethod tool) {
        Class<?>[] parameters = method.getParameterTypes();
        boolean shaped = Modifier.isPublic(method.getModifiers()) && !Modifier.isStatic(method.getModifiers())
            && method.getReturnType() == McpToolResult.class
            && (parameters.length == 1 || parameters.length == 2 && parameters[1].isRecord())
            && parameters[0] == McpCaller.class;
        if (!shaped) {
            throw new IllegalStateException("도구 메서드는 public 이고 McpCaller 와 인자 record 하나까지 받아 McpToolResult 를 돌려준다: " + method);
        }
        this.bean = bean;
        this.method = AopUtils.selectInvocableMethod(method, bean.getClass());
        this.tool = tool;
        this.arguments = (Class<Record>)(parameters.length == 2 ? parameters[1] : NoArguments.class);
    }


    /** bean 의 표시를 붙인 메서드마다 하나다. 호출은 bean 의 프록시를 거친다. */
    static List<AnnotatedTool> of(Object bean) {
        Map<Method, McpToolMethod> methods = MethodIntrospector.selectMethods(AopUtils.getTargetClass(bean),
            (MethodIntrospector.MetadataLookup<McpToolMethod>)method -> AnnotatedElementUtils.findMergedAnnotation(
                method, McpToolMethod.class));
        return methods.entrySet().stream().map(entry -> new AnnotatedTool(bean, entry.getKey(), entry.getValue())).toList();
    }


    @Override
    public McpToolName name() {
        return tool.name();
    }


    @Override
    public int order() {
        return tool.order();
    }


    @Override
    public String lead() {
        return tool.lead();
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(tool.rules());
    }


    @Override
    public Class<Record> arguments() {
        return arguments;
    }


    @Override
    public ToolVariant variant() {
        return bean instanceof VariableTools variable ? variable.variantOf(tool.name()) : ToolVariant.FIXED;
    }


    @Override
    public McpToolResult call(McpCaller caller, Record received) {
        try {
            return (McpToolResult)(method.getParameterCount() == 1 ? method.invoke(bean, caller) : method.invoke(bean, caller, received));
        } catch (InvocationTargetException ex) {
            if (ex.getCause() instanceof Error error) {
                throw error;
            }
            throw ex.getCause() instanceof RuntimeException cause ? cause : new UndeclaredThrowableException(ex.getCause());
        } catch (IllegalAccessException ex) {
            throw new IllegalStateException("도구 메서드를 부르지 못했다: " + tool.name().wire(), ex);
        }
    }
}

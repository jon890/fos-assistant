package com.bifos.assistant.architecture;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * rule-54: HTTP 클라이언트를 만드는 클래스가 timeout 도 함께 정하는지 본다.
 *
 * <p>한 클래스에서 만드는 호출의 수보다 timeout 을 정하는 호출의 수가 적으면 위반이다.
 * 바이트코드는 어느 호출이 어느 객체의 것인지 알려 주지 않으므로 값의 흐름은 따라가지 않는다.
 */
final class HttpClientTimeouts extends ArchCondition<JavaClass> {

    HttpClientTimeouts() {
        super("HTTP 클라이언트를 만들 때 timeout 을 정한다");
    }


    @Override
    public void check(JavaClass item, ConditionEvents events) {
        forbid(item, RestClient.class, "create", events);
        forbid(item, HttpClient.class, "newHttpClient", events);
        atLeast(item, calls(item, RestClient.class, "builder"), calls(item, RestClient.Builder.class, "requestFactory"),
            "RestClient.builder() 마다 requestFactory", events);
        long factories = item.getConstructorCallsFromSelf().stream()
            .filter(call -> call.getTargetOwner().isEquivalentTo(SimpleClientHttpRequestFactory.class)).count();
        atLeast(item, factories, calls(item, SimpleClientHttpRequestFactory.class, "setConnectTimeout"), "요청 factory 마다 setConnectTimeout", events);
        atLeast(item, factories, calls(item, SimpleClientHttpRequestFactory.class, "setReadTimeout"), "요청 factory 마다 setReadTimeout", events);
        atLeast(item, calls(item, HttpClient.class, "newBuilder"), calls(item, HttpClient.Builder.class, "connectTimeout"),
            "HttpClient.newBuilder() 마다 connectTimeout", events);
        atLeast(item, calls(item, HttpRequest.class, "newBuilder"), calls(item, HttpRequest.Builder.class, "timeout"),
            "HttpRequest.newBuilder() 마다 timeout", events);
    }


    private static long calls(JavaClass item, Class<?> owner, String name) {
        return item.getMethodCallsFromSelf().stream()
            .filter(call -> call.getName().equals(name) && call.getTargetOwner().isEquivalentTo(owner)).count();
    }


    private static void forbid(JavaClass item, Class<?> owner, String name, ConditionEvents events) {
        if (calls(item, owner, name) > 0) {
            events.add(SimpleConditionEvent.violated(item,
                item.getName() + " 가 timeout 을 정할 수 없는 " + owner.getSimpleName() + "." + name + "() 를 부른다"));
        }
    }


    private static void atLeast(JavaClass item, long made, long set, String required, ConditionEvents events) {
        if (set < made) {
            events.add(SimpleConditionEvent.violated(item,
                item.getName() + " 에 " + required + " 이 필요하다. 만드는 곳 " + made + ", 정하는 곳 " + set));
        }
    }
}

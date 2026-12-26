package com.bifos.assistant;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * 기동 때 Spring Security 가 기본 사용자와 무작위 비밀번호를 만들고 그 값을 로그에 찍지 않게
 * {@link UserDetailsServiceAutoConfiguration} 를 제외한다. 이 서비스는 HTTP Basic 과 폼 로그인을 쓰지 않고 자체 필터로 인증하므로
 * 그 사용자로 들어갈 길이 없다. 쓰지 않는 자격 증명을 만들지 않고 로그에 비밀번호도 남기지 않으려는 것이다.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@ConfigurationPropertiesScan
public class AssistantApplication {

    public static void main(String[] args) {
        if (InstructionCheckApplication.requested(args)) {
            System.exit(InstructionCheckApplication.run(args));
        }
        SpringApplication.run(AssistantApplication.class, args);
    }
}

package com.bifos.assistant.instruction.config;

import com.bifos.assistant.instruction.domain.InstructionCatalog;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 서버가 쓸 선언 목록을 넣는다. 테스트는 다른 목록으로 앞 이미지와 뒤 이미지를 흉내 낸다. */
@Configuration
public class InstructionConfig {

    @Bean
    InstructionCatalog instructionCatalog() {
        return InstructionCatalog.current();
    }
}

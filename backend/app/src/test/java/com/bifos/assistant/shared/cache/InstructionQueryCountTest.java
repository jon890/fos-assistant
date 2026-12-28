package com.bifos.assistant.shared.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.context.application.SharedInstructions;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.TestPlaybookData;
import com.bifos.assistant.testsupport.ThreadSqlCounter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 실행마다 하는 지시문 조립이 DB 를 몇 번 읽는지 본다. */
@BackendIntegrationTest
class InstructionQueryCountTest {

    @Autowired
    SharedInstructions shared;

    @Autowired
    JdbcTemplate jdbc;


    @Test
    @DisplayName("공용 playbook 을 한 번 읽은 뒤의 지시문 조립은 지시문의 판 번호만 DB 에서 읽는다")
    void readsOnlyEditionNumber() {
        TestPlaybookData.seed(jdbc);
        shared.compose(1L, InstructionScope.CONVERSATION, true);

        ThreadSqlCounter.start();
        String text = shared.compose(1L, InstructionScope.CONVERSATION, true).text();

        assertThat(ThreadSqlCounter.stop()).isEqualTo(1);
        assertThat(text).contains("공용 playbook: ", "coupang (coupang.com)");
    }
}

package com.bifos.assistant.proactive.seed.infra.repository;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/** 시도 세기를 실제 MySQL 에서도 돌린다. MySQL 은 SET 대입을 왼쪽부터 평가해 H2 와 다르게 셀 수 있다. */
@MysqlIntegrationTest
class KnowledgeSeedRepositoryMysqlTest extends KnowledgeSeedRepositoryTest {

}

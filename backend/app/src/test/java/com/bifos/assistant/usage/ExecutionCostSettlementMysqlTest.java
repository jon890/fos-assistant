package com.bifos.assistant.usage;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/**
 * {@link ExecutionCostSettlementTest} 의 잠금 검사를 MySQL 에서 함께 돌린다.
 *
 * <p>잠금을 기다린 뒤 상대가 저장한 왕복과 종료를 보는지는 MySQL 의 REPEATABLE READ 에서만 실패가 드러난다. H2 는 문장마다 새로 커밋된 값을
 * 읽어, 잠금보다 먼저 일반 조회를 해도 통과한다.
 */
@MysqlIntegrationTest
class ExecutionCostSettlementMysqlTest extends ExecutionCostSettlementTest {

}

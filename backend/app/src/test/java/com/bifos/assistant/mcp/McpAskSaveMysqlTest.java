package com.bifos.assistant.mcp;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/** 카드에서 고른 저장을 실제 MySQL 에서도 본다. 잠금을 기다린 뒤 최신 기억을 읽는지는 REPEATABLE READ 에서만 드러난다. */
@MysqlIntegrationTest
class McpAskSaveMysqlTest extends McpAskSaveTest {

}

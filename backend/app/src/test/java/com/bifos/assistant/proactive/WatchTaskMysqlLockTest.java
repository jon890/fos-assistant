package com.bifos.assistant.proactive;

import com.bifos.assistant.testsupport.MysqlIntegrationTest;

/**
 * {@link WatchTaskTest} 의 잠금 순서 검사를 MySQL 에서 함께 돌린다.
 *
 * <p>알림과 발화 줄의 외래 키가 사용자 줄에 공유 잠금을 얻는 것은 MySQL 에서만 드러난다. 작업 줄을 먼저 잠그면 고치기와 교착한다.
 */
@MysqlIntegrationTest
class WatchTaskMysqlLockTest extends WatchTaskTest {

}

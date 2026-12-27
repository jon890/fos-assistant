import type { CareerDatabase } from "../database.ts";

/** 질의를 실행하는 연결이다. transaction 안팎에서 같은 연결을 쓴다. */
export type DbClient = CareerDatabase;

/**
 * 쓰기 transaction 을 연다. `BEGIN IMMEDIATE` 가 파일의 쓰기 잠금을 먼저 잡아
 * Backend 가 실행 행 잠금으로 세우던 순서를 대신한다. 저장소의 `lock*` 메서드는 그래서 행을 읽기만 한다.
 *
 * 여러 저장소를 함께 고치는 서비스는 여기서 받은 `tx` 를 모든 호출에 넘겨 transaction 하나를 지킨다.
 */
export function inWriteTransaction<T>(
  db: CareerDatabase,
  callback: (tx: DbClient) => Promise<T>,
): Promise<T> {
  return db.transaction(() => callback(db));
}

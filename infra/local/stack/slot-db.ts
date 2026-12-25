// 슬롯의 MySQL 에 SQL 을 돌린다.
import { spawnSync } from "node:child_process";

import { StackError } from "./process.ts";

/** 슬롯의 MySQL 컨테이너 안에서 SQL 을 돌린다. 비밀번호는 컨테이너 안의 환경 변수로만 넘긴다. */
export function slotQuery(
  container: string,
  sql: string,
  timeout?: number,
): string {
  const result = spawnSync(
    "docker",
    [
      "exec",
      "-i",
      container,
      "sh",
      "-c",
      'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --default-character-set=utf8mb4 --batch --skip-column-names assistant',
    ],
    { encoding: "utf-8", input: sql, timeout },
  );
  if (result.status !== 0)
    throw new StackError(
      `로컬 DB 에 물어보지 못했다\n${(result.stderr ?? "").trim()}`,
    );
  return result.stdout;
}

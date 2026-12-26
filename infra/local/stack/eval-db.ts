// 슬롯의 MySQL 에 평가 DB 와 그 계정을 만든다.
import { readFileSync } from "node:fs";
import { join } from "node:path";

import { CONTAINER_PREFIX } from "../shared/config.ts";
import { composeArgs } from "./compose.ts";
import { PATHS } from "./paths.ts";
import { longRun } from "./process.ts";
import { slotQuery } from "./slot-db.ts";

/**
 * 평가 DB 와 계정을 만드는 SQL 이다. 이미 있으면 비밀번호와 권한만 맞춘다. 이름은 application-local.yml 의 assistant.eval-db 와 같다.
 * 계정에는 운영처럼 DROP 권한을 주지 않는다. DROP 을 쓴 평가 마이그레이션이 여기서도 실패하게 하려는 것이다.
 */
export function evalDbSql(password: string): string {
  if (!/^[0-9a-f]+$/.test(password))
    throw new Error("평가 DB 비밀번호가 스택이 만든 모양이 아니다");
  return [
    "CREATE DATABASE IF NOT EXISTS assistant_eval CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;",
    `CREATE USER IF NOT EXISTS 'assistant_eval'@'%' IDENTIFIED BY '${password}';`,
    `ALTER USER 'assistant_eval'@'%' IDENTIFIED BY '${password}';`,
    "GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON assistant_eval.* TO 'assistant_eval'@'%';",
  ].join("\n");
}

/** Control Plane 을 띄우기 전에 부른다. MySQL 만 먼저 띄운다. 비밀번호는 표준 입력으로만 넘긴다. */
export function ensureEvalDb(): void {
  longRun(
    "eval-db-mysql",
    "docker",
    composeArgs(["up", "-d", "--wait", "mysql"]),
  );
  slotQuery(
    `${CONTAINER_PREFIX}mysql`,
    evalDbSql(
      readFileSync(join(PATHS.secrets, "eval-mysql-password"), "utf-8").trim(),
    ),
  );
}

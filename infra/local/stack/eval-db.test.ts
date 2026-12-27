import assert from "node:assert/strict";
import test from "node:test";

import { evalDbSql } from "./eval-db.ts";

test("평가 DB 를 만드는 SQL 은 다시 돌려도 되고, 계정에 DROP 권한을 주지 않는다", () => {
  const sql = evalDbSql("0a1b");

  assert.match(sql, /CREATE DATABASE IF NOT EXISTS assistant_eval /);
  assert.match(sql, /CREATE USER IF NOT EXISTS 'assistant_eval'/);
  assert.match(sql, /ON assistant_eval\.\* TO/);
  assert.doesNotMatch(sql, /\bDROP\b|ALL PRIVILEGES/i);
});

test("스택이 만들지 않은 모양의 비밀번호는 SQL 에 넣지 않는다", () => {
  assert.throws(() => evalDbSql("a' OR '1"));
});

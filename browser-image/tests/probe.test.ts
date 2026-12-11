// 이미지 검사(probe.ts)가 판정에 쓰는 함수가 맞게 판정하는지 확인한다. 컨테이너를 띄우는 부분은 browser-image workflow 가 돌린다.

import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import test from "node:test";
import { FIELDS } from "../service/action-log.ts";
import {
  inSubnet,
  leaksKey,
  logLineProblems,
  siteHosts,
  siteUrls,
  tabsKept,
} from "../scripts/probe.ts";

test("다른 사이트 주소는 호스트 이름이 모두 다르고 첫 주소만 합성 쿠키를 남긴다", () => {
  const urls = siteUrls(8);
  assert.equal(new Set(urls.map((url) => new URL(url).hostname)).size, 8);
  assert.deepEqual(
    urls.map((url) => new URL(url).hostname),
    siteHosts(8),
  );
  assert.equal(new URL(urls[0]).pathname, "/set-cookie");
  assert.ok(urls.slice(1).every((url) => new URL(url).pathname === "/"));
});

test("기록 줄에 정한 칸 밖의 칸이 있거나 JSON 이 아니면 문제로 잡는다", () => {
  assert.deepEqual(
    logLineProblems(
      ['{"at":"x","op":"ready","caller":"system","ms":1,"result":"ok"}'],
      FIELDS,
    ),
    [],
  );
  assert.deepEqual(
    logLineProblems(
      ['{"op":"ready","url":"https://a.example/?q=1"}', "not json"],
      FIELDS,
    ),
    ["log line 0 has fields url", "log line 1 is not json"],
  );
});

test("열쇠가 base64 나 hex 로 출력에 있으면 샌 것으로 본다", () => {
  const key = randomBytes(32);
  assert.equal(leaksKey(`"Env": ["KEY=${key.toString("base64")}"]`, key), true);
  assert.equal(leaksKey(`arg ${key.toString("hex")}`, key), true);
  assert.equal(leaksKey(`"Env": ["BROWSER_CDP_PORT=1"]`, key), false);
});

test("서비스를 다시 띄운 뒤 앞 탭이 같은 번호와 주소로 남아 있어야 그대로다", () => {
  const before = [
    { id: "A", url: "http://site1.test:8080/set-cookie" },
    { id: "B", url: "http://site2.test:8080/" },
  ];
  assert.equal(
    tabsKept(before, [
      ...before,
      { id: "C", url: "about:blank#service-stopped" },
    ]),
    true,
  );
  assert.equal(tabsKept(before, [before[0]]), false);
  assert.equal(
    tabsKept(before, [before[0], { id: "B", url: "about:blank" }]),
    false,
  );
});

test("웹 서버 주소까지 셋을 망 안에 둘 수 있는지 본다", () => {
  assert.equal(inSubnet("198.18.100.5", "198.18.100.0/24"), true);
  assert.equal(inSubnet("198.18.101.1", "198.18.100.0/24"), false);
});

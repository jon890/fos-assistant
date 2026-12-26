import assert from "node:assert/strict";
import { existsSync, mkdtempSync, readFileSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { test } from "node:test";

import "./test-slot.ts";
import {
  claimSlotIndex,
  dataPaths,
  EVALUATION_EMAIL,
  FAKE_ACCOUNT_SEQ,
  financialAccountEnv,
  googleWebEnv,
  slotValues,
  SOURCE_ROOT,
} from "./config.ts";
import { sessionCookieName, sessionTarget } from "./web-session.ts";

test("git 없이 쓰는 기준 root 는 infra/local 을 담은 저장소 root 다", () => {
  assert.ok(
    existsSync(join(SOURCE_ROOT, "infra/local/shared/config.ts")),
    SOURCE_ROOT,
  );
  assert.ok(existsSync(join(SOURCE_ROOT, "AGENTS.md")), SOURCE_ROOT);
});

test("새 슬롯 번호는 Docker 에 남은 망과 대역이 겹치는 번호를 건너뛴다", (t) => {
  const root = mkdtempSync(join(tmpdir(), "slots-subnet-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const used = () => [
    { network: "old-a", subnet: "10.247.74.0/24" },
    { network: "old-b", subnet: "10.247.75.0/24" },
    // 더 넓은 대역도 겹친다. 3번과 4번(76, 77)을 덮는다
    { network: "old-c", subnet: "10.247.76.0/23" },
    { network: "other", subnet: "172.18.0.0/16" },
  ];
  assert.equal(claimSlotIndex("a", root, used), 5);
});

test("이미 잡은 번호는 대역이 겹쳐도 바꾸지 않고, 자기 이름의 망은 겹침으로 보지 않는다", (t) => {
  const root = mkdtempSync(join(tmpdir(), "slots-own-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const own = () => [{ network: "fos-local-a", subnet: "10.247.74.0/24" }];
  assert.equal(claimSlotIndex("a", root, own), 1);
  const other = () => [{ network: "x", subnet: "10.247.74.0/24" }];
  assert.equal(claimSlotIndex("a", root, other), 1);
});

test("Google 값이 비면 기본 슬롯을 포함해 자리표시자를 받아 화면이 뜨고, 채운 값은 그대로 쓴다", () => {
  for (const value of Object.values(googleWebEnv(new Map())))
    assert.equal(value, "local-slot-placeholder");
  const filled = new Map([["AUTH_GOOGLE_ID", "real-id"]]);
  assert.equal(googleWebEnv(filled).AUTH_GOOGLE_ID, "real-id");
});

test("관리자가 주문할 수 있는 계좌는 전용 슬롯에서 순번을 줄 때만 열고 기본 슬롯에서는 거절하며, 지어낸 계좌는 평가 사용자에게만 연다", () => {
  const email = "admin@example.com";
  const fake = `${FAKE_ACCOUNT_SEQ}:${EVALUATION_EMAIL}`;
  for (const slot of [0, 3])
    assert.deepEqual(financialAccountEnv(slot, undefined, email), {
      ASSISTANT_FINANCIAL_ALLOWED_ACCOUNTS: fake,
    });
  assert.deepEqual(financialAccountEnv(3, "1", email), {
    ASSISTANT_FINANCIAL_ALLOWED_ACCOUNTS: `${fake},1:${email}`,
  });
  assert.throws(() => financialAccountEnv(0, "1", email), /기본 슬롯/);
  assert.throws(() => financialAccountEnv(3, "1,2", email), /숫자/);
});

test("Hermes 는 금융 보호 상태를 물을 Control Plane 주소를 받는다", () => {
  const compose = readFileSync(
    join(SOURCE_ROOT, "infra/local/compose.yml"),
    "utf-8",
  );
  const hermes = compose.split(/^  (?=[a-z-]+:$)/m).find((part) => {
    return part.startsWith("hermes:");
  });
  // 코드가 뒤에 내부 경로를 붙이므로 주소만 준다
  assert.match(
    hermes ?? "",
    /^ +FOS_CONNECTOR_EXECUTIONS_BASE_URL: http:\/\/[\w.-]+:\d+$/m,
  );
});

test("어느 슬롯이든 Control Plane 은 같은 가격표 경로를 받고, up 이 만든 자기 슬롯의 쓸 수 있는 폴더를 그 자리에 붙인다", () => {
  const compose = readFileSync(
    join(SOURCE_ROOT, "infra/local/compose.yml"),
    "utf-8",
  );
  // backend 서비스의 줄만 본다. 다음 서비스는 두 칸 들여쓴 이름으로 시작한다
  const backend = compose.split(/^ {2}backend:$/m)[1]?.split(/^ {2}\w/m)[0];
  assert.ok(backend, "compose.yml 에 backend 서비스가 없다");
  const catalog = backend.match(/^ +ASSISTANT_PRICING_CATALOG: (\S+)$/m)?.[1];
  assert.ok(catalog, "가격표 경로를 넘기지 않아 사용 금액이 빈다");
  // 받기를 끄면 빈 슬롯에 가격표가 생기지 않는다
  assert.doesNotMatch(backend, /ASSISTANT_PRICING_SYNC_CRON/);

  const folders = [slotValues("default", 0), slotValues("a", 1)].map((slot) => {
    const mounts = [...backend.matchAll(/^ +- (\$\{\S+)$/gm)].map(([, mount]) =>
      mount.replaceAll("${FOS_LOCAL_STACK_HOME}", slot.dataRoot),
    );
    // up 은 dataPaths 의 폴더를 모두 만든다. 끝에 :ro 가 붙으면 받은 파일로 바꾸지 못한다
    const { pricing } = dataPaths(slot.dataRoot);
    assert.ok(
      mounts.includes(`${pricing}:${dirname(catalog)}`),
      `${slot.name} 슬롯이 가격표 폴더를 쓸 수 있게 붙이지 않았다`,
    );
    return pricing;
  });
  assert.equal(new Set(folders).size, folders.length);
});

test("open 은 이 슬롯의 localhost 주소와 경로만 받고 운영 주소와 다른 포트는 거절한다", () => {
  assert.equal(sessionTarget(undefined, 47301), "http://localhost:47301/");
  assert.equal(sessionTarget("/chat", 47301), "http://localhost:47301/chat");
  for (const input of [
    "https://assistant.example.com/chat",
    "//assistant.example.com",
    "/\\assistant.example.com",
    "http://localhost:47300/",
    "https://localhost:47301/",
    "http://user@localhost:47301/",
    "http://localhost.example.com:47301/",
  ])
    assert.throws(() => sessionTarget(input, 47301), /운영 주소/, input);
});

test("로그인 쿠키 이름은 web 의 슬롯별 쿠키 앞머리와 같다", () => {
  assert.equal(
    sessionCookieName({ index: 0, name: "default" }),
    "authjs.session-token",
  );
  assert.equal(
    sessionCookieName({ index: 2, name: "a" }),
    "authjs-a.session-token",
  );
});

test("Claude Code 버전은 Dependabot 이 보는 파일에 하나로 고정돼 있고 그 폴더를 매주 본다", () => {
  const pkg = JSON.parse(
    readFileSync(
      join(SOURCE_ROOT, "infra/local/claude-code/package.json"),
      "utf-8",
    ),
  );
  assert.match(
    pkg.dependencies["@anthropic-ai/claude-code"],
    /^\d+\.\d+\.\d+$/,
  );
  assert.match(
    readFileSync(join(SOURCE_ROOT, ".github/dependabot.yml"), "utf-8"),
    /directory: "\/infra\/local\/claude-code"\n\s+schedule:\n\s+interval: "weekly"/,
  );
});

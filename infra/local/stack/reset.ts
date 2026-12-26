// 슬롯의 DB 전체나 사용자 한 명을 처음 상태로 되돌린다.
import { existsSync, mkdirSync, rmSync } from "node:fs";
import { join } from "node:path";

import { stopWatch } from "../model-account/route-watch.ts";
import { CONTAINER_PREFIX, SLOT } from "../shared/config.ts";
import {
  parseResetArgs,
  resetUser,
  targetProblem,
} from "../verify/reset-user.ts";
import { composeArgs } from "./compose.ts";
import { inspectContainer, projectRunning } from "./containers.ts";
import { removeManagedProfiles } from "./managed-profiles.ts";
import { routePaths } from "./model-route.ts";
import { COMPOSE_ENV, PATHS, ROOT } from "./paths.ts";
import { StackError, log, longRun, sh } from "./process.ts";
import { removeBrowsers } from "./side-containers.ts";
import { slotQuery } from "./slot-db.ts";
import { lockedStart } from "./slot-memory.ts";
import {
  OWNER_FILE,
  claimSlot,
  readSlotOwner,
  slotOwnerProblem,
  startClaimed,
} from "./slot-owner.ts";
import { pyYamlProblem, up } from "./up.ts";

/** Control Plane DB 와 평가 DB, Control Plane 이 만든 profile, profile 키를 비운다. 소유 검사 뒤에만 부른다. */
function emptyDb(): void {
  stopWatch(routePaths());
  longRun(
    "reset-stop",
    "docker",
    composeArgs(["stop", "web", "backend", "hermes"]),
  );
  removeBrowsers();
  longRun(
    "reset-mysql",
    "docker",
    composeArgs(["up", "-d", "--wait", "mysql"]),
  );
  // 평가 DB 도 함께 비운다. 결과만 남으면 지운 대화를 가리킨다. 빈 평가 DB 는 끝의 up 이 만든다
  // 비밀번호는 컨테이너 안의 환경 변수로만 넘긴다. 사용자 권한은 DB 단위라 지웠다 만들어도 남는다
  sh("docker", [
    "exec",
    `${CONTAINER_PREFIX}mysql`,
    "sh",
    "-c",
    'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot -e "DROP DATABASE IF EXISTS assistant; CREATE DATABASE assistant CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci; DROP DATABASE IF EXISTS assistant_eval"',
  ]);
  const removed = removeManagedProfiles(join(PATHS.hermesHome, "profiles"));
  rmSync(PATHS.profileKeys, { recursive: true, force: true });
  mkdirSync(PATHS.profileKeys, { recursive: true });
  log(
    `DB 를 비우고 Control Plane 이 만든 profile ${removed.length}개(${removed.join(", ") || "없음"})와 profile 키를 지웠다. Codex 로그인은 남겼다`,
  );
}

/**
 * Control Plane DB 와 Control Plane 이 만든 Hermes profile, profile 키만 비우고 다시 띄운다.
 * Hermes root 의 Codex 로그인(auth.json)과 root 설정, 사용자 브라우저 저장 로그인은 남긴다.
 * profile 을 남기면 빈 DB 의 첫 관리자 만들기가 "profile already exists" 로 실패한다.
 */
export async function resetDb(args: string[]): Promise<void> {
  if (args.some((arg) => arg !== "--take-over" && arg !== "--no-reattach"))
    throw new StackError("사용법: reset-db [--take-over] [--no-reattach]");
  if (!existsSync(COMPOSE_ENV))
    throw new StackError("스택을 한 번도 띄우지 않았다. up 을 먼저 돌린다");
  const yaml = pyYamlProblem();
  if (yaml) throw new StackError(yaml);
  // DB 를 비우기 전에 본다. 끝의 up 에서 멈추면 이미 다른 워크트리의 데이터를 지운 뒤다.
  // 메모리도 여기서 확인한다. MySQL 이 먼저 떠서 끝의 up 은 이미 켜진 슬롯으로 본다
  startClaimed({
    running: projectRunning(SLOT.project),
    locked: lockedStart,
    claim: () => claimSlot(args.includes("--take-over")),
    work: emptyDb,
  });
  await up(args.filter((arg) => arg === "--no-reattach"));
}

/** 사용자 한 명만 처음 상태로 되돌린다. 이 슬롯의 DB 인지, 다른 워크트리가 쓰는 슬롯이 아닌지 먼저 본다. */
export async function resetSlotUser(args: string[]): Promise<void> {
  const parsed = parseResetArgs(args);
  const mysql = `${CONTAINER_PREFIX}mysql`;
  const problem =
    targetProblem(
      SLOT,
      process.env.DOCKER_HOST ||
        sh("docker", [
          "context",
          "inspect",
          "--format",
          "{{.Endpoints.docker.Host}}",
        ]),
      inspectContainer(mysql),
      inspectContainer(`${CONTAINER_PREFIX}backend`),
    ) ??
    slotOwnerProblem(readSlotOwner(OWNER_FILE), {
      worktree: ROOT,
      running: true,
      slot: SLOT.name,
      takeOver: "up --take-over 를 먼저 돌려",
    });
  if (problem) throw new StackError(problem);
  await resetUser(parsed, (sql) => slotQuery(mysql, sql), log);
}

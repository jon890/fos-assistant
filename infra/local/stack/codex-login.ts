// Codex 로그인 파일을 모든 슬롯이 공용 폴더의 한 벌로 함께 쓰게 한다.
import {
  existsSync,
  lstatSync,
  mkdirSync,
  readlinkSync,
  renameSync,
  rmSync,
  symlinkSync,
} from "node:fs";
import { join } from "node:path";

import { StackError } from "./process.ts";

/** Hermes 가 Codex 로그인을 두는 파일과 그 갱신을 줄 세우는 잠금 파일이다(Hermes 의 auth.json, auth.lock). */
const CODEX_AUTH_FILES = ["auth.json", "auth.lock"];

/** Hermes 집 안에서 Codex 로그인 파일이 가리킬 상대 링크다. */
export function codexAuthLink(name: string): string {
  return `codex-auth/${name}`;
}

function readLink(file: string): string | undefined {
  return lstatSync(file, { throwIfNoEntry: false })?.isSymbolicLink()
    ? readlinkSync(file)
    : undefined;
}

/**
 * 슬롯의 Hermes 집에 Codex 로그인 파일을 공용 폴더(CODEX_AUTH_ROOT)로 가리키는 링크를 둔다. 결과를 한 줄로 돌려준다.
 * 같은 OAuth 갱신 토큰을 복사해 나누면 한쪽이 갱신할 때 다른 쪽 토큰이 무효가 된다. 링크로 한 파일을 함께 쓰면
 * Hermes 가 링크를 따라 원래 파일 자리에 저장하고, 같은 auth.lock 의 flock 으로 컨테이너끼리 갱신이 줄을 선다(2026-12-15 실측).
 * 링크는 상대 경로 codex-auth/<이름> 이다. 기본 슬롯에서는 Hermes 집 안의 폴더라 어느 브랜치의 compose 로 떠도 풀리고,
 * 다른 슬롯에서는 compose.yml 이 공용 폴더만 Hermes 집의 codex-auth 자리에 붙인다. 옛 절대 경로 링크는 새 링크로 바꾼다.
 *
 * - 기본 슬롯은 처음 한 번 자기 auth.json 을 공용 폴더로 옮긴다(복사하지 않는다). `migrate` 가 거짓이면(Hermes 를 다시 만들지
 *   않는 up) 도는 Hermes 가 공용 폴더를 아직 붙이지 않았으므로 옮기지 않고 미룬다.
 * - 다른 슬롯은 공용 폴더에 로그인이 없으면 멈춘다. 그 슬롯에서 따로 로그인하지 않고 기본 슬롯이 옮기기를 기다린다.
 * - 이미 진짜 파일이 있고 공용 폴더에도 있으면 둘 중 어느 것도 건드리지 않고 알린다.
 */
export function linkSharedCodexAuth(
  hermesHome: string,
  slotIndex: number,
  shared: string,
  migrate: boolean,
): string {
  mkdirSync(hermesHome, { recursive: true });
  const homeAuth = lstatSync(join(hermesHome, "auth.json"), {
    throwIfNoEntry: false,
  });
  const sharedHasLogin = existsSync(join(shared, "auth.json"));
  const linked = CODEX_AUTH_FILES.every(
    (name) => readLink(join(hermesHome, name)) === codexAuthLink(name),
  );
  if (linked && sharedHasLogin) return "Codex 로그인은 공용 폴더의 것을 쓴다";
  if (slotIndex !== 0 && !sharedHasLogin && !homeAuth?.isFile())
    throw new StackError(
      `공용 Codex 로그인 폴더(${shared})에 로그인이 없다. 기본 슬롯을 한 번 up 해 기본 슬롯의 로그인을 그 폴더로 옮긴 뒤 다시 돌린다`,
    );
  if (homeAuth?.isFile() && sharedHasLogin)
    return `${join(hermesHome, "auth.json")} 이 이 슬롯만의 파일이고 공용 폴더에도 로그인이 있다. 공용 로그인을 쓰려면 이 슬롯의 파일을 지우고 다시 up 한다`;
  if (homeAuth?.isFile() && slotIndex !== 0)
    return `${join(hermesHome, "auth.json")} 이 이 슬롯만의 파일이라 그대로 쓴다`;
  if (homeAuth?.isFile() && !migrate)
    return "기본 슬롯의 Codex 로그인을 공용 폴더로 옮기는 일은 Hermes 를 다시 만드는 up 때 한다";
  mkdirSync(shared, { recursive: true, mode: 0o700 });
  for (const name of CODEX_AUTH_FILES) {
    const file = join(hermesHome, name);
    const stat = lstatSync(file, { throwIfNoEntry: false });
    if (stat?.isSymbolicLink()) {
      if (readLink(file) === codexAuthLink(name)) continue;
      rmSync(file);
    } else if (stat?.isFile()) {
      if (existsSync(join(shared, name))) rmSync(file);
      else renameSync(file, join(shared, name));
    }
    symlinkSync(codexAuthLink(name), file);
  }
  return homeAuth?.isFile()
    ? "기본 슬롯의 Codex 로그인을 공용 폴더로 옮기고 링크로 바꿨다"
    : "Codex 로그인 파일을 공용 폴더로 가리키는 링크를 두었다";
}

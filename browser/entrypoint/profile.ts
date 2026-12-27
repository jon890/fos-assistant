// Chromium 을 띄우기 전에 프로필 폴더를 준비한다. 잠금, 앞 컨테이너가 남긴 Chrome 잠금, 언어 목록, 서비스의 열쇠 파일을 다룬다.

import { spawnSync } from "node:child_process";
import {
  closeSync,
  constants,
  fstatSync,
  lstatSync,
  openSync,
  readFileSync,
  readSync,
  renameSync,
  rmSync,
  unlinkSync,
  writeFileSync,
} from "node:fs";
import { join } from "node:path";
import { KOREAN_LANGUAGES } from "./constants.ts";

// Chrome은 정상 종료에서도 이 잠금을 남긴다. 잠금에는 앞 컨테이너의 호스트 이름이 적혀 있어,
// 지우지 않으면 다음 컨테이너의 Chrome이 다른 컴퓨터가 쓰는 프로필로 보고 종료 코드 21로 끝난다.
const SINGLETONS = ["SingletonLock", "SingletonSocket", "SingletonCookie"];
// 프로필을 쓰는 컨테이너가 쥐는 파일 잠금이다. bind mount는 호스트의 같은 파일이라 컨테이너 사이에서도 걸리고,
// 프로세스가 SIGKILL로 끝나도 커널이 풀어 준다.
const PROFILE_LOCK = ".container-lock";

// Control Plane 이 켜기 전에 프로필 폴더에 쓰는 열쇠 파일의 자리다.
const SERVICE_DIR = ".fos-service";
const SERVICE_KEY_FILE = "key";
// 열쇠 파일의 크기 상한이다. 열쇠는 32바이트의 base64 한 줄이라 이보다 훨씬 작다.
const SERVICE_KEY_LIMIT = 1024;

// Node 에는 flock 이 없다. 이 프로세스가 연 잠금 파일의 fd 를 자식 perl 의 fd 3 으로 넘겨 flock(2) 을 걸게 한다.
// flock 잠금은 열린 파일 설명에 붙으므로 perl 이 끝나도 이 프로세스가 fd 를 연 동안 남고, 이 프로세스가 SIGKILL 로 끝나도 커널이 푼다.
// perl 은 Debian 의 필수 패키지(perl-base)라 기반 이미지에 늘 있고, 개발 맥에도 있어 테스트가 같은 길을 탄다.
const LOCK_HELPER = [
  "perl",
  "-MFcntl=:flock",
  "-e",
  "open(my $f, '+<&=', 3) or exit 71; flock($f, LOCK_EX | LOCK_NB) or exit 75; exit 0",
];
const LOCK_BUSY_STATUS = 75;

/** 프로필 잠금을 쥐고 그 fd를 돌려준다. 다른 컨테이너가 쥐고 있으면 null 이다. fd는 끝날 때까지 연 채로 둔다. */
export function holdProfile(profile: string): number | null {
  const fd = openSync(
    join(profile, PROFILE_LOCK),
    constants.O_RDWR | constants.O_CREAT | constants.O_NOFOLLOW,
    0o600,
  );
  const result = spawnSync(LOCK_HELPER[0], LOCK_HELPER.slice(1), {
    stdio: ["ignore", "ignore", "inherit", fd],
  });
  if (result.status === 0) return fd;
  closeSync(fd);
  if (result.status === LOCK_BUSY_STATUS) return null;
  throw new Error(
    `profile lock helper failed: status=${result.status} ${result.error?.message ?? ""}`.trim(),
  );
}

/** Chromium 이 처음 프로필을 만들 때 적는 언어 목록이다. 사람이 고른 적 없는 목록이다. */
const CHROMIUM_DEFAULT_LANGUAGES = "en-US,en";
const PREVIOUS_KOREAN_LANGUAGES = "ko-KR,ko";

/**
 * 프로필 잠금을 쥔 뒤, Chromium 을 띄우기 전에 부른다. 이미 만들어진 프로필은 `--accept-lang` 대신 저장된 언어 목록을 쓰므로, 그 목록이 Chromium
 * 기본값이나 이전 이미지의 기본 목록이면 한국어 뒤에 영어를 둔다. 사람이 고른 목록, 링크, 읽지 못하는 파일은 건드리지 않는다.
 */
export function preferKorean(profile: string): void {
  const file = join(profile, "Default", "Preferences");
  try {
    if (!lstatSync(file).isFile()) return;
    const prefs = JSON.parse(readFileSync(file, "utf-8")) as {
      intl?: Record<string, unknown>;
    };
    if (typeof prefs !== "object" || prefs === null) return;
    // 버전에 따라 요청 머리의 언어를 selected_languages 나 accept_languages 에서 읽어 둘 다 맞춘다
    const keys = ["selected_languages", "accept_languages"] as const;
    const imageDefaults = [
      undefined,
      CHROMIUM_DEFAULT_LANGUAGES,
      PREVIOUS_KOREAN_LANGUAGES,
      KOREAN_LANGUAGES,
    ];
    if (
      keys.every((key) => prefs.intl?.[key] === KOREAN_LANGUAGES) ||
      keys.some((key) => !imageDefaults.includes(prefs.intl?.[key] as string))
    )
      return;
    prefs.intl = {
      ...prefs.intl,
      selected_languages: KOREAN_LANGUAGES,
      accept_languages: KOREAN_LANGUAGES,
    };
    writeFileSync(`${file}.fos-tmp`, JSON.stringify(prefs), { flag: "w" });
    renameSync(`${file}.fos-tmp`, file);
  } catch (error) {
    const code = (error as NodeJS.ErrnoException).code;
    if (code === "ENOENT") return;
    console.error(
      `language preference skipped: ${code ?? (error as Error).name}`,
    );
  }
}

/** 프로필 잠금을 쥔 뒤에만 부른다. 앞 컨테이너가 남긴 Chrome 잠금을 링크를 따라가지 않고 지운다. */
export function clearSingletons(profile: string): void {
  for (const name of SINGLETONS) {
    try {
      unlinkSync(join(profile, name));
    } catch (error) {
      const code = (error as NodeJS.ErrnoException).code;
      if (code === "ENOENT") continue;
      // 지우지 못하면 Chrome이 스스로 판단하게 둔다. 남아 있으면 종료 코드 21이다
      console.error(
        `singleton cleanup failed: ${name} ${code ?? (error as Error).name}`,
      );
    }
  }
}

/**
 * 프로필 잠금을 쥔 뒤, Chromium 을 띄우기 전에 부른다. 열쇠 파일을 링크를 따라가지 않고 읽어 지우고 그 글을 돌려준다.
 * 파일이 없거나, .fos-service 가 링크이거나, 일반 파일이 아니면 null 이다. 모양은 서비스가 확인한다.
 * 열쇠 글은 로그에 남기지 않는다.
 */
export function readServiceKey(profile: string): string | null {
  const directory = join(profile, SERVICE_DIR);
  try {
    if (!lstatSync(directory).isDirectory()) {
      console.error("browser service key skipped kind=not_directory");
      return null;
    }
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") return null;
    console.error(
      `browser service key skipped kind=${(error as NodeJS.ErrnoException).code ?? (error as Error).name}`,
    );
    return null;
  }
  const file = join(directory, SERVICE_KEY_FILE);
  let text: string | null = null;
  try {
    const fd = openSync(
      file,
      constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK,
    );
    try {
      const stat = fstatSync(fd);
      if (stat.isFile() && stat.size <= SERVICE_KEY_LIMIT) {
        const buffer = Buffer.alloc(SERVICE_KEY_LIMIT);
        const length = readSync(fd, buffer, 0, SERVICE_KEY_LIMIT, 0);
        text = buffer.subarray(0, length).toString("latin1");
      } else {
        console.error("browser service key skipped kind=not_file");
      }
    } finally {
      closeSync(fd);
    }
  } catch (error) {
    const code = (error as NodeJS.ErrnoException).code;
    if (code === "ENOENT") return null;
    console.error(
      `browser service key read failed kind=${code ?? (error as Error).name}`,
    );
  }
  // 읽었든 못 읽었든 지운다. 링크이면 링크만 지운다
  try {
    unlinkSync(file);
  } catch (error) {
    const code = (error as NodeJS.ErrnoException).code;
    if (code !== "ENOENT")
      console.error(
        `browser service key cleanup failed kind=${code ?? (error as Error).name}`,
      );
  }
  return text;
}

/** 앞 이미지의 서비스가 프로필에 쌓은 동작 기록 폴더를 지운다. 지금 서비스는 파일에 남기지 않는다. .fos-service 가 링크이면 건드리지 않고, 기록 폴더가 링크이면 링크만 지운다. */
export function removeOldLogs(profile: string): void {
  const directory = join(profile, SERVICE_DIR);
  try {
    if (!lstatSync(directory).isDirectory()) return;
    rmSync(join(directory, "log"), { recursive: true, force: true });
  } catch (error) {
    if ((error as NodeJS.ErrnoException).code === "ENOENT") return;
    console.error(
      `old browser service log cleanup failed kind=${(error as NodeJS.ErrnoException).code ?? (error as Error).name}`,
    );
  }
}

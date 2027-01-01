// 합성 검증의 세대 표시는 나중에 스택 데이터를 지워도 남는 별도 자리에만 적는다.
import { randomUUID } from "node:crypto";
import {
  closeSync,
  fsyncSync,
  fstatSync,
  linkSync,
  lstatSync,
  mkdirSync,
  openSync,
  readFileSync,
  realpathSync,
  unlinkSync,
  writeFileSync,
  constants,
} from "node:fs";
import { homedir } from "node:os";
import { dirname, isAbsolute, join, relative, resolve } from "node:path";
import {
  disposableRoot,
  disposableSlotName,
} from "../shared/disposable-namespace.ts";

export const SYNTHETIC_ADMIN_EMAIL = "regress@quality.invalid";

/** CLAIMED 는 이름만 예약한 상태다. 실제 스택이나 모델 시작을 허용했다는 뜻이 아니다. */
export type DisposableClaim = Readonly<{
  version: 1;
  generation: string;
  slot: string;
  ownerWorktree: string;
  state: "CLAIMED";
  adminEmail: typeof SYNTHETIC_ADMIN_EMAIL;
}>;

export type DisposableClaimView = DisposableClaim & { dataRoot: string };

function requireOwnedDirectory(path: string, privateOnly: boolean): void {
  const stat = lstatSync(path);
  if (
    !stat.isDirectory() ||
    (stat.mode & (privateOnly ? 0o077 : 0o022)) !== 0 ||
    stat.uid !== process.getuid?.()
  )
    throw new Error("합성 검증 기록의 상위 경로를 신뢰할 수 없다");
}

/** 홈의 이름을 바꿀 수 있는 상위 폴더도 보호 경계다. 시스템의 sticky 임시 폴더만 예외다. */
function requireTrustedAncestors(anchor: string): void {
  for (let path = dirname(anchor); ; path = dirname(path)) {
    const stat = lstatSync(path);
    const owned = stat.uid === 0 || stat.uid === process.getuid?.();
    const stickySystem = stat.uid === 0 && (stat.mode & 0o1000) !== 0;
    if (
      !stat.isDirectory() ||
      !owned ||
      ((stat.mode & 0o022) !== 0 && !stickySystem)
    )
      throw new Error("합성 검증 홈의 상위 폴더를 신뢰할 수 없다");
    if (path === dirname(path)) break;
  }
}

function syncDirectory(path: string): void {
  const fd = openSync(
    path,
    constants.O_RDONLY | constants.O_DIRECTORY | constants.O_NOFOLLOW,
  );
  try {
    fsyncSync(fd);
  } finally {
    closeSync(fd);
  }
}

/** 소유표는 스택 데이터 자리와 별개다. 이름이 충돌하면 이전 기록을 남겨 새 세대를 거절한다. */
export class DisposableClaims {
  private readonly root: string;
  private readonly anchor: string;

  constructor(root = disposableRoot(), anchor = homedir()) {
    this.root = resolve(root);
    this.anchor = resolve(anchor);
    const nested = relative(this.anchor, this.root);
    if (
      !nested ||
      isAbsolute(nested) ||
      nested === ".." ||
      nested.startsWith("../")
    )
      throw new Error("합성 검증 기록은 신뢰하는 홈 아래에 있어야 한다");
  }

  private directory(): string {
    return join(this.root, "claims");
  }

  private file(generation: string): string {
    return join(this.directory(), disposableSlotName(generation) + ".json");
  }

  private view(claim: DisposableClaim): DisposableClaimView {
    return { ...claim, dataRoot: join(this.root, "data", claim.slot) };
  }

  /** 홈부터 모든 폴더를 확인한다. 링크나 다른 사용자가 바꿀 수 있는 폴더를 따라가 만들지 않는다. */
  private verifyDirectory(create: boolean): void {
    if (realpathSync(this.anchor) !== this.anchor)
      throw new Error("합성 검증 홈 경로에 링크가 있다");
    requireTrustedAncestors(this.anchor);
    requireOwnedDirectory(this.anchor, false);
    const chain = [this.anchor];
    let current = this.anchor;
    for (const part of relative(this.anchor, this.directory()).split("/")) {
      current = join(current, part);
      if (create) {
        try {
          mkdirSync(current, { mode: 0o700 });
        } catch (error) {
          if ((error as NodeJS.ErrnoException).code !== "EEXIST") throw error;
        }
      }
      requireOwnedDirectory(
        current,
        current === this.root || current === this.directory(),
      );
      chain.push(current);
    }
    // 먼저 만든 다른 프로세스가 아직 부모 항목을 저장하지 않았어도 응답 전에 전부 저장한다.
    if (create) for (const path of chain.reverse()) syncDirectory(path);
  }

  /** 읽기에는 디렉터리 생성이나 Docker 조회 같은 부수 효과가 없다. */
  inspect(generation: string): DisposableClaimView {
    const file = this.file(generation);
    this.verifyDirectory(false);
    const fd = openSync(file, constants.O_RDONLY | constants.O_NOFOLLOW);
    try {
      const stat = fstatSync(fd);
      if (
        !stat.isFile() ||
        (stat.mode & 0o077) !== 0 ||
        stat.uid !== process.getuid?.() ||
        stat.size > 4096
      )
        throw new Error("합성 검증 소유표의 모양을 확인할 수 없다");
      const claim = JSON.parse(
        readFileSync(fd, "utf8"),
      ) as Partial<DisposableClaim> | null;
      if (
        !claim ||
        claim.version !== 1 ||
        claim.generation !== generation ||
        claim.slot !== disposableSlotName(generation) ||
        claim.state !== "CLAIMED" ||
        typeof claim.ownerWorktree !== "string" ||
        !isAbsolute(claim.ownerWorktree) ||
        resolve(claim.ownerWorktree) !== claim.ownerWorktree ||
        claim.adminEmail !== SYNTHETIC_ADMIN_EMAIL
      )
        throw new Error("합성 검증 세대의 정확한 소유표가 아니다");
      return this.view(claim as DisposableClaim);
    } finally {
      closeSync(fd);
    }
  }

  /** 먼저 디스크에 완성한 기록을 이름 하나에 배타적으로 연결한다. 두 요청이 같은 이름을 차지할 수 없다. */
  claim(generation: string, worktree: string): DisposableClaimView {
    const slot = disposableSlotName(generation);
    const ownerWorktree = realpathSync(worktree);
    this.verifyDirectory(true);
    const claim: DisposableClaim = {
      version: 1,
      generation,
      slot,
      ownerWorktree,
      state: "CLAIMED",
      adminEmail: SYNTHETIC_ADMIN_EMAIL,
    };
    const temp = join(this.directory(), "." + randomUUID() + ".tmp");
    const fd = openSync(
      temp,
      constants.O_WRONLY | constants.O_CREAT | constants.O_EXCL,
      0o600,
    );
    try {
      try {
        writeFileSync(fd, JSON.stringify(claim) + "\n");
        fsyncSync(fd);
      } finally {
        closeSync(fd);
      }
      try {
        linkSync(temp, this.file(generation));
      } catch (error) {
        if ((error as NodeJS.ErrnoException).code !== "EEXIST") throw error;
      }
      syncDirectory(this.directory());
      const found = this.inspect(generation);
      if (found.ownerWorktree !== ownerWorktree)
        throw new Error("다른 워크트리가 예약한 합성 검증 세대다");
      return found;
    } finally {
      unlinkSync(temp);
    }
  }
}

import { unavailable } from "./errors.ts";
import { hideConnectionSecrets } from "./hide-secrets.ts";

type Secrets = { username: string; password: string };

/** 가리면 글자가 바뀌는 ref 는 버리고 다음 접두를 쓴다. 아이디가 접두에 섞여도 ref 에 남지 않는다. */
const PREFIXES = ["f", "m", "q", "z", "x"] as const;

/**
 * 메일함 이름에 연결 값이 있으면 보이는 이름만 가리고, 다시 열 때는 ref 를 쓴다.
 * ref 는 이 프로세스 안에서만 원래 이름으로 바뀐다. 가려지지 않은 이름은 ref 가 이름과 같다.
 */
export class FolderRefs {
  private readonly byOriginal = new Map<string, string>();
  private readonly opaque = new Map<string, string>();
  private readonly displayOwners = new Map<string, Set<string>>();
  private readonly taken = new Set<string>();
  private cursor = 0;

  entries(names: readonly string[], secrets: Secrets) {
    const ordered = [...names].sort((left, right) => {
      const leftSafe = this.hide(left, secrets) === left ? 0 : 1;
      const rightSafe = this.hide(right, secrets) === right ? 0 : 1;
      return leftSafe - rightSafe;
    });
    for (const name of ordered) this.claim(name, secrets);
    return names.map((name) => ({
      ref: this.byOriginal.get(name)!,
      name,
    }));
  }

  /** 도구가 받은 folder 를 IMAP 이름과, 응답에 그대로 넣어도 되는 ref 로 바꾼다. */
  resolve(argument: string, secrets: Secrets) {
    const opened = this.opaque.get(argument);
    if (opened !== undefined) return { imapName: opened, ref: argument };

    const owners = this.displayOwners.get(argument);
    if (owners?.size === 1) {
      const imapName = [...owners][0]!;
      const ref = this.byOriginal.get(imapName);
      if (ref !== undefined) return { imapName, ref };
    }

    const known = this.byOriginal.get(argument);
    if (known !== undefined) return { imapName: argument, ref: known };

    if (this.hide(argument, secrets) === argument)
      return { imapName: argument, ref: argument };

    const ref = this.allocate(secrets);
    this.bind(argument, ref);
    return { imapName: argument, ref };
  }

  private claim(original: string, secrets: Secrets) {
    if (!this.byOriginal.has(original)) {
      const visible = this.hide(original, secrets);
      const ref =
        visible === original && !this.taken.has(original)
          ? original
          : this.allocate(secrets);
      this.bind(original, ref);
    }
    const visible = this.hide(original, secrets);
    const owners = this.displayOwners.get(visible) ?? new Set<string>();
    owners.add(original);
    this.displayOwners.set(visible, owners);
  }

  private bind(original: string, ref: string) {
    this.byOriginal.set(original, ref);
    this.taken.add(ref);
    if (ref !== original) this.opaque.set(ref, original);
  }

  private allocate(secrets: Secrets) {
    const limit = PREFIXES.length * 100_000;
    for (let step = 0; step < limit; step += 1) {
      const prefix = PREFIXES[this.cursor % PREFIXES.length]!;
      const number = Math.floor(this.cursor / PREFIXES.length) + 1;
      this.cursor += 1;
      const ref = `${prefix}${number}`;
      if (this.taken.has(ref) || this.byOriginal.has(ref)) continue;
      if (this.hide(ref, secrets) !== ref) continue;
      return ref;
    }
    throw unavailable("folder", "ref");
  }

  private hide(value: string, secrets: Secrets) {
    return hideConnectionSecrets(value, secrets);
  }
}

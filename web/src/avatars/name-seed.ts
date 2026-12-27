import { PRIMARY_AGENT_NAME } from "@/lib/agent";

/**
 * 이름마다 다른 모습을 그리는 팩이 이름에서 모습을 고르는 공용 도구다
 * (docs/features/chat/assistant-avatars/design.md 의 「이름마다 다른 모습」).
 */

/** 그림을 정하는 이름이다. 이름을 짓기 전에는 자리마다 값이 비었거나 기본 이름이라, 모두 기본 이름 하나로 모은다. */
export function avatarSeed(name: string | null | undefined): string {
  return name?.trim().normalize("NFC") || PRIMARY_AGENT_NAME;
}

/** 처음 값에서 0 이상 1 미만의 수를 차례로 만든다. 같은 값이면 서버와 브라우저에서 늘 같은 순서로 나온다. */
export function randomFrom(start: number): () => number {
  let state = start;
  return () => {
    state = (state + 0x6d2b79f5) | 0;
    let mixed = Math.imul(state ^ (state >>> 15), 1 | state);
    mixed = (mixed + Math.imul(mixed ^ (mixed >>> 7), 61 | mixed)) ^ mixed;
    return ((mixed ^ (mixed >>> 14)) >>> 0) / 4294967296;
  };
}

/** 한 화면에 보이는 이름과 상태를 넉넉히 담는 수다. 넘으면 비우고 다시 만든다. */
const REMEMBERED = 300;

/** 같은 이름과 상태의 그림을 한 번만 만든다. 채팅에 같은 비서가 수십 번 보여도 다시 셈하지 않는다. */
export function remember<Key extends string, Value>(
  make: (key: Key, seed: string) => Value,
): (key: Key, seed: string) => Value {
  const made = new Map<string, Value>();
  return (key, seed) => {
    const id = `${key}/${seed}`;
    const found = made.get(id);
    if (found !== undefined) return found;
    if (made.size >= REMEMBERED) made.clear();
    const value = make(key, seed);
    made.set(id, value);
    return value;
  };
}

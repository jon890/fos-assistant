// 자료 JSON 의 모양을 읽는다. 모르는 칸과 틀린 값을 경로와 함께 모아, 한 번에 모두 알린다.

/** 값을 읽어 돌려주거나 문제를 `problems` 에 더한다. */
export type Shape<T> = (value: unknown, at: string, problems: string[]) => T;
export type Of<S> = S extends Shape<infer T> ? T : never;

function check<T>(ok: (value: unknown) => boolean, expected: string): Shape<T> {
  return (value, at, problems) => {
    if (!ok(value)) problems.push(`${at}: ${expected}`);
    return value as T;
  };
}

const whole = (value: unknown, least: number) =>
  Number.isSafeInteger(value) && (value as number) >= least;

export const text = check<string>(
  (value) => typeof value === "string" && value.trim() !== "",
  "빈칸이 아닌 글이어야 한다",
);
/** 자료끼리 가리키는 이름이다. */
export const id = check<string>(
  (value) =>
    typeof value === "string" && /^[a-z0-9]+(-[a-z0-9]+)*$/.test(value),
  "영어 소문자, 숫자, 붙임표로 된 이름이어야 한다",
);
export const won = check<number>(
  (value) => whole(value, 0),
  "0 이상의 원 단위 정수여야 한다",
);
export const signedWon = check<number>(
  (value) => Number.isSafeInteger(value) && value !== 0,
  "0 이 아닌 원 단위 정수여야 한다",
);
export const count = check<number>(
  (value) => whole(value, 0),
  "0 이상의 정수여야 한다",
);
export const positive = check<number>(
  (value) => whole(value, 1),
  "1 이상의 정수여야 한다",
);
export const flag = check<boolean>(
  (value) => typeof value === "boolean",
  "true 나 false 여야 한다",
);
/** 상영 시각이다. 새벽 회차는 영화관처럼 앞날의 25:30 으로 적는다. */
export const clock = check<string>(
  (value) => typeof value === "string" && /^[0-2]\d:[0-5]\d$/.test(value),
  "14:30 이나 25:30 같은 시각이어야 한다",
);
/** 좌석도의 한 줄이다. 좌석은 o, 특별석은 s, 통로는 빈칸이다. */
export const seatRow = check<string>(
  (value) => typeof value === "string" && /^[os]+( [os]+)*$/.test(value),
  "좌석 o 와 특별석 s 를 통로인 빈칸으로 나눈 글이어야 한다",
);

export function oneOf<const T extends string>(...values: T[]): Shape<T> {
  return check<T>(
    (value) => values.includes(value as T),
    `${values.join(", ")} 가운데 하나여야 한다`,
  );
}

export function list<T>(item: Shape<T>, least = 0): Shape<T[]> {
  return (value, at, problems) => {
    if (!Array.isArray(value) || value.length < least) {
      problems.push(`${at}: ${least}개 이상의 목록이어야 한다`);
      return [];
    }
    return value.map((one, index) => item(one, `${at}[${index}]`, problems));
  };
}

type Fields = Record<string, Shape<unknown>>;
type Values<F extends Fields> = { [K in keyof F]: Of<F[K]> };

/** 정한 칸만 받는다. 모르는 칸은 오타이거나 엔진이 못 하는 일이므로 거절한다. */
export function record<
  R extends Fields,
  O extends Fields = Record<never, never>,
>(required: R, optional = {} as O): Shape<Values<R> & Partial<Values<O>>> {
  return (value, at, problems) => {
    if (typeof value !== "object" || value === null || Array.isArray(value)) {
      problems.push(`${at}: 칸을 가진 객체여야 한다`);
      return {} as Values<R> & Partial<Values<O>>;
    }
    const source = value as Record<string, unknown>;
    for (const key of Object.keys(source))
      if (!Object.hasOwn(required, key) && !Object.hasOwn(optional, key))
        problems.push(`${at}.${key}: 모르는 칸이다`);
    const read: Record<string, unknown> = {};
    for (const [key, shape] of Object.entries(required))
      if (Object.hasOwn(source, key))
        read[key] = shape(source[key], `${at}.${key}`, problems);
      else problems.push(`${at}.${key}: 있어야 한다`);
    for (const [key, shape] of Object.entries(optional))
      if (Object.hasOwn(source, key))
        read[key] = shape(source[key], `${at}.${key}`, problems);
    return read as Values<R> & Partial<Values<O>>;
  };
}

/** `key` 의 값이 고르는 모양으로 읽는다. */
export function variant<V extends Record<string, Shape<unknown>>>(
  key: string,
  shapes: V,
): Shape<Of<V[keyof V]>> {
  return (value, at, problems) => {
    const kind = (value as Record<string, unknown> | null)?.[key];
    if (typeof kind !== "string" || !Object.hasOwn(shapes, kind)) {
      problems.push(
        `${at}.${key}: ${Object.keys(shapes).join(", ")} 가운데 하나여야 한다`,
      );
      return value as Of<V[keyof V]>;
    }
    return shapes[kind]!(value, at, problems) as Of<V[keyof V]>;
  };
}

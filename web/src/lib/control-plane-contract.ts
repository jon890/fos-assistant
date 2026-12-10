import type { paths } from "@/lib/contracts/generated/control-plane";

export type ContractPath = keyof paths;

type HttpMethod =
  | "get"
  | "put"
  | "post"
  | "delete"
  | "patch"
  | "head"
  | "options"
  | "trace";
export type ContractMethod<Path extends ContractPath> = {
  [Method in HttpMethod]: paths[Path][Method] extends undefined
    ? never
    : Method;
}[HttpMethod];

type ContractParams<Operation> = Operation extends {
  parameters: { path: infer Params };
}
  ? {
      params: {
        [Key in keyof Params]: Params[Key] extends number
          ? string | number
          : Params[Key];
      };
    }
  : { params?: never };

type ResponseBody<Response> = Response extends {
  content: { "application/json": infer Body };
}
  ? Body
  : Response extends { content?: never }
    ? null
    : never;

export type ContractData<
  Path extends ContractPath,
  Method extends ContractMethod<Path>,
> = SuccessData<paths[Path][Method]>;

type SuccessData<Operation> = Operation extends { responses: infer Responses }
  ? {
      [Status in keyof Responses]: Status extends string | number
        ? `${Status}` extends `2${number}` | "2XX"
          ? ResponseBody<Responses[Status]>
          : never
        : never;
    }[keyof Responses]
  : never;

type QueryValue = string | number | boolean;
type ContractOptions = {
  params?: Record<string, string | number>;
  query?: Record<string, QueryValue | readonly QueryValue[] | undefined>;
  body?: unknown;
  /** 계약이 머리글 매개변수로 적은 값이다. 인증과 본문 종류는 호출 함수 값이 이긴다 */
  headers?: Record<string, string>;
};

export type ContractArgs<
  Path extends ContractPath,
  Method extends ContractMethod<Path>,
> = paths[Path][Method] extends { parameters: { path: object } }
  ? [options: ContractOptions & ContractParams<paths[Path][Method]>]
  : [options?: ContractOptions & ContractParams<paths[Path][Method]>];

export function contractPath(
  template: ContractPath,
  options: ContractOptions | undefined,
): string {
  const path = template.replace(/\{([^}]+)\}/g, (_, name: string) => {
    const value = options?.params?.[name];
    if (value === undefined) throw new Error(`경로 변수 ${name}가 필요하다.`);
    return encodeURIComponent(String(value));
  });
  const query = new URLSearchParams();
  for (const [name, value] of Object.entries(options?.query ?? {})) {
    if (value === undefined) continue;
    for (const item of Array.isArray(value) ? value : [value]) {
      query.append(name, String(item));
    }
  }
  return query.size > 0 ? `${path}?${query}` : path;
}

/** 계약 호출의 메서드, 본문, 머리글이다. 인증과 본문 종류 머리글은 Control Plane 호출 함수가 정한다 */
export function contractInit(
  method: string,
  options: ContractOptions | undefined,
) {
  return {
    method: method.toUpperCase(),
    body: options?.body,
    headers: options?.headers,
  };
}

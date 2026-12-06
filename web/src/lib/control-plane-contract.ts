import type { paths } from "@/lib/contracts/generated/control-plane";

export type ContractPath = keyof paths;

type HttpMethod =
  "get" | "put" | "post" | "delete" | "patch" | "head" | "options" | "trace";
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
};

export type ContractArgs<
  Path extends ContractPath,
  Method extends ContractMethod<Path>,
> = paths[Path][Method] extends { parameters: { path: object } }
  ? [options: ContractOptions & ContractParams<paths[Path][Method]>]
  : [options?: ContractOptions & ContractParams<paths[Path][Method]>];

/**
 * 플러그인 연결 영역의 서버 라우트가 좁혀 읽는 화면 타입이 계약의 칸을 모두 받는지 타입 검사가 본다.
 * 계약 칸의 이름이 바뀌거나 칸이 늘면 타입 검사가 실패한다. 런타임 값은 없다.
 */
import type { components } from "@/lib/contracts/generated/control-plane";
import type { ContractFieldsCovered } from "@/lib/contract-fields";
import type {
  AutoSpecialist,
  BoundAgent,
  ConnectorConnection,
  ConnectorField,
  ConnectorOption,
  ConnectorSummary,
  ConnectorTool,
  StartUseCase,
} from "@/lib/connection";
import type { OAuthCompletion, OAuthOutcome } from "@/lib/connection-oauth";
import type { ConnectorChange } from "@/lib/connection-release";

type S = components["schemas"];

/**
 * 연결 라우트(`connection-route.ts`)가 플러그인 목록과 연결 응답을 옮겨 만드는 화면 타입이다.
 * 시작 사례의 `id` 는 화면이 쓰지 않아 옮기지 않는다.
 */
export const CONNECTION_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["ConnectorView"], ConnectorSummary>,
  ContractFieldsCovered<S["ConnectorFieldView"], ConnectorField>,
  ContractFieldsCovered<S["ConnectorToolView"], ConnectorTool>,
  ContractFieldsCovered<S["BoundAgentView"], BoundAgent>,
  ContractFieldsCovered<S["ConnectorChange"], ConnectorChange>,
  ContractFieldsCovered<Omit<S["StartUseCaseView"], "id">, StartUseCase>,
  ContractFieldsCovered<S["ConnectionView"], ConnectorConnection>,
  ContractFieldsCovered<S["OptionView"], ConnectorOption>,
] = [{}, {}, {}, {}, {}, {}, {}, {}];

type SameValues<A, B> = [A] extends [B]
  ? [B] extends [A]
    ? true
    : false
  : false;

/** 단추 연결 화면 타입이 계약의 칸을 모두 받는지, 결과 종류 목록이 계약 값과 같은지 타입 검사가 본다 */
export const OAUTH_CONTRACT_FIELDS: [
  ContractFieldsCovered<S["AutoSpecialistView"], AutoSpecialist>,
  ContractFieldsCovered<S["CompletionView"], OAuthCompletion>,
  ContractFieldsCovered<S["StartView"], { authorizeUrl: string }>,
  SameValues<S["CompletionView"]["outcome"], OAuthOutcome>,
] = [{}, {}, {}, true];

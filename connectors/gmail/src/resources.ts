/**
 * Gmail 이 돌려주는 JSON 의 모양이다.
 * 요청 함수는 응답이 JSON 객체인지만 확인한다. 그래서 모든 칸은 없을 수 있고 값은 `unknown` 이라 읽는 쪽이 좁힌다.
 * 목록과 하위 객체의 모양은 Gmail API 문서를 따른 것이고 실행 중에 확인하지 않는다.
 */
export interface HeaderResource {
  name?: unknown;
  value?: unknown;
}

/** 메일 본문의 조각이다. `multipart/*` 조각은 `parts` 에 하위 조각을 갖는다. */
export interface PartResource {
  mimeType?: unknown;
  filename?: unknown;
  headers?: (HeaderResource | null)[] | null;
  body?: { data?: unknown; attachmentId?: unknown; size?: unknown } | null;
  parts?: (PartResource | null)[] | null;
}

export interface MessageResource {
  id?: unknown;
  threadId?: unknown;
  labelIds?: unknown;
  snippet?: unknown;
  /** Gmail 이 메일을 받은 시각이다. 밀리초 epoch 를 글로 준다. */
  internalDate?: unknown;
  payload?: PartResource | null;
}

export interface LabelResource {
  id?: unknown;
  name?: unknown;
  type?: unknown;
}

/** 번호와 이름이 글인 것을 확인한 라벨이다. */
export interface Label extends LabelResource {
  id: string;
  name: string;
}

interface TokenResponse {
  access_token?: unknown;
  error?: unknown;
}

interface ProfileResponse {
  emailAddress?: unknown;
  messagesTotal?: unknown;
  threadsTotal?: unknown;
}

/** 메일 목록과 스레드다. 목록의 항목은 번호만 있고 스레드의 항목은 메일 전체다. */
interface MessagesResponse {
  messages?: (MessageResource | null)[] | null;
  nextPageToken?: unknown;
}

interface LabelsResponse {
  labels?: (LabelResource | null)[] | null;
}

interface DraftResponse {
  message?: MessageResource | null;
}

interface FiltersResponse {
  filter?: unknown;
}

/** 따로 받은 본문 조각이다. */
export interface AttachmentResponse {
  data?: unknown;
}

/** 요청 함수 하나가 모든 주소를 맡으므로 주소마다의 칸을 함께 갖는다. */
export interface GmailResponse
  extends
    MessageResource,
    TokenResponse,
    ProfileResponse,
    MessagesResponse,
    LabelsResponse,
    DraftResponse,
    FiltersResponse,
    AttachmentResponse {}

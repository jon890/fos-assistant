/**
 * Google Calendar 가 돌려주는 JSON 에서 읽는 칸이다.
 * 요청 함수는 응답이 JSON 객체인지만 확인하므로 모든 칸이 없을 수 있고, 읽는 쪽이 값을 좁힌다.
 */
export interface TimeResource {
  date?: unknown;
  dateTime?: unknown;
}

export interface AttendeeResource {
  email?: unknown;
  displayName?: unknown;
  self?: unknown;
  resource?: unknown;
  responseStatus?: unknown;
}

export interface EventResource {
  id?: unknown;
  etag?: unknown;
  status?: unknown;
  summary?: unknown;
  description?: unknown;
  location?: unknown;
  htmlLink?: unknown;
  start?: TimeResource | null;
  end?: TimeResource | null;
  recurrence?: unknown;
  recurringEventId?: unknown;
  visibility?: unknown;
  transparency?: unknown;
  eventType?: unknown;
  attendees?: (AttendeeResource | null)[] | null;
  attendeesOmitted?: unknown;
  organizer?: { self?: unknown } | null;
}

export interface CalendarResource {
  id?: unknown;
  summary?: unknown;
  summaryOverride?: unknown;
  accessRole?: unknown;
  primary?: unknown;
}

interface ErrorResource {
  errors?: ({ reason?: unknown } | null)[];
  details?: ({ reason?: unknown } | null)[];
}

/** 요청 함수 하나가 모든 주소를 맡으므로 주소마다의 칸을 함께 갖는다. 토큰 주소의 `error` 는 글이다. */
export interface GoogleResponse extends EventResource {
  access_token?: unknown;
  error?: ErrorResource | string | null;
  items?: unknown;
  nextPageToken?: unknown;
}

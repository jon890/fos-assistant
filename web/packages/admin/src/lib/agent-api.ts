const JSON_HEADERS = { "Content-Type": "application/json" };

export function fetchAdminAgents(): Promise<Response> {
  return fetch("/api/admin/agents");
}

export function createAdminAgent(
  input: Record<string, unknown>,
): Promise<Response> {
  return fetch("/api/admin/agents", {
    method: "POST",
    headers: JSON_HEADERS,
    body: JSON.stringify(input),
  });
}

export function updateAdminAgent(
  code: string,
  input: Record<string, unknown>,
): Promise<Response> {
  return fetch(`/api/admin/agents/${code}`, {
    method: "PATCH",
    headers: JSON_HEADERS,
    body: JSON.stringify(input),
  });
}

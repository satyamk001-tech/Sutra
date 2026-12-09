import {
  ExecutionEventResponse,
  WorkflowResponse,
  WorkflowRunResponse,
} from '../types/sutra';

async function requestJson<T>(url: string, init?: RequestInit): Promise<T> {
  const response = await fetch(url, {
    ...init,
    headers: {
      'Content-Type': 'application/json',
      ...(init?.headers ?? {}),
    },
  });

  if (!response.ok) {
    const bodyText = await response.text();
    let detail = `HTTP ${response.status}`;
    try {
      const parsed = JSON.parse(bodyText) as { detail?: string; title?: string };
      detail = parsed.detail ?? parsed.title ?? detail;
    } catch {
      if (bodyText) {
        detail = bodyText;
      }
    }
    throw new Error(detail);
  }

  return (await response.json()) as T;
}

export const sutraApiClient = {
  listWorkflows: () => requestJson<WorkflowResponse[]>('/api/workflows?limit=25'),

  listRuns: () => requestJson<WorkflowRunResponse[]>('/api/runs?limit=25'),

  getWorkflow: (workflowId: string) =>
    requestJson<WorkflowResponse>(`/api/workflows/${workflowId}`),

  getRun: (runId: string) =>
    requestJson<WorkflowRunResponse>(`/api/runs/${runId}`),

  listRunEvents: (runId: string) =>
    requestJson<ExecutionEventResponse[]>(`/api/runs/${runId}/events`),

  startRun: (workflowId: string, inputPayload: Record<string, unknown>, idempotencyKey?: string) =>
    requestJson<WorkflowRunResponse>(`/api/workflows/${workflowId}/runs`, {
      method: 'POST',
      headers: idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : undefined,
      body: JSON.stringify({ triggerType: 'UI', inputPayload }),
    }),

  retryTask: (taskId: string) =>
    requestJson(`/api/tasks/${taskId}/retry`, { method: 'POST' }),

  cancelRun: (runId: string) =>
    requestJson<WorkflowRunResponse>(`/api/runs/${runId}/cancel`, { method: 'POST' }),
};

import {
  CreateSchedulePayload,
  ExecutionEventResponse,
  OutboxRelayResponse,
  OutboxStatsResponse,
  RunStatus,
  ScheduleResponse,
  WorkflowResponse,
  WorkflowRunResponse,
  WorkerResponse,
} from '../types/sutra';

async function requestJson<T>(url: string, init?: RequestInit): Promise<T> {
  const credential = typeof window !== 'undefined' ? window.localStorage.getItem('sutra_api_key') : null;
  const tenantId = typeof window !== 'undefined' ? window.localStorage.getItem('sutra_tenant_id') : null;
  const authHeaders: Record<string, string> = {};
  if (credential) {
    const trimmed = credential.trim();
    if (trimmed.startsWith('Bearer ')) {
      authHeaders.Authorization = trimmed;
    } else if (trimmed.split('.').length === 3) {
      authHeaders.Authorization = `Bearer ${trimmed}`;
    } else {
      authHeaders['X-Sutra-Api-Key'] = trimmed;
    }
  }
  const response = await fetch(url, {
    ...init,
    headers: {
      'Content-Type': 'application/json',
      ...authHeaders,
      ...(tenantId ? { 'X-Sutra-Tenant-Id': tenantId } : {}),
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

  listRuns: (status?: RunStatus | 'ALL', workflowId?: string) => {
    const params = new URLSearchParams({ limit: '25' });
    if (status && status !== 'ALL') {
      params.set('status', status);
    }
    if (workflowId) {
      params.set('workflowId', workflowId);
    }
    return requestJson<WorkflowRunResponse[]>(`/api/runs?${params.toString()}`);
  },

  listWorkers: () => requestJson<WorkerResponse[]>('/api/workers?limit=25'),

  listSchedules: () => requestJson<ScheduleResponse[]>('/api/schedules?limit=25'),

  createSchedule: (workflowId: string, payload: CreateSchedulePayload) =>
    requestJson<ScheduleResponse>(`/api/workflows/${workflowId}/schedules`, {
      method: 'POST',
      body: JSON.stringify(payload),
    }),

  pauseSchedule: (scheduleId: string) =>
    requestJson<ScheduleResponse>(`/api/schedules/${scheduleId}/pause`, { method: 'POST' }),

  resumeSchedule: (scheduleId: string) =>
    requestJson<ScheduleResponse>(`/api/schedules/${scheduleId}/resume`, { method: 'POST' }),

  registerWorkflow: (definition: unknown) =>
    requestJson<WorkflowResponse>('/api/workflows', {
      method: 'POST',
      body: JSON.stringify(definition),
    }),

  registerOrderWorkflowTemplate: () =>
    requestJson<WorkflowResponse>('/api/workflows', {
      method: 'POST',
      body: JSON.stringify({
        name: 'order-workflow',
        description: 'Order payment, parallel inventory & fraud screening, shipment, and confirmation',
        steps: [
          {
            stepKey: 'validate-payment',
            name: 'Validate Payment',
            taskType: 'payment.validate',
            defaultConfig: { gateway: 'stripe', currency: 'USD' },
          },
          {
            stepKey: 'reserve-inventory',
            name: 'Reserve Inventory',
            taskType: 'inventory.reserve',
            defaultConfig: { warehouse: 'us-east-1' },
          },
          {
            stepKey: 'fraud-check',
            name: 'Fraud Screening',
            taskType: 'fraud.check',
            defaultConfig: { model: 'risk-v4' },
          },
          {
            stepKey: 'arrange-shipment',
            name: 'Arrange Shipment',
            taskType: 'shipping.arrange',
            defaultConfig: { carrier: 'priority-air' },
          },
          {
            stepKey: 'send-confirmation',
            name: 'Send Confirmation',
            taskType: 'notification.send',
            defaultConfig: { channel: 'email+webhook' },
          },
        ],
        edges: [
          { fromStepKey: 'validate-payment', toStepKey: 'reserve-inventory' },
          { fromStepKey: 'validate-payment', toStepKey: 'fraud-check' },
          { fromStepKey: 'reserve-inventory', toStepKey: 'arrange-shipment' },
          { fromStepKey: 'fraud-check', toStepKey: 'arrange-shipment' },
          { fromStepKey: 'arrange-shipment', toStepKey: 'send-confirmation' },
        ],
      }),
    }),

  getWorkflow: (workflowId: string) =>
    requestJson<WorkflowResponse>(`/api/workflows/${workflowId}`),

  archiveWorkflow: (workflowId: string) =>
    requestJson<WorkflowResponse>(`/api/workflows/${workflowId}/archive`, { method: 'POST' }),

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

  compensateRun: (runId: string) =>
    requestJson<WorkflowRunResponse>(`/api/runs/${runId}/compensate`, { method: 'POST' }),

  getOutboxStats: () => requestJson<OutboxStatsResponse>('/api/outbox/stats'),

  relayOutbox: (batchSize = 50) =>
    requestJson<OutboxRelayResponse>(`/api/outbox/relay?batchSize=${batchSize}`, {
      method: 'POST',
    }),

  login: (username: string, password: string) =>
    requestJson<{
      tokenType: string;
      accessToken: string;
      expiresInSeconds: number;
      refreshToken: string;
      username: string;
      role: string;
      tenantId: string;
    }>('/api/v1/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    }),
};

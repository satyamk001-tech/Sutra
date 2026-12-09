export type WorkflowStatus = 'ACTIVE' | 'ARCHIVED';

export type RunStatus =
  | 'CREATED'
  | 'RUNNING'
  | 'CANCELLING'
  | 'CANCELLED'
  | 'COMPLETED'
  | 'FAILED';

export type TaskStatus =
  | 'PENDING'
  | 'READY'
  | 'RUNNING'
  | 'RETRY_SCHEDULED'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'UPSTREAM_FAILED'
  | 'CANCELLED';

export type BackoffStrategy = 'FIXED' | 'EXPONENTIAL';

export interface RetryPolicy {
  maxAttempts: number;
  backoffStrategy: BackoffStrategy;
  backoffSeconds: number;
  backoffMultiplier: number;
  timeoutSeconds: number;
}

export interface WorkflowStepDto {
  id: string;
  stepKey: string;
  name: string;
  taskType: string;
  defaultConfig: Record<string, unknown>;
  retryPolicy: RetryPolicy;
  createdAt: string;
  compensationTaskType?: string | null;
}

export interface WorkflowEdgeDto {
  id: string;
  fromStepId: string;
  fromStepKey: string;
  toStepId: string;
  toStepKey: string;
  createdAt: string;
}

export interface WorkflowResponse {
  id: string;
  name: string;
  version: number;
  description: string | null;
  status: WorkflowStatus;
  createdAt: string;
  updatedAt: string;
  steps: WorkflowStepDto[];
  edges: WorkflowEdgeDto[];
}

export type AttemptStatus = 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'TIMED_OUT' | 'CANCELLED';

export interface TaskAttemptDto {
  id: string;
  attemptNumber: number;
  fencingToken: number;
  workerId: string | null;
  status: AttemptStatus;
  startedAt: string;
  finishedAt: string | null;
  durationMs: number | null;
  errorMessage: string | null;
}

export interface TaskSummaryResponse {
  id: string;
  runId: string;
  stepId: string;
  stepKey: string;
  taskType: string;
  status: TaskStatus;
  inputPayload: Record<string, unknown>;
  outputPayload: Record<string, unknown> | null;
  attemptCount: number;
  retryPolicy: RetryPolicy;
  remainingDependencies: number;
  fencingToken: number;
  claimedByWorkerId: string | null;
  leaseExpiresAt: string | null;
  lastHeartbeatAt: string | null;
  nextAttemptAt: string | null;
  lastError: string | null;
  createdAt: string;
  startedAt: string | null;
  finishedAt: string | null;
  updatedAt: string;
  attempts?: TaskAttemptDto[];
}

export interface WorkflowRunResponse {
  id: string;
  workflowId: string;
  status: RunStatus;
  triggerType: string;
  idempotencyKey: string | null;
  inputPayload: Record<string, unknown>;
  outputPayload: Record<string, unknown> | null;
  failureReason: string | null;
  version: number;
  createdAt: string;
  startedAt: string | null;
  completedAt: string | null;
  cancelledAt: string | null;
  tasks: TaskSummaryResponse[];
  tenantId?: string;
  traceparent?: string | null;
}

export interface ExecutionEventResponse {
  id: number;
  eventId: string;
  aggregateType: 'WORKFLOW' | 'RUN' | 'TASK' | 'WORKER';
  aggregateId: string;
  runId: string | null;
  taskId: string | null;
  eventType: string;
  payload: Record<string, unknown>;
  occurredAt: string;
  outboxStatus: 'RECORDED' | 'PENDING' | 'PUBLISHED' | 'DEAD_LETTERED';
  publishedAt: string | null;
}

export type ControlPlaneMode = 'demo' | 'live';

export type SimulationScenarioId = 'happy' | 'retry' | 'cascade' | 'cancel';

export type WorkerStatus = 'ACTIVE' | 'DRAINING' | 'DEAD' | 'STOPPED';

export interface WorkerResponse {
  id: string;
  workerName: string;
  host: string | null;
  supportedTaskTypes: string[];
  maxConcurrency: number;
  status: WorkerStatus;
  registeredAt: string;
  lastHeartbeatAt: string;
  stoppedAt: string | null;
}

export type ScheduleType = 'ONCE' | 'DELAYED' | 'CRON';
export type MisfirePolicy = 'FIRE_NOW' | 'SKIP';
export type ScheduleStatus = 'ACTIVE' | 'PAUSED' | 'COMPLETED';

export interface ScheduleResponse {
  id: string;
  workflowId: string;
  name: string;
  scheduleType: ScheduleType;
  cronExpression: string | null;
  zoneId: string;
  misfirePolicy: MisfirePolicy;
  inputPayload: Record<string, unknown>;
  status: ScheduleStatus;
  nextFireAt: string | null;
  lastFiredAt: string | null;
  lastRunId: string | null;
  fireCount: number;
  createdAt: string;
  updatedAt: string;
}

export interface CreateSchedulePayload {
  name: string;
  scheduleType: ScheduleType;
  cronExpression?: string;
  zoneId?: string;
  misfirePolicy?: MisfirePolicy;
  delaySeconds?: number;
  inputPayload?: Record<string, unknown>;
}

export interface OutboxStatsResponse {
  pendingCount: number;
  deadLetterCount?: number;
}

export interface OutboxRelayResponse {
  relayedCount: number;
  remainingPendingCount: number;
}

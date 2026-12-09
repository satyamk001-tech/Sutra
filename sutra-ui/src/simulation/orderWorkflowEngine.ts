import {
  AttemptStatus,
  ExecutionEventResponse,
  RunStatus,
  SimulationScenarioId,
  TaskAttemptDto,
  TaskSummaryResponse,
  WorkflowResponse,
  WorkflowRunResponse,
} from '../types/sutra';

const ORDER_WORKFLOW_ID = '11111111-1111-4111-8111-111111111111';
const STEP_IDS = {
  payment: '22222222-2222-4222-8222-222222222201',
  inventory: '22222222-2222-4222-8222-222222222202',
  fraud: '22222222-2222-4222-8222-222222222203',
  shipment: '22222222-2222-4222-8222-222222222204',
  confirm: '22222222-2222-4222-8222-222222222205',
} as const;

export const DEMO_ORDER_WORKFLOW: WorkflowResponse = {
  id: ORDER_WORKFLOW_ID,
  name: 'order-workflow',
  version: 1,
  description: 'PostgreSQL-backed Order Fulfillment DAG with parallel inventory & fraud fan-in',
  status: 'ACTIVE',
  createdAt: '2026-12-09T06:00:00Z',
  updatedAt: '2026-12-09T06:00:00Z',
  steps: [
    {
      id: STEP_IDS.payment,
      stepKey: 'validate-payment',
      name: 'Validate Payment',
      taskType: 'payment.validate',
      defaultConfig: { gateway: 'stripe', currency: 'USD' },
      retryPolicy: {
        maxAttempts: 3,
        backoffStrategy: 'FIXED',
        backoffSeconds: 3,
        backoffMultiplier: 1.0,
        timeoutSeconds: 60,
      },
      createdAt: '2026-12-09T06:00:00Z',
    },
    {
      id: STEP_IDS.inventory,
      stepKey: 'reserve-inventory',
      name: 'Reserve Inventory',
      taskType: 'inventory.reserve',
      defaultConfig: { warehouse: 'us-east-1' },
      retryPolicy: {
        maxAttempts: 3,
        backoffStrategy: 'EXPONENTIAL',
        backoffSeconds: 4,
        backoffMultiplier: 2.0,
        timeoutSeconds: 90,
      },
      createdAt: '2026-12-09T06:00:00Z',
    },
    {
      id: STEP_IDS.fraud,
      stepKey: 'fraud-check',
      name: 'Fraud Screening',
      taskType: 'fraud.check',
      defaultConfig: { model: 'risk-v4' },
      retryPolicy: {
        maxAttempts: 3,
        backoffStrategy: 'EXPONENTIAL',
        backoffSeconds: 4,
        backoffMultiplier: 2.0,
        timeoutSeconds: 90,
      },
      createdAt: '2026-12-09T06:00:00Z',
    },
    {
      id: STEP_IDS.shipment,
      stepKey: 'arrange-shipment',
      name: 'Arrange Shipment',
      taskType: 'shipping.arrange',
      defaultConfig: { carrier: 'priority-air' },
      retryPolicy: {
        maxAttempts: 3,
        backoffStrategy: 'EXPONENTIAL',
        backoffSeconds: 5,
        backoffMultiplier: 2.0,
        timeoutSeconds: 120,
      },
      createdAt: '2026-12-09T06:00:00Z',
    },
    {
      id: STEP_IDS.confirm,
      stepKey: 'send-confirmation',
      name: 'Send Confirmation',
      taskType: 'notification.send',
      defaultConfig: { channel: 'email+webhook' },
      retryPolicy: {
        maxAttempts: 3,
        backoffStrategy: 'FIXED',
        backoffSeconds: 3,
        backoffMultiplier: 1.0,
        timeoutSeconds: 60,
      },
      createdAt: '2026-12-09T06:00:00Z',
    },
  ],
  edges: [
    {
      id: 'e1',
      fromStepId: STEP_IDS.payment,
      fromStepKey: 'validate-payment',
      toStepId: STEP_IDS.inventory,
      toStepKey: 'reserve-inventory',
      createdAt: '2026-12-09T06:00:00Z',
    },
    {
      id: 'e2',
      fromStepId: STEP_IDS.payment,
      fromStepKey: 'validate-payment',
      toStepId: STEP_IDS.fraud,
      toStepKey: 'fraud-check',
      createdAt: '2026-12-09T06:00:00Z',
    },
    {
      id: 'e3',
      fromStepId: STEP_IDS.inventory,
      fromStepKey: 'reserve-inventory',
      toStepId: STEP_IDS.shipment,
      toStepKey: 'arrange-shipment',
      createdAt: '2026-12-09T06:00:00Z',
    },
    {
      id: 'e4',
      fromStepId: STEP_IDS.fraud,
      fromStepKey: 'fraud-check',
      toStepId: STEP_IDS.shipment,
      toStepKey: 'arrange-shipment',
      createdAt: '2026-12-09T06:00:00Z',
    },
    {
      id: 'e5',
      fromStepId: STEP_IDS.shipment,
      fromStepKey: 'arrange-shipment',
      toStepId: STEP_IDS.confirm,
      toStepKey: 'send-confirmation',
      createdAt: '2026-12-09T06:00:00Z',
    },
  ],
};

export interface SimulationState {
  scenario: SimulationScenarioId;
  tick: number;
  run: WorkflowRunResponse;
  events: ExecutionEventResponse[];
  retryRecoveredOnce: boolean;
}

const WORKER_A = 'w1a2b3c4-0001-4000-8000-000000000001';
const WORKER_B = 'w1a2b3c4-0002-4000-8000-000000000002';

function makeTaskId(runSeed: number, idx: number): string {
  return `33333333-000${runSeed % 9}-4000-8000-00000000000${idx}`;
}

export function createInitialSimulation(
  scenario: SimulationScenarioId,
  runSeed = 1
): SimulationState {
  const now = new Date().toISOString();
  const runId = `44444444-0000-4000-8000-${String(runSeed).padStart(12, '0')}`;
  const orderId = `ord-${840 + runSeed}`;

  const tasks: TaskSummaryResponse[] = DEMO_ORDER_WORKFLOW.steps.map((step, index) => {
    const remainingDeps =
      step.stepKey === 'validate-payment'
        ? 0
        : step.stepKey === 'arrange-shipment'
          ? 2
          : 1;
    const isRoot = remainingDeps === 0;
    return {
      id: makeTaskId(runSeed, index + 1),
      runId,
      stepId: step.id,
      stepKey: step.stepKey,
      taskType: step.taskType,
      status: isRoot ? 'READY' : 'PENDING',
      inputPayload: {
        ...step.defaultConfig,
        orderId,
        amountCents: 14900,
        upstreamOutputs: {},
      },
      outputPayload: null,
      attemptCount: 0,
      retryPolicy: step.retryPolicy,
      remainingDependencies: remainingDeps,
      fencingToken: 0,
      claimedByWorkerId: null,
      leaseExpiresAt: null,
      lastHeartbeatAt: null,
      nextAttemptAt: isRoot ? now : null,
      lastError: null,
      createdAt: now,
      startedAt: null,
      finishedAt: null,
      updatedAt: now,
      attempts: [],
    };
  });

  const events: ExecutionEventResponse[] = [
    {
      id: 1,
      eventId: `${runId}-evt-1`,
      aggregateType: 'RUN',
      aggregateId: runId,
      runId,
      taskId: null,
      eventType: 'RUN_STARTED',
      payload: { workflowName: 'order-workflow', workflowVersion: 1, scenario, orderId },
      occurredAt: now,
      outboxStatus: 'RECORDED',
      publishedAt: null,
    },
    {
      id: 2,
      eventId: `${runId}-evt-2`,
      aggregateType: 'TASK',
      aggregateId: tasks[0].id,
      runId,
      taskId: tasks[0].id,
      eventType: 'TASK_READY',
      payload: { stepKey: 'validate-payment', remainingDependencies: 0 },
      occurredAt: now,
      outboxStatus: 'RECORDED',
      publishedAt: null,
    },
  ];

  return {
    scenario,
    tick: 0,
    run: {
      id: runId,
      workflowId: ORDER_WORKFLOW_ID,
      status: 'RUNNING',
      triggerType: 'SIMULATION',
      idempotencyKey: `sim-${scenario}-${runSeed}`,
      inputPayload: { orderId, amountCents: 14900 },
      outputPayload: null,
      failureReason: null,
      version: 0,
      createdAt: now,
      startedAt: now,
      completedAt: null,
      cancelledAt: null,
      tasks,
    },
    events,
    retryRecoveredOnce: false,
  };
}

function appendEvent(
  events: ExecutionEventResponse[],
  runId: string,
  aggregateType: ExecutionEventResponse['aggregateType'],
  aggregateId: string,
  taskId: string | null,
  eventType: string,
  payload: Record<string, unknown>,
  now: string
): ExecutionEventResponse[] {
  const nextId = events.length + 1;
  return [
    ...events,
    {
      id: nextId,
      eventId: `${runId}-evt-${nextId}`,
      aggregateType,
      aggregateId,
      runId,
      taskId,
      eventType,
      payload,
      occurredAt: now,
      outboxStatus: 'RECORDED',
      publishedAt: null,
    },
  ];
}

function findTask(tasks: TaskSummaryResponse[], stepKey: string): TaskSummaryResponse {
  return tasks.find((t) => t.stepKey === stepKey)!;
}

export function stepSimulation(state: SimulationState): SimulationState {
  const { run } = state;
  if (run.status === 'COMPLETED' || run.status === 'FAILED' || run.status === 'CANCELLED') {
    return state;
  }

  const now = new Date().toISOString();
  const nextTick = state.tick + 1;
  const tasks = run.tasks.map((t) => ({
    ...t,
    attempts: (t.attempts ?? []).map((a) => ({ ...a })),
  }));
  let events = [...state.events];
  let runStatus: RunStatus = run.status;
  let failureReason = run.failureReason;
  let completedAt = run.completedAt;
  let cancelledAt = run.cancelledAt;
  let retryRecoveredOnce = state.retryRecoveredOnce;

  const payment = findTask(tasks, 'validate-payment');
  const inventory = findTask(tasks, 'reserve-inventory');
  const fraud = findTask(tasks, 'fraud-check');
  const shipment = findTask(tasks, 'arrange-shipment');
  const confirm = findTask(tasks, 'send-confirmation');

  const closeLastAttempt = (
    task: TaskSummaryResponse,
    status: AttemptStatus,
    errorMessage: string | null
  ) => {
    const attempts = [...(task.attempts ?? [])];
    const last = attempts[attempts.length - 1];
    if (last && last.status === 'RUNNING') {
      attempts[attempts.length - 1] = {
        ...last,
        status,
        finishedAt: now,
        durationMs: 1150,
        errorMessage,
      };
      task.attempts = attempts;
    }
  };

  const claimTask = (task: TaskSummaryResponse, workerId: string) => {
    task.status = 'RUNNING';
    task.attemptCount += 1;
    task.fencingToken += 1;
    task.claimedByWorkerId = workerId;
    task.leaseExpiresAt = new Date(Date.now() + 30_000).toISOString();
    task.lastHeartbeatAt = now;
    task.startedAt = task.startedAt ?? now;
    task.updatedAt = now;
    const newAttempt: TaskAttemptDto = {
      id: `${task.id}-att-${task.attemptCount}`,
      attemptNumber: task.attemptCount,
      fencingToken: task.fencingToken,
      workerId,
      status: 'RUNNING',
      startedAt: now,
      finishedAt: null,
      durationMs: null,
      errorMessage: null,
    };
    task.attempts = [...(task.attempts ?? []), newAttempt];
    events = appendEvent(
      events,
      run.id,
      'TASK',
      task.id,
      task.id,
      'TASK_CLAIMED',
      { stepKey: task.stepKey, workerId, attemptNumber: task.attemptCount, fencingToken: task.fencingToken },
      now
    );
  };

  const succeedTask = (task: TaskSummaryResponse, output: Record<string, unknown>) => {
    task.status = 'SUCCEEDED';
    task.outputPayload = output;
    task.claimedByWorkerId = null;
    task.leaseExpiresAt = null;
    task.finishedAt = now;
    task.updatedAt = now;
    closeLastAttempt(task, 'SUCCEEDED', null);
    events = appendEvent(
      events,
      run.id,
      'TASK',
      task.id,
      task.id,
      'TASK_SUCCEEDED',
      { stepKey: task.stepKey, fencingToken: task.fencingToken },
      now
    );
  };

  if (runStatus === 'CANCELLING') {
    for (const task of tasks) {
      if (task.status === 'RUNNING') {
        task.status = 'CANCELLED';
        task.claimedByWorkerId = null;
        task.leaseExpiresAt = null;
        task.finishedAt = now;
        task.updatedAt = now;
        closeLastAttempt(task, 'CANCELLED', 'Cancelled via cooperative heartbeat');
        events = appendEvent(
          events,
          run.id,
          'TASK',
          task.id,
          task.id,
          'TASK_CANCELLED',
          { stepKey: task.stepKey, abortedViaHeartbeat: true },
          now
        );
      }
    }
    runStatus = 'CANCELLED';
    cancelledAt = now;
    events = appendEvent(events, run.id, 'RUN', run.id, null, 'RUN_CANCELLED', { reason: 'Cooperative cancel complete' }, now);
    return {
      ...state,
      tick: nextTick,
      events,
      retryRecoveredOnce,
      run: { ...run, status: runStatus, cancelledAt, tasks, version: run.version + 1 },
    };
  }

  // Advance active tasks step by step
  if (payment.status === 'READY') {
    claimTask(payment, WORKER_A);
  } else if (payment.status === 'RUNNING') {
    const out = {
      paymentAuthorized: true,
      idempotencyToken: `${run.id}:${payment.id}`,
      gatewayTx: `tx_${run.id.slice(-4)}`,
    };
    succeedTask(payment, out);
    inventory.status = 'READY';
    inventory.remainingDependencies = 0;
    inventory.nextAttemptAt = now;
    inventory.inputPayload = {
      ...inventory.inputPayload,
      upstreamOutputs: { 'validate-payment': out },
    };
    fraud.status = 'READY';
    fraud.remainingDependencies = 0;
    fraud.nextAttemptAt = now;
    fraud.inputPayload = {
      ...fraud.inputPayload,
      upstreamOutputs: { 'validate-payment': out },
    };
    events = appendEvent(events, run.id, 'TASK', inventory.id, inventory.id, 'TASK_READY', { stepKey: inventory.stepKey }, now);
    events = appendEvent(events, run.id, 'TASK', fraud.id, fraud.id, 'TASK_READY', { stepKey: fraud.stepKey }, now);
  } else if (inventory.status === 'READY' || fraud.status === 'READY') {
    if (inventory.status === 'READY') claimTask(inventory, WORKER_A);
    if (fraud.status === 'READY') claimTask(fraud, WORKER_B);
  } else if (inventory.status === 'RUNNING' || fraud.status === 'RUNNING') {
    if (state.scenario === 'cancel' && inventory.status === 'RUNNING') {
      runStatus = 'CANCELLING';
      shipment.status = 'CANCELLED';
      shipment.finishedAt = now;
      confirm.status = 'CANCELLED';
      confirm.finishedAt = now;
      events = appendEvent(
        events,
        run.id,
        'RUN',
        run.id,
        null,
        'RUN_CANCELLING',
        { reason: 'Operator requested cancel; signaling running workers' },
        now
      );
      return {
        ...state,
        tick: nextTick,
        events,
        retryRecoveredOnce,
        run: { ...run, status: runStatus, tasks, version: run.version + 1 },
      };
    }

    if (inventory.status === 'RUNNING') {
      if (state.scenario === 'retry' && inventory.attemptCount === 1) {
        inventory.status = 'RETRY_SCHEDULED';
        inventory.claimedByWorkerId = null;
        inventory.leaseExpiresAt = null;
        inventory.lastError = 'Transient warehouse lock timeout (will retry)';
        inventory.nextAttemptAt = now;
        inventory.updatedAt = now;
        closeLastAttempt(inventory, 'FAILED', inventory.lastError);
        events = appendEvent(
          events,
          run.id,
          'TASK',
          inventory.id,
          inventory.id,
          'TASK_RETRY_SCHEDULED',
          { stepKey: inventory.stepKey, attemptNumber: 1, backoffStrategy: 'EXPONENTIAL' },
          now
        );
      } else if (state.scenario === 'cascade' && !retryRecoveredOnce && inventory.attemptCount >= 1) {
        inventory.status = 'FAILED';
        inventory.claimedByWorkerId = null;
        inventory.leaseExpiresAt = null;
        inventory.finishedAt = now;
        inventory.lastError = 'Inventory reservation rejected: SKU-404 out of stock';
        closeLastAttempt(inventory, 'FAILED', inventory.lastError);
        shipment.status = 'UPSTREAM_FAILED';
        shipment.finishedAt = now;
        shipment.lastError = "Upstream task 'reserve-inventory' failed";
        confirm.status = 'UPSTREAM_FAILED';
        confirm.finishedAt = now;
        confirm.lastError = "Upstream task 'reserve-inventory' failed";
        events = appendEvent(
          events,
          run.id,
          'TASK',
          inventory.id,
          inventory.id,
          'TASK_FAILED',
          { stepKey: inventory.stepKey, error: inventory.lastError },
          now
        );
        events = appendEvent(
          events,
          run.id,
          'TASK',
          shipment.id,
          shipment.id,
          'TASK_UPSTREAM_FAILED',
          { stepKey: shipment.stepKey, failedParent: inventory.stepKey },
          now
        );
        events = appendEvent(
          events,
          run.id,
          'TASK',
          confirm.id,
          confirm.id,
          'TASK_UPSTREAM_FAILED',
          { stepKey: confirm.stepKey, failedParent: inventory.stepKey },
          now
        );
      } else {
        succeedTask(inventory, {
          inventoryReserved: true,
          reservationKey: `${run.id}:${inventory.id}`,
          warehouse: 'us-east-1',
        });
      }
    }

    if (fraud.status === 'RUNNING') {
      succeedTask(fraud, {
        riskDecision: 'APPROVED',
        riskScore: 12,
        idempotencyToken: `${run.id}:${fraud.id}`,
      });
    }

    // Check diamond fan-in unlock
    if (inventory.status === 'SUCCEEDED' && fraud.status === 'SUCCEEDED' && shipment.status === 'PENDING') {
      shipment.remainingDependencies = 0;
      shipment.status = 'READY';
      shipment.nextAttemptAt = now;
      shipment.inputPayload = {
        ...shipment.inputPayload,
        upstreamOutputs: {
          'reserve-inventory': inventory.outputPayload,
          'fraud-check': fraud.outputPayload,
        },
      };
      shipment.updatedAt = now;
      events = appendEvent(
        events,
        run.id,
        'TASK',
        shipment.id,
        shipment.id,
        'TASK_READY',
        { stepKey: shipment.stepKey, unlockedByJoin: ['reserve-inventory', 'fraud-check'] },
        now
      );
    }

    // Check failure rollup if sibling fraud-check finished while inventory failed
    if (inventory.status === 'FAILED' && fraud.status === 'SUCCEEDED') {
      runStatus = 'FAILED';
      completedAt = now;
      failureReason = inventory.lastError;
      events = appendEvent(
        events,
        run.id,
        'RUN',
        run.id,
        null,
        'RUN_FAILED',
        { failedStepKey: inventory.stepKey, failureReason },
        now
      );
    }
  } else if (inventory.status === 'RETRY_SCHEDULED') {
    claimTask(inventory, WORKER_B);
  } else if (shipment.status === 'READY') {
    claimTask(shipment, WORKER_A);
  } else if (shipment.status === 'RUNNING') {
    const out = {
      shipmentScheduled: true,
      inventoryVerified: true,
      riskDecision: 'APPROVED',
      trackingReference: `TRK-${shipment.id.slice(0, 8).toUpperCase()}`,
    };
    succeedTask(shipment, out);
    confirm.remainingDependencies = 0;
    confirm.status = 'READY';
    confirm.nextAttemptAt = now;
    confirm.inputPayload = {
      ...confirm.inputPayload,
      upstreamOutputs: { 'arrange-shipment': out },
    };
    confirm.updatedAt = now;
    events = appendEvent(events, run.id, 'TASK', confirm.id, confirm.id, 'TASK_READY', { stepKey: confirm.stepKey }, now);
  } else if (confirm.status === 'READY') {
    claimTask(confirm, WORKER_B);
  } else if (confirm.status === 'RUNNING') {
    const out = {
      confirmationSent: true,
      trackingReference: (shipment.outputPayload?.trackingReference as string) ?? 'TRK-DEMO',
    };
    succeedTask(confirm, out);
    runStatus = 'COMPLETED';
    completedAt = now;
    events = appendEvent(events, run.id, 'RUN', run.id, null, 'RUN_COMPLETED', { status: 'COMPLETED' }, now);
  }

  return {
    ...state,
    tick: nextTick,
    events,
    retryRecoveredOnce,
    run: {
      ...run,
      status: runStatus,
      failureReason,
      completedAt,
      cancelledAt,
      tasks,
      version: run.version + 1,
    },
  };
}

export function applyManualRetryToSimulation(state: SimulationState, taskId: string): SimulationState {
  const now = new Date().toISOString();
  const tasks = state.run.tasks.map((t) => ({ ...t }));
  const target = tasks.find((t) => t.id === taskId);
  if (!target || target.status !== 'FAILED') {
    return state;
  }

  target.status = 'READY';
  target.lastError = null;
  target.finishedAt = null;
  target.nextAttemptAt = now;
  target.retryPolicy = {
    ...target.retryPolicy,
    maxAttempts: Math.max(target.retryPolicy.maxAttempts, target.attemptCount + 1),
  };

  for (const t of tasks) {
    if (t.status === 'UPSTREAM_FAILED') {
      t.status = 'PENDING';
      t.lastError = null;
      t.finishedAt = null;
    }
  }

  let events = appendEvent(
    state.events,
    state.run.id,
    'RUN',
    state.run.id,
    null,
    'RUN_REOPENED',
    { reopenedByTaskId: taskId },
    now
  );
  events = appendEvent(
    events,
    state.run.id,
    'TASK',
    taskId,
    taskId,
    'TASK_MANUAL_RETRY',
    { stepKey: target.stepKey },
    now
  );

  return {
    ...state,
    retryRecoveredOnce: true,
    events,
    run: {
      ...state.run,
      status: 'RUNNING',
      failureReason: null,
      completedAt: null,
      tasks,
      version: state.run.version + 1,
    },
  };
}

export function applyCancelToSimulation(state: SimulationState): SimulationState {
  const { run } = state;
  if (run.status === 'COMPLETED' || run.status === 'FAILED' || run.status === 'CANCELLED') {
    return state;
  }
  const now = new Date().toISOString();
  const tasks = run.tasks.map((t) => {
    if (t.status === 'PENDING' || t.status === 'READY' || t.status === 'RETRY_SCHEDULED') {
      return { ...t, status: 'CANCELLED' as const, finishedAt: now, nextAttemptAt: null, updatedAt: now };
    }
    return { ...t };
  });
  const hasRunning = tasks.some((t) => t.status === 'RUNNING');
  const nextStatus = hasRunning ? 'CANCELLING' : 'CANCELLED';
  const events = appendEvent(
    state.events,
    run.id,
    'RUN',
    run.id,
    null,
    hasRunning ? 'RUN_CANCELLING' : 'RUN_CANCELLED',
    { operatorInitiated: true },
    now
  );
  return {
    ...state,
    events,
    run: {
      ...run,
      status: nextStatus,
      cancelledAt: hasRunning ? null : now,
      tasks,
      version: run.version + 1,
    },
  };
}

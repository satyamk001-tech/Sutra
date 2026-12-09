import React, { useState } from 'react';
import {
  Activity,
  Archive,
  Box,
  CalendarClock,
  Compass,
  Crosshair,
  Download,
  ExternalLink,
  KeyRound,
  Moon,
  Pause,
  Play,
  Plus,
  RefreshCw,
  Rotate3d,
  RotateCcw,
  Server,
  Sun,
  XCircle,
} from 'lucide-react';
import { SceneTheme } from '../scene/SutraTopologyStage';
import {
  ControlPlaneMode,
  CreateSchedulePayload,
  ExecutionEventResponse,
  RunStatus,
  ScheduleResponse,
  SimulationScenarioId,
  TaskSummaryResponse,
  WorkflowResponse,
  WorkflowRunResponse,
  WorkerResponse,
} from '../types/sutra';
import { sutraApiClient } from '../api/sutraClient';

interface BentoHudProps {
  mode: ControlPlaneMode;
  onModeChange: (mode: ControlPlaneMode) => void;
  scenario: SimulationScenarioId;
  onScenarioChange: (scenario: SimulationScenarioId) => void;
  isPlaying: boolean;
  onTogglePlay: () => void;
  simSpeed: 0.5 | 1 | 2;
  onCycleSimSpeed: () => void;
  workflow: WorkflowResponse;
  liveWorkflows: WorkflowResponse[];
  liveRuns: WorkflowRunResponse[];
  liveWorkers: WorkerResponse[];
  liveSchedules: ScheduleResponse[];
  onSelectLiveWorkflow: (workflowId: string) => void;
  onSelectLiveRun: (runId: string) => void;
  onSeedOrderWorkflow: () => void;
  onRegisterCustomWorkflow: (definition: unknown) => Promise<void>;
  onArchiveWorkflow: (workflowId: string) => Promise<void>;
  onCreateSchedule: (workflowId: string, payload: CreateSchedulePayload) => Promise<void>;
  onToggleSchedule: (schedule: ScheduleResponse) => Promise<void>;
  outboxPendingCount: number;
  onRelayOutbox: () => Promise<number>;
  runStatusFilter: 'ALL' | RunStatus;
  onRunStatusFilterChange: (filter: 'ALL' | RunStatus) => void;
  run: WorkflowRunResponse;
  events: ExecutionEventResponse[];
  selectedTask: TaskSummaryResponse | null;
  onStartRun: (
    customPayload?: Record<string, unknown>,
    idempotencyKey?: string
  ) => Promise<void> | void;
  onRetryTask: (taskId: string) => void;
  onCancelRun: () => void;
  onCompensateRun: () => void;
  onResetCamera: () => void;
  onFocusSelectedNode: () => void;
  autoOrbit: boolean;
  onToggleAutoOrbit: () => void;
  onRefreshLive: () => void;
  sceneTheme: SceneTheme;
  onToggleSceneTheme: () => void;
  apiError: string | null;
}

const SCENARIOS: { id: SimulationScenarioId; label: string }[] = [
  { id: 'happy', label: 'Diamond Flow' },
  { id: 'retry', label: 'Retry Recovery' },
  { id: 'cascade', label: 'Failure Cascade' },
  { id: 'cancel', label: 'Cancel Mid-Flight' },
];

function runBadgeColors(status: RunStatus): { bg: string; fg: string } {
  switch (status) {
    case 'COMPLETED':
      return { bg: 'rgba(16, 185, 129, 0.2)', fg: '#ecfdf5' };
    case 'FAILED':
      return { bg: 'rgba(239, 68, 68, 0.25)', fg: '#fef2f2' };
    case 'CANCELLING':
    case 'CANCELLED':
      return { bg: 'rgba(245, 158, 11, 0.25)', fg: '#fffbeb' };
    default:
      return { bg: 'rgba(255, 255, 255, 0.22)', fg: '#ffffff' };
  }
}

export const BentoHud: React.FC<BentoHudProps> = ({
  mode,
  onModeChange,
  scenario,
  onScenarioChange,
  isPlaying,
  onTogglePlay,
  simSpeed,
  onCycleSimSpeed,
  workflow,
  liveWorkflows,
  liveRuns,
  liveWorkers,
  liveSchedules,
  onSelectLiveWorkflow,
  onSelectLiveRun,
  onSeedOrderWorkflow,
  onRegisterCustomWorkflow,
  onArchiveWorkflow,
  onCreateSchedule,
  onToggleSchedule,
  outboxPendingCount,
  onRelayOutbox,
  runStatusFilter,
  onRunStatusFilterChange,
  run,
  events,
  selectedTask,
  onStartRun,
  onRetryTask,
  onCancelRun,
  onCompensateRun,
  onResetCamera,
  onFocusSelectedNode,
  autoOrbit,
  onToggleAutoOrbit,
  onRefreshLive,
  sceneTheme,
  onToggleSceneTheme,
  apiError,
}) => {
  const [payloadTab, setPayloadTab] = useState<'input' | 'output' | 'attempts' | 'run'>('input');
  const [showRegisterModal, setShowRegisterModal] = useState(false);
  const [workflowJsonText, setWorkflowJsonText] = useState(() =>
    JSON.stringify(
      {
        name: 'custom-order-flow',
        description: 'Custom workflow registered from SUTRA control plane',
        steps: [
          { stepKey: 'validate', name: 'Validate Payment', taskType: 'payment.validate' },
          { stepKey: 'reserve', name: 'Reserve Inventory', taskType: 'inventory.reserve' },
          { stepKey: 'fraud', name: 'Fraud Check', taskType: 'fraud.check' },
          { stepKey: 'ship', name: 'Arrange Shipment', taskType: 'shipping.arrange' },
        ],
        edges: [
          { fromStepKey: 'validate', toStepKey: 'reserve' },
          { fromStepKey: 'validate', toStepKey: 'fraud' },
          { fromStepKey: 'reserve', toStepKey: 'ship' },
          { fromStepKey: 'fraud', toStepKey: 'ship' },
        ],
      },
      null,
      2
    )
  );
  const [modalError, setModalError] = useState<string | null>(null);
  const [submittingWorkflow, setSubmittingWorkflow] = useState(false);
  const [showSchedulesModal, setShowSchedulesModal] = useState(false);
  const [schedType, setSchedType] = useState<'CRON' | 'DELAYED'>('CRON');
  const [schedName, setSchedName] = useState('order-every-5m');
  const [schedCron, setSchedCron] = useState('*/5 * * * *');
  const [schedDelaySeconds, setSchedDelaySeconds] = useState('30');
  const [schedZone, setSchedZone] = useState('UTC');
  const [schedError, setSchedError] = useState<string | null>(null);
  const [submittingSched, setSubmittingSched] = useState(false);
  const [showWorkersModal, setShowWorkersModal] = useState(false);
  const [showRunModal, setShowRunModal] = useState(false);
  const [runInputJsonText, setRunInputJsonText] = useState(() =>
    JSON.stringify({ orderId: 'ord-5001', amountCents: 14900, currency: 'USD' }, null, 2)
  );
  const [runIdempotencyKey, setRunIdempotencyKey] = useState('');
  const [runModalError, setRunModalError] = useState<string | null>(null);
  const [submittingRun, setSubmittingRun] = useState(false);
  const [showKeyModal, setShowKeyModal] = useState(false);
  const [apiKeyDraft, setApiKeyDraft] = useState(() =>
    typeof window !== 'undefined' ? (window.localStorage.getItem('sutra_api_key') ?? '') : ''
  );
  const [tenantIdDraft, setTenantIdDraft] = useState(() =>
    typeof window !== 'undefined' ? (window.localStorage.getItem('sutra_tenant_id') ?? '') : ''
  );
  const [usernameDraft, setUsernameDraft] = useState('');
  const [passwordDraft, setPasswordDraft] = useState('');
  const [authSubmitting, setAuthSubmitting] = useState(false);
  const [authError, setAuthError] = useState<string | null>(null);
  const [relayingOutbox, setRelayingOutbox] = useState(false);
  const [outboxNotice, setOutboxNotice] = useState<string | null>(null);

  const handleFlushOutbox = async () => {
    setRelayingOutbox(true);
    setOutboxNotice(null);
    try {
      const relayed = await onRelayOutbox();
      setOutboxNotice(`Relayed ${relayed} event${relayed === 1 ? '' : 's'}`);
    } catch (err) {
      setOutboxNotice(err instanceof Error ? err.message : 'Outbox relay failed');
    } finally {
      setRelayingOutbox(false);
    }
  };

  const handleExportSnapshot = () => {
    if (typeof window === 'undefined') {
      return;
    }
    const payload = {
      exportedAt: new Date().toISOString(),
      mode,
      workflow,
      run,
      events,
    };
    const blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `sutra-run-${run.id.slice(0, 8)}.json`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    URL.revokeObjectURL(url);
  };

  const handleSaveApiKey = () => {
    if (typeof window !== 'undefined') {
      const trimmed = apiKeyDraft.trim();
      if (trimmed) {
        window.localStorage.setItem('sutra_api_key', trimmed);
      } else {
        window.localStorage.removeItem('sutra_api_key');
      }
      const trimmedTenant = tenantIdDraft.trim();
      if (trimmedTenant) {
        window.localStorage.setItem('sutra_tenant_id', trimmedTenant);
      } else {
        window.localStorage.removeItem('sutra_tenant_id');
      }
      window.localStorage.removeItem('sutra_role');
    }
    setAuthError(null);
    setShowKeyModal(false);
    if (mode === 'live') {
      onRefreshLive();
    }
  };

  const handlePasswordSignIn = async () => {
    setAuthError(null);
    setAuthSubmitting(true);
    try {
      const auth = await sutraApiClient.login(usernameDraft.trim(), passwordDraft);
      if (typeof window !== 'undefined') {
        window.localStorage.setItem('sutra_api_key', auth.accessToken);
        window.localStorage.setItem('sutra_tenant_id', auth.tenantId);
        window.localStorage.removeItem('sutra_role');
      }
      setApiKeyDraft(auth.accessToken);
      setTenantIdDraft(auth.tenantId);
      setPasswordDraft('');
      setShowKeyModal(false);
      if (mode === 'live') {
        onRefreshLive();
      }
    } catch (err) {
      setAuthError(err instanceof Error ? err.message : 'Sign-in failed');
    } finally {
      setAuthSubmitting(false);
    }
  };

  const loadRunPreset = (preset: 'standard' | 'fault' | 'slow') => {
    setRunModalError(null);
    if (preset === 'fault') {
      setRunInputJsonText(
        JSON.stringify(
          {
            orderId: `ord-${Date.now().toString().slice(-4)}`,
            amountCents: 22500,
            failOnStep: 'fraud-check',
            retryable: false,
          },
          null,
          2
        )
      );
      return;
    }
    if (preset === 'slow') {
      setRunInputJsonText(
        JSON.stringify(
          {
            orderId: `ord-${Date.now().toString().slice(-4)}`,
            amountCents: 18900,
            simulateDelayMs: 1200,
          },
          null,
          2
        )
      );
      return;
    }
    setRunInputJsonText(
      JSON.stringify(
        {
          orderId: `ord-${Date.now().toString().slice(-4)}`,
          amountCents: 14900,
          currency: 'USD',
        },
        null,
        2
      )
    );
  };

  const handleCustomRunSubmit = async () => {
    setRunModalError(null);
    let parsed: unknown;
    try {
      parsed = JSON.parse(runInputJsonText);
    } catch {
      setRunModalError('Invalid JSON syntax in run input payload.');
      return;
    }
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
      setRunModalError('Run input payload must be a JSON object.');
      return;
    }
    setSubmittingRun(true);
    try {
      await onStartRun(parsed as Record<string, unknown>, runIdempotencyKey);
      setShowRunModal(false);
    } catch (err) {
      setRunModalError(err instanceof Error ? err.message : 'Failed to launch run');
    } finally {
      setSubmittingRun(false);
    }
  };

  const loadCustomPreset = (preset: 'order' | 'utility') => {
    setModalError(null);
    if (preset === 'utility') {
      setWorkflowJsonText(
        JSON.stringify(
          {
            name: 'utility-pipeline',
            description: 'Echo payload, bounded delay, and outbound HTTP webhook fan-out',
            steps: [
              {
                stepKey: 'ingest-echo',
                name: 'Echo Payload',
                taskType: 'noop.echo',
                defaultConfig: { stage: 'ingest' },
              },
              {
                stepKey: 'cooldown-wait',
                name: 'Cooldown Wait',
                taskType: 'delay.wait',
                defaultConfig: { durationMs: 400 },
              },
              {
                stepKey: 'notify-webhook',
                name: 'Dispatch Webhook',
                taskType: 'http.webhook',
                defaultConfig: { method: 'POST', url: 'https://httpbin.org/post' },
              },
            ],
            edges: [
              { fromStepKey: 'ingest-echo', toStepKey: 'cooldown-wait' },
              { fromStepKey: 'cooldown-wait', toStepKey: 'notify-webhook' },
            ],
          },
          null,
          2
        )
      );
      return;
    }
    setWorkflowJsonText(
      JSON.stringify(
        {
          name: 'custom-order-flow',
          description: 'Custom workflow registered from SUTRA control plane',
          steps: [
            { stepKey: 'validate', name: 'Validate Payment', taskType: 'payment.validate' },
            { stepKey: 'reserve', name: 'Reserve Inventory', taskType: 'inventory.reserve' },
            { stepKey: 'fraud', name: 'Fraud Check', taskType: 'fraud.check' },
            { stepKey: 'ship', name: 'Arrange Shipment', taskType: 'shipping.arrange' },
          ],
          edges: [
            { fromStepKey: 'validate', toStepKey: 'reserve' },
            { fromStepKey: 'validate', toStepKey: 'fraud' },
            { fromStepKey: 'reserve', toStepKey: 'ship' },
            { fromStepKey: 'fraud', toStepKey: 'ship' },
          ],
        },
        null,
        2
      )
    );
  };

  const handleScheduleCreate = async () => {
    setSchedError(null);
    setSubmittingSched(true);
    try {
      const parsedDelay = Number(schedDelaySeconds);
      if (schedType === 'DELAYED' && (!Number.isFinite(parsedDelay) || parsedDelay <= 0)) {
        setSchedError('Delay seconds must be a positive number.');
        return;
      }
      await onCreateSchedule(workflow.id, {
        name: schedName,
        scheduleType: schedType,
        cronExpression: schedType === 'CRON' ? schedCron : undefined,
        delaySeconds: schedType === 'DELAYED' ? Math.round(parsedDelay) : undefined,
        zoneId: schedZone,
        misfirePolicy: 'SKIP',
        inputPayload: { orderId: `sched-${Date.now().toString().slice(-4)}`, amountCents: 14900 },
      });
    } catch (err) {
      setSchedError(err instanceof Error ? err.message : 'Failed to create schedule');
    } finally {
      setSubmittingSched(false);
    }
  };

  const handleCustomWorkflowSubmit = async () => {
    setModalError(null);
    let parsed: unknown;
    try {
      parsed = JSON.parse(workflowJsonText);
    } catch {
      setModalError('Invalid JSON syntax in workflow definition.');
      return;
    }
    setSubmittingWorkflow(true);
    try {
      await onRegisterCustomWorkflow(parsed);
      setShowRegisterModal(false);
    } catch (err) {
      setModalError(err instanceof Error ? err.message : 'Failed to register workflow');
    } finally {
      setSubmittingWorkflow(false);
    }
  };

  const totalTasks = Math.max(1, run.tasks.length);
  const succeededCount = run.tasks.filter((t) => t.status === 'SUCCEEDED').length;
  const runningCount = run.tasks.filter((t) => t.status === 'RUNNING').length;
  const failedCount = run.tasks.filter(
    (t) => t.status === 'FAILED' || t.status === 'UPSTREAM_FAILED'
  ).length;
  const progressPct = Math.round((succeededCount / totalTasks) * 100);
  const ringCircumference = 2 * Math.PI * 24;
  const ringOffset = ringCircumference * (1 - progressPct / 100);
  const litLeds = Math.min(8, Math.max(runningCount * 2, succeededCount > 0 ? 2 : 0));
  const badgeStyle = runBadgeColors(run.status);

  const canCancel = run.status === 'RUNNING' || run.status === 'CREATED';

  const startMs = run.startedAt ? Date.parse(run.startedAt) : Date.parse(run.createdAt);
  const endMs = run.completedAt
    ? Date.parse(run.completedAt)
    : run.cancelledAt
      ? Date.parse(run.cancelledAt)
      : Date.now();
  const elapsedMs = Number.isFinite(startMs) && Number.isFinite(endMs) ? Math.max(0, endMs - startMs) : 0;
  const runDurationLabel = elapsedMs >= 1000 ? `${(elapsedMs / 1000).toFixed(1)}s` : `${elapsedMs}ms`;

  return (
    <div className="hud-overlay">
      {/* Top-Left Bento Telemetry Cluster */}
      <div className="hud-top-left">
        <div className="bento-glass brand-card">
          <div className="brand-row">
            <div className="brand-mark">
              <div className="brand-cube">
                <Box size={18} />
              </div>
              <div>
                <h1 className="brand-title">SUTRA</h1>
                <p className="brand-sub">
                  {workflow.name} · v{workflow.version}
                  {workflow.status === 'ARCHIVED' ? ' · ARCHIVED' : ''}
                </p>
              </div>
            </div>
            <div style={{ display: 'flex', gap: '6px', alignItems: 'center' }}>
              <button
                type="button"
                className="pill-btn"
                onClick={() => setShowKeyModal(true)}
                title="Configure X-Sutra-Api-Key"
                style={{ padding: '6px 8px', fontSize: '11px' }}
              >
                <KeyRound size={12} />
              </button>
              <a
                className="pill-btn"
                href="http://localhost:8080/swagger-ui.html"
                target="_blank"
                rel="noreferrer"
                title="OpenAPI / Swagger UI"
                style={{ padding: '6px 9px', fontSize: '11px' }}
              >
                API <ExternalLink size={12} />
              </a>
            </div>
          </div>

          <div className="segmented-control">
            <button
              type="button"
              className={`seg-btn ${mode === 'demo' ? 'active' : ''}`}
              onClick={() => onModeChange('demo')}
            >
              Demo Simulation
            </button>
            <button
              type="button"
              className={`seg-btn ${mode === 'live' ? 'active' : ''}`}
              onClick={() => onModeChange('live')}
            >
              Live API
            </button>
          </div>

          {mode === 'live' && (
            <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
              {apiError && (
                <div
                  style={{
                    fontSize: '11px',
                    color: '#b91c1c',
                    background: 'rgba(254, 242, 242, 0.9)',
                    border: '1px solid rgba(252, 165, 165, 0.7)',
                    padding: '7px 10px',
                    borderRadius: '10px',
                  }}
                >
                  {apiError}
                </div>
              )}
              {liveWorkflows.length > 0 && (
                <div style={{ display: 'grid', gridTemplateColumns: '1fr auto', gap: '6px' }}>
                  <select
                    className="live-select"
                    value={workflow.id}
                    onChange={(e) => onSelectLiveWorkflow(e.target.value)}
                  >
                    {liveWorkflows.map((wf) => (
                      <option key={wf.id} value={wf.id}>
                        {wf.name} (v{wf.version}){wf.status === 'ARCHIVED' ? ' [ARCHIVED]' : ''}
                      </option>
                    ))}
                  </select>
                  <button
                    type="button"
                    className="pill-btn"
                    disabled={workflow.status === 'ARCHIVED'}
                    onClick={() => void onArchiveWorkflow(workflow.id)}
                    title={
                      workflow.status === 'ARCHIVED'
                        ? 'Workflow version is already ARCHIVED'
                        : 'Archive this workflow version to prevent new runs'
                    }
                    style={{ fontSize: '10.5px', padding: '5px 8px' }}
                  >
                    <Archive size={12} /> Archive
                  </button>
                </div>
              )}
              {(liveRuns.length > 0 || runStatusFilter !== 'ALL') && (
                <div style={{ display: 'grid', gridTemplateColumns: '94px 1fr', gap: '6px' }}>
                  <select
                    className="live-select"
                    aria-label="Filter live runs by status"
                    value={runStatusFilter}
                    onChange={(e) => onRunStatusFilterChange(e.target.value as 'ALL' | RunStatus)}
                  >
                    <option value="ALL">All</option>
                    <option value="RUNNING">RUNNING</option>
                    <option value="COMPLETED">COMPLETED</option>
                    <option value="FAILED">FAILED</option>
                    <option value="CANCELLED">CANCELLED</option>
                  </select>
                  <select
                    className="live-select"
                    value={run.id}
                    onChange={(e) => onSelectLiveRun(e.target.value)}
                  >
                    {liveRuns.length === 0 ? (
                      <option value={run.id}>No {runStatusFilter} runs</option>
                    ) : (
                      liveRuns.map((r) => (
                        <option key={r.id} value={r.id}>
                          Run {r.id.slice(0, 8)} · {r.status}
                        </option>
                      ))
                    )}
                  </select>
                </div>
              )}
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  gap: '8px',
                  fontSize: '11px',
                  color: 'var(--ink-muted)',
                  padding: '2px 2px 0',
                }}
              >
                <span>
                  Outbox Pending:{' '}
                  <strong style={{ color: 'var(--ink-primary)', fontFamily: 'var(--mono)' }}>
                    {outboxPendingCount}
                  </strong>
                  {outboxNotice ? ` · ${outboxNotice}` : ''}
                </span>
                <button
                  type="button"
                  className="pill-btn"
                  disabled={relayingOutbox}
                  onClick={() => void handleFlushOutbox()}
                  style={{ fontSize: '10.5px', padding: '4px 8px' }}
                >
                  {relayingOutbox ? 'Relaying...' : 'Flush Outbox'}
                </button>
              </div>
              <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr 1fr', gap: '6px' }}>
                <button
                  type="button"
                  className="pill-btn"
                  onClick={onSeedOrderWorkflow}
                  style={{ justifyContent: 'center', fontSize: '11px', padding: '7px 6px' }}
                >
                  <Plus size={12} /> Order DAG
                </button>
                <button
                  type="button"
                  className="pill-btn"
                  onClick={() => {
                    setModalError(null);
                    setShowRegisterModal(true);
                  }}
                  style={{ justifyContent: 'center', fontSize: '11px', padding: '7px 6px' }}
                >
                  Custom DAG
                </button>
                <button
                  type="button"
                  className="pill-btn"
                  onClick={() => {
                    setSchedError(null);
                    setShowSchedulesModal(true);
                  }}
                  style={{ justifyContent: 'center', fontSize: '11px', padding: '7px 6px' }}
                >
                  <CalendarClock size={12} /> Cron ({liveSchedules.length})
                </button>
              </div>
            </div>
          )}
        </div>

        {/* Telemetry Bento Tiles */}
        <div className="telemetry-grid">
          {/* Cobalt Progress Gauge Card */}
          <div className="bento-cobalt metric-tile">
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <span className="tile-label">Run Progress</span>
              <span
                className="status-badge"
                style={{ background: badgeStyle.bg, color: badgeStyle.fg }}
              >
                {run.status}
              </span>
            </div>
            <div style={{ display: 'flex', alignItems: 'center', gap: '12px' }}>
              <svg width="60" height="60" viewBox="0 0 60 60">
                <circle
                  cx="30"
                  cy="30"
                  r="24"
                  fill="none"
                  stroke="rgba(255,255,255,0.22)"
                  strokeWidth="6"
                />
                <circle
                  cx="30"
                  cy="30"
                  r="24"
                  fill="none"
                  stroke="#38bdf8"
                  strokeWidth="6"
                  strokeLinecap="round"
                  strokeDasharray={ringCircumference}
                  strokeDashoffset={ringOffset}
                  transform="rotate(-90 30 30)"
                  style={{ transition: 'stroke-dashoffset 280ms ease' }}
                />
                <text
                  x="30"
                  y="34"
                  textAnchor="middle"
                  fill="#ffffff"
                  fontSize="13"
                  fontWeight="700"
                >
                  {progressPct}%
                </text>
              </svg>
              <div>
                <div className="tile-value">
                  {succeededCount}/{totalTasks}
                </div>
                <div style={{ fontSize: '11px', opacity: 0.85, marginTop: '2px' }}>
                  Tasks · {runDurationLabel}
                </div>
              </div>
            </div>
          </div>

          {/* Frosted Worker Pool Load & Fleet Trigger Card */}
          <div
            className="bento-glass metric-tile"
            onClick={() => mode === 'live' && setShowWorkersModal(true)}
            style={{ cursor: mode === 'live' ? 'pointer' : 'default' }}
            title={mode === 'live' ? 'Inspect registered SUTRA workers' : undefined}
          >
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <span className="tile-label">
                {mode === 'live' ? 'Worker Fleet ↗' : 'Worker Load'}
              </span>
              <Activity size={14} color="#2563eb" />
            </div>
            <div>
              <div className="tile-value">{runningCount}</div>
              <div style={{ fontSize: '11px', color: 'var(--ink-muted)', marginTop: '2px' }}>
                {mode === 'live'
                  ? `${liveWorkers.filter((w) => w.status === 'ACTIVE').length} Nodes Active · ${failedCount} Blocked`
                  : `Active Leased · ${failedCount} Blocked`}
              </div>
            </div>
            <div className="led-bar">
              {Array.from({ length: 8 }).map((_, idx) => (
                <div key={idx} className={`led-cell ${idx < litLeds ? 'lit' : ''}`} />
              ))}
            </div>
          </div>
        </div>

        <div
          className="bento-glass"
          style={{
            padding: '8px 12px',
            borderRadius: '14px',
            fontFamily: 'var(--mono)',
            fontSize: '10.5px',
            color: 'var(--ink-muted)',
            display: 'flex',
            justifyContent: 'space-between',
            gap: '8px',
            flexWrap: 'wrap',
          }}
        >
          <span>Space Play</span>
          <span>F Focus</span>
          <span>R Reset</span>
          <span>O Orbit</span>
          <span>T Theme</span>
        </div>
      </div>

      {/* Bottom-Center Simulation & Camera Dock */}
      <div className="bento-glass hud-bottom-dock">
        {mode === 'demo' &&
          SCENARIOS.map((item) => (
            <button
              key={item.id}
              type="button"
              className={`pill-btn ${scenario === item.id ? 'primary' : ''}`}
              onClick={() => onScenarioChange(item.id)}
            >
              {item.label}
            </button>
          ))}

        {mode === 'demo' && (
          <>
            <button type="button" className="pill-btn" onClick={onTogglePlay} title="Space: Play/Pause">
              {isPlaying ? <Pause size={14} /> : <Play size={14} />}
              {isPlaying ? 'Pause' : 'Play'}
            </button>
            <button
              type="button"
              className="pill-btn"
              onClick={onCycleSimSpeed}
              title="Cycle Simulation Speed"
            >
              {simSpeed}x
            </button>
          </>
        )}

        <button
          type="button"
          className="pill-btn primary"
          disabled={mode === 'live' && workflow.status === 'ARCHIVED'}
          title={
            mode === 'live' && workflow.status === 'ARCHIVED'
              ? 'Cannot start runs on an ARCHIVED workflow'
              : 'Launch a new workflow run'
          }
          onClick={() => void onStartRun()}
        >
          <Plus size={14} /> New Run
        </button>

        {mode === 'live' && (
          <button
            type="button"
            className="pill-btn"
            disabled={workflow.status === 'ARCHIVED'}
            title={
              workflow.status === 'ARCHIVED'
                ? 'Cannot start runs on an ARCHIVED workflow'
                : 'Launch run with custom JSON payload and Idempotency-Key'
            }
            onClick={() => {
              setRunModalError(null);
              setShowRunModal(true);
            }}
          >
            Run Payload
          </button>
        )}

        {mode === 'live' && (
          <button type="button" className="pill-btn" onClick={onRefreshLive}>
            <RefreshCw size={14} /> Refresh
          </button>
        )}

        <button
          type="button"
          className="pill-btn danger"
          onClick={onCancelRun}
          disabled={!canCancel}
        >
          <XCircle size={14} /> Cancel Run
        </button>

        {mode === 'live' && (run.status === 'FAILED' || run.status === 'CANCELLED') && (
          <button
            type="button"
            className="pill-btn"
            onClick={onCompensateRun}
            title="Launch reverse-order Saga compensation run for SUCCEEDED steps"
          >
            <RotateCcw size={14} /> Compensate Saga
          </button>
        )}

        <button type="button" className="pill-btn" onClick={onResetCamera} title="Reset Camera">
          <Compass size={14} />
        </button>

        <button
          type="button"
          className={`pill-btn ${autoOrbit ? 'primary' : ''}`}
          onClick={onToggleAutoOrbit}
          title="Toggle 3D Viewport Turntable Orbit"
        >
          <Rotate3d size={14} />
          Orbit
        </button>

        <button
          type="button"
          className="pill-btn"
          onClick={onToggleSceneTheme}
          title={sceneTheme === 'studio' ? 'Switch to Unreal Dark Viewport' : 'Switch to Studio Alabaster Viewport'}
        >
          {sceneTheme === 'studio' ? <Moon size={14} /> : <Sun size={14} />}
          {sceneTheme === 'studio' ? 'Unreal Dark' : 'Studio Light'}
        </button>
      </div>

      {/* Right Frosted Task & Execution Event Inspector */}
      <aside className="bento-glass hud-right">
        <div className="inspector-header">
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
            <div>
              <div className="tile-label" style={{ color: 'var(--ink-muted)' }}>
                Task Node Inspector
              </div>
              <div style={{ fontSize: '16px', fontWeight: 700, marginTop: '3px' }}>
                {selectedTask ? selectedTask.stepKey : 'Select a Node'}
              </div>
            </div>
            <div style={{ display: 'flex', gap: '6px', alignItems: 'center' }}>
              <button
                type="button"
                className="pill-btn"
                style={{ padding: '5px 9px', fontSize: '11px' }}
                onClick={handleExportSnapshot}
                title="Download workflow, run, and audit events JSON snapshot"
              >
                <Download size={12} /> JSON
              </button>
              {selectedTask && (
                <button
                  type="button"
                  className="pill-btn"
                  style={{ padding: '5px 9px', fontSize: '11px' }}
                  onClick={onFocusSelectedNode}
                  title="Focus Camera on Selected 3D Node"
                >
                  <Crosshair size={12} /> Focus
                </button>
              )}
              {selectedTask?.status === 'FAILED' && (
                <button
                  type="button"
                  className="pill-btn primary"
                  onClick={() => onRetryTask(selectedTask.id)}
                >
                  <RotateCcw size={13} /> Retry Task
                </button>
              )}
            </div>
          </div>

          {selectedTask && (
            <div style={{ display: 'flex', gap: '8px', alignItems: 'center', flexWrap: 'wrap' }}>
              <span
                className="status-badge"
                style={{
                  background: 'rgba(37, 99, 235, 0.1)',
                  color: '#1d4ed8',
                }}
              >
                {selectedTask.status}
              </span>
              <span className="node-tag-meta">{selectedTask.taskType}</span>
            </div>
          )}
        </div>

        <div className="inspector-body">
          {run.failureReason && (
            <div
              style={{
                padding: '10px 12px',
                borderRadius: '12px',
                background: 'rgba(254, 242, 242, 0.92)',
                border: '1px solid rgba(252, 165, 165, 0.85)',
                color: '#991b1b',
                fontSize: '11.5px',
              }}
            >
              <strong>Run Failure:</strong> {run.failureReason}
            </div>
          )}
          {selectedTask && (
            <>
              {selectedTask.lastError && (
                <div
                  style={{
                    padding: '10px 12px',
                    borderRadius: '12px',
                    background: 'rgba(254, 242, 242, 0.92)',
                    border: '1px solid rgba(252, 165, 165, 0.85)',
                    color: '#991b1b',
                    fontSize: '11.5px',
                  }}
                >
                  {selectedTask.lastError}
                </div>
              )}

              <div className="kv-grid">
                <div className="kv-card">
                  <div className="kv-key">Attempt</div>
                  <div className="kv-val">
                    {selectedTask.attemptCount} / {selectedTask.retryPolicy.maxAttempts}
                  </div>
                </div>
                <div className="kv-card">
                  <div className="kv-key">Fencing Token</div>
                  <div className="kv-val">#{selectedTask.fencingToken}</div>
                </div>
                <div className="kv-card">
                  <div className="kv-key">Remaining Deps</div>
                  <div className="kv-val">{selectedTask.remainingDependencies}</div>
                </div>
                <div className="kv-card">
                  <div className="kv-key">Worker Lease</div>
                  <div className="kv-val">
                    {selectedTask.claimedByWorkerId
                      ? selectedTask.claimedByWorkerId.slice(0, 8)
                      : 'unassigned'}
                  </div>
                </div>
              </div>

              <div>
                <div
                  className="segmented-control"
                  style={{ marginBottom: '8px', gridTemplateColumns: '1fr 1fr 1fr 1fr' }}
                >
                  <button
                    type="button"
                    className={`seg-btn ${payloadTab === 'input' ? 'active' : ''}`}
                    onClick={() => setPayloadTab('input')}
                  >
                    input
                  </button>
                  <button
                    type="button"
                    className={`seg-btn ${payloadTab === 'output' ? 'active' : ''}`}
                    onClick={() => setPayloadTab('output')}
                  >
                    output
                  </button>
                  <button
                    type="button"
                    className={`seg-btn ${payloadTab === 'attempts' ? 'active' : ''}`}
                    onClick={() => setPayloadTab('attempts')}
                  >
                    attempts ({selectedTask.attempts?.length ?? 0})
                  </button>
                  <button
                    type="button"
                    className={`seg-btn ${payloadTab === 'run' ? 'active' : ''}`}
                    onClick={() => setPayloadTab('run')}
                  >
                    run
                  </button>
                </div>
                {payloadTab !== 'attempts' ? (
                  <pre className="json-box">
                    {JSON.stringify(
                      payloadTab === 'input'
                        ? selectedTask.inputPayload
                        : payloadTab === 'output'
                          ? (selectedTask.outputPayload ?? { status: 'pending' })
                          : {
                              runStatus: run.status,
                              triggerType: run.triggerType,
                              tenantId: run.tenantId ?? 'default',
                              traceparent: run.traceparent ?? null,
                              input: run.inputPayload,
                              output: run.outputPayload,
                            },
                      null,
                      2
                    )}
                  </pre>
                ) : (
                  <div className="event-feed">
                    {(selectedTask.attempts ?? []).length === 0 ? (
                      <div className="node-tag-meta" style={{ padding: '6px 2px' }}>
                        No execution attempts recorded yet.
                      </div>
                    ) : (
                      (selectedTask.attempts ?? []).map((att) => (
                        <div key={att.id} className="event-item">
                          <div className="event-item-top">
                            <span className="event-name">
                              Attempt #{att.attemptNumber} · token #{att.fencingToken}
                            </span>
                            <span className="event-time">{att.status}</span>
                          </div>
                          <div className="node-tag-meta">
                            worker={att.workerId ? att.workerId.slice(0, 8) : 'n/a'} · duration=
                            {att.durationMs != null ? `${att.durationMs}ms` : 'running'}
                          </div>
                          {att.errorMessage && (
                            <div style={{ fontSize: '11px', color: '#b91c1c', marginTop: '2px' }}>
                              {att.errorMessage}
                            </div>
                          )}
                        </div>
                      ))
                    )}
                  </div>
                )}
              </div>
            </>
          )}

          <div>
            <div className="tile-label" style={{ color: 'var(--ink-muted)', marginBottom: '8px' }}>
              Execution Audit Stream ({events.length})
            </div>
            <div className="event-feed">
              {[...events].reverse().slice(0, 12).map((evt) => (
                <div key={evt.eventId} className="event-item">
                  <div className="event-item-top">
                    <span className="event-name">{evt.eventType}</span>
                    <span className="event-time">
                      {new Date(evt.occurredAt).toLocaleTimeString()}
                    </span>
                  </div>
                  <div className="node-tag-meta" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '8px' }}>
                    <span>
                      {evt.aggregateType} · {String(evt.payload?.stepKey ?? evt.aggregateId.slice(0, 8))}
                    </span>
                    <span
                      style={{
                        fontSize: '10px',
                        padding: '1px 6px',
                        borderRadius: '999px',
                        background:
                          evt.outboxStatus === 'PUBLISHED'
                            ? 'rgba(16, 185, 129, 0.14)'
                            : 'rgba(148, 163, 184, 0.18)',
                        color: evt.outboxStatus === 'PUBLISHED' ? '#047857' : '#475569',
                      }}
                    >
                      outbox:{evt.outboxStatus}
                    </span>
                  </div>
                </div>
              ))}
            </div>
          </div>
        </div>
      </aside>

      {showRegisterModal && (
        <div
          style={{
            position: 'fixed',
            inset: 0,
            background: 'rgba(15, 23, 42, 0.28)',
            backdropFilter: 'blur(6px)',
            display: 'grid',
            placeItems: 'center',
            pointerEvents: 'auto',
            zIndex: 50,
            padding: '20px',
          }}
        >
          <div
            className="bento-glass"
            style={{
              width: 'min(560px, 95vw)',
              padding: '20px',
              display: 'flex',
              flexDirection: 'column',
              gap: '12px',
            }}
          >
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <div>
                <div className="tile-label" style={{ color: 'var(--ink-muted)' }}>
                  POST /api/workflows
                </div>
                <div style={{ fontSize: '16px', fontWeight: 700, marginTop: '2px' }}>
                  Register Custom DAG Definition
                </div>
              </div>
              <button
                type="button"
                className="pill-btn"
                onClick={() => setShowRegisterModal(false)}
              >
                Close
              </button>
            </div>

            {modalError && (
              <div
                style={{
                  fontSize: '11.5px',
                  color: '#991b1b',
                  background: 'rgba(254, 242, 242, 0.94)',
                  border: '1px solid rgba(252, 165, 165, 0.8)',
                  padding: '8px 10px',
                  borderRadius: '10px',
                }}
              >
                {modalError}
              </div>
            )}

            <div style={{ display: 'flex', gap: '6px', flexWrap: 'wrap' }}>
              <button
                type="button"
                className="pill-btn"
                style={{ fontSize: '11px', padding: '5px 10px' }}
                onClick={() => loadCustomPreset('order')}
              >
                Order Diamond Preset
              </button>
              <button
                type="button"
                className="pill-btn"
                style={{ fontSize: '11px', padding: '5px 10px' }}
                onClick={() => loadCustomPreset('utility')}
              >
                Echo + Delay + Webhook Preset
              </button>
            </div>

            <textarea
              value={workflowJsonText}
              onChange={(e) => setWorkflowJsonText(e.target.value)}
              spellCheck={false}
              style={{
                width: '100%',
                height: '280px',
                borderRadius: '14px',
                border: '1px solid rgba(203, 213, 225, 0.85)',
                background: 'rgba(248, 250, 252, 0.92)',
                padding: '12px',
                fontFamily: 'var(--mono)',
                fontSize: '11.5px',
                color: '#0f172a',
                resize: 'vertical',
              }}
            />

            <div style={{ display: 'flex', justifyContent: 'flex-end', gap: '8px' }}>
              <button
                type="button"
                className="pill-btn"
                onClick={() => setShowRegisterModal(false)}
              >
                Cancel
              </button>
              <button
                type="button"
                className="pill-btn primary"
                onClick={() => void handleCustomWorkflowSubmit()}
                disabled={submittingWorkflow}
              >
                {submittingWorkflow ? 'Validating DAG...' : 'Validate & Register'}
              </button>
            </div>
          </div>
        </div>
      )}
      {showSchedulesModal && (
        <div
          style={{
            position: 'fixed',
            inset: 0,
            background: 'rgba(15, 23, 42, 0.28)',
            backdropFilter: 'blur(6px)',
            display: 'grid',
            placeItems: 'center',
            pointerEvents: 'auto',
            zIndex: 50,
            padding: '20px',
          }}
        >
          <div
            className="bento-glass"
            style={{
              width: 'min(580px, 95vw)',
              maxHeight: '85vh',
              overflowY: 'auto',
              padding: '20px',
              display: 'flex',
              flexDirection: 'column',
              gap: '12px',
            }}
          >
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <div>
                <div className="tile-label" style={{ color: 'var(--ink-muted)' }}>
                  Cron & Delayed Triggers · {workflow.name}
                </div>
                <div style={{ fontSize: '16px', fontWeight: 700, marginTop: '2px' }}>
                  Workflow Schedules ({liveSchedules.length})
                </div>
              </div>
              <button
                type="button"
                className="pill-btn"
                onClick={() => setShowSchedulesModal(false)}
              >
                Close
              </button>
            </div>

            {schedError && (
              <div
                style={{
                  fontSize: '11.5px',
                  color: '#991b1b',
                  background: 'rgba(254, 242, 242, 0.94)',
                  border: '1px solid rgba(252, 165, 165, 0.8)',
                  padding: '8px 10px',
                  borderRadius: '10px',
                }}
              >
                {schedError}
              </div>
            )}

            <div className="segmented-control" style={{ maxWidth: '220px' }}>
              <button
                type="button"
                className={`seg-btn ${schedType === 'CRON' ? 'active' : ''}`}
                onClick={() => setSchedType('CRON')}
              >
                CRON
              </button>
              <button
                type="button"
                className={`seg-btn ${schedType === 'DELAYED' ? 'active' : ''}`}
                onClick={() => setSchedType('DELAYED')}
              >
                DELAYED (s)
              </button>
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: '1.2fr 1fr 0.8fr auto', gap: '6px' }}>
              <input
                className="live-select"
                value={schedName}
                onChange={(e) => setSchedName(e.target.value)}
                placeholder="Schedule name"
              />
              {schedType === 'CRON' ? (
                <input
                  className="live-select"
                  value={schedCron}
                  onChange={(e) => setSchedCron(e.target.value)}
                  placeholder="*/5 * * * *"
                />
              ) : (
                <input
                  type="number"
                  min={1}
                  className="live-select"
                  value={schedDelaySeconds}
                  onChange={(e) => setSchedDelaySeconds(e.target.value)}
                  placeholder="Delay (seconds)"
                />
              )}
              <input
                className="live-select"
                value={schedZone}
                onChange={(e) => setSchedZone(e.target.value)}
                placeholder="UTC"
              />
              <button
                type="button"
                className="pill-btn primary"
                onClick={() => void handleScheduleCreate()}
                disabled={submittingSched}
              >
                <Plus size={13} /> Add
              </button>
            </div>

            <div className="event-feed">
              {liveSchedules.length === 0 ? (
                <div className="node-tag-meta" style={{ padding: '10px 2px' }}>
                  No schedules registered yet.
                </div>
              ) : (
                liveSchedules.map((sch) => (
                  <div key={sch.id} className="event-item">
                    <div className="event-item-top">
                      <span className="event-name">
                        {sch.name} · {sch.cronExpression ?? sch.scheduleType} ({sch.zoneId})
                      </span>
                      <div style={{ display: 'flex', gap: '6px', alignItems: 'center' }}>
                        <span className="event-time">{sch.status}</span>
                        {sch.status !== 'COMPLETED' && (
                          <button
                            type="button"
                            className="pill-btn"
                            style={{ padding: '4px 9px', fontSize: '11px' }}
                            onClick={() => void onToggleSchedule(sch)}
                          >
                            {sch.status === 'ACTIVE' ? 'Pause' : 'Resume'}
                          </button>
                        )}
                      </div>
                    </div>
                    <div className="node-tag-meta">
                      fires={sch.fireCount} · next=
                      {sch.nextFireAt ? new Date(sch.nextFireAt).toLocaleTimeString() : 'none'}
                      {sch.lastRunId ? ` · lastRun=${sch.lastRunId.slice(0, 8)}` : ''}
                    </div>
                  </div>
                ))
              )}
            </div>
          </div>
        </div>
      )}
      {showWorkersModal && (
        <div
          style={{
            position: 'fixed',
            inset: 0,
            background: 'rgba(15, 23, 42, 0.28)',
            backdropFilter: 'blur(6px)',
            display: 'grid',
            placeItems: 'center',
            pointerEvents: 'auto',
            zIndex: 50,
            padding: '20px',
          }}
        >
          <div
            className="bento-glass"
            style={{
              width: 'min(600px, 95vw)',
              maxHeight: '85vh',
              overflowY: 'auto',
              padding: '20px',
              display: 'flex',
              flexDirection: 'column',
              gap: '12px',
            }}
          >
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <div>
                <div className="tile-label" style={{ color: 'var(--ink-muted)' }}>
                  GET /api/workers
                </div>
                <div style={{ fontSize: '16px', fontWeight: 700, marginTop: '2px', display: 'flex', alignItems: 'center', gap: '8px' }}>
                  <Server size={16} color="#2563eb" />
                  Registered Worker Fleet ({liveWorkers.length})
                </div>
              </div>
              <button
                type="button"
                className="pill-btn"
                onClick={() => setShowWorkersModal(false)}
              >
                Close
              </button>
            </div>

            <div className="event-feed">
              {liveWorkers.length === 0 ? (
                <div className="node-tag-meta" style={{ padding: '10px 2px' }}>
                  No worker instances have registered yet. Start <code>sutra-worker</code> to poll tasks.
                </div>
              ) : (
                liveWorkers.map((worker) => (
                  <div key={worker.id} className="event-item">
                    <div className="event-item-top">
                      <span className="event-name">
                        {worker.workerName} · {worker.host ?? 'unknown-host'}
                      </span>
                      <span
                        className="status-badge"
                        style={{
                          background:
                            worker.status === 'ACTIVE'
                              ? 'rgba(16, 185, 129, 0.14)'
                              : 'rgba(148, 163, 184, 0.2)',
                          color: worker.status === 'ACTIVE' ? '#047857' : '#475569',
                        }}
                      >
                        {worker.status}
                      </span>
                    </div>
                    <div className="node-tag-meta">
                      concurrency={worker.maxConcurrency} · lastHeartbeat=
                      {new Date(worker.lastHeartbeatAt).toLocaleTimeString()}
                    </div>
                    <div style={{ display: 'flex', gap: '5px', flexWrap: 'wrap', marginTop: '6px' }}>
                      {worker.supportedTaskTypes.map((taskType) => (
                        <span key={taskType} className="node-tag-meta" style={{ padding: '2px 7px', borderRadius: '999px', background: 'rgba(37, 99, 235, 0.08)', color: '#1d4ed8' }}>
                          {taskType}
                        </span>
                      ))}
                    </div>
                  </div>
                ))
              )}
            </div>
          </div>
        </div>
      )}
      {showRunModal && (
        <div
          style={{
            position: 'fixed',
            inset: 0,
            background: 'rgba(15, 23, 42, 0.28)',
            backdropFilter: 'blur(6px)',
            display: 'grid',
            placeItems: 'center',
            pointerEvents: 'auto',
            zIndex: 50,
            padding: '20px',
          }}
        >
          <div
            className="bento-glass"
            style={{
              width: 'min(540px, 95vw)',
              padding: '20px',
              display: 'flex',
              flexDirection: 'column',
              gap: '12px',
            }}
          >
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <div>
                <div className="tile-label" style={{ color: 'var(--ink-muted)' }}>
                  POST /api/workflows/{workflow.id.slice(0, 8)}/runs
                </div>
                <div style={{ fontSize: '16px', fontWeight: 700, marginTop: '2px' }}>
                  Start Run with Input Payload · {workflow.name}
                </div>
              </div>
              <button
                type="button"
                className="pill-btn"
                onClick={() => setShowRunModal(false)}
              >
                Close
              </button>
            </div>

            {runModalError && (
              <div
                style={{
                  fontSize: '11.5px',
                  color: '#991b1b',
                  background: 'rgba(254, 242, 242, 0.94)',
                  border: '1px solid rgba(252, 165, 165, 0.8)',
                  padding: '8px 10px',
                  borderRadius: '10px',
                }}
              >
                {runModalError}
              </div>
            )}

            <div style={{ display: 'flex', gap: '6px', flexWrap: 'wrap' }}>
              <button
                type="button"
                className="pill-btn"
                style={{ fontSize: '11px', padding: '5px 10px' }}
                onClick={() => loadRunPreset('standard')}
              >
                Standard Order
              </button>
              <button
                type="button"
                className="pill-btn"
                style={{ fontSize: '11px', padding: '5px 10px' }}
                onClick={() => loadRunPreset('fault')}
              >
                Fault Injection (fraud-check)
              </button>
              <button
                type="button"
                className="pill-btn"
                style={{ fontSize: '11px', padding: '5px 10px' }}
                onClick={() => loadRunPreset('slow')}
              >
                Slow Step (1200ms)
              </button>
            </div>

            <input
              className="live-select"
              value={runIdempotencyKey}
              onChange={(e) => setRunIdempotencyKey(e.target.value)}
              placeholder="Optional Idempotency-Key header (leave blank for none)"
            />

            <textarea
              value={runInputJsonText}
              onChange={(e) => setRunInputJsonText(e.target.value)}
              spellCheck={false}
              style={{
                width: '100%',
                height: '200px',
                borderRadius: '14px',
                border: '1px solid rgba(203, 213, 225, 0.85)',
                background: 'rgba(248, 250, 252, 0.92)',
                padding: '12px',
                fontFamily: 'var(--mono)',
                fontSize: '11.5px',
                color: '#0f172a',
                resize: 'vertical',
              }}
            />

            <div style={{ display: 'flex', justifyContent: 'flex-end', gap: '8px' }}>
              <button
                type="button"
                className="pill-btn"
                onClick={() => setShowRunModal(false)}
              >
                Cancel
              </button>
              <button
                type="button"
                className="pill-btn primary"
                onClick={() => void handleCustomRunSubmit()}
                disabled={submittingRun}
              >
                {submittingRun ? 'Starting Run...' : 'Launch Run'}
              </button>
            </div>
          </div>
        </div>
      )}
      {showKeyModal && (
        <div
          style={{
            position: 'fixed',
            inset: 0,
            background: 'rgba(15, 23, 42, 0.28)',
            backdropFilter: 'blur(6px)',
            display: 'grid',
            placeItems: 'center',
            pointerEvents: 'auto',
            zIndex: 50,
            padding: '20px',
          }}
        >
          <div
            className="bento-glass"
            style={{
              width: 'min(420px, 95vw)',
              padding: '20px',
              display: 'flex',
              flexDirection: 'column',
              gap: '12px',
            }}
          >
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
              <div>
                <div className="tile-label" style={{ color: 'var(--ink-muted)' }}>
                  Optional Auth Header
                </div>
                <div style={{ fontSize: '16px', fontWeight: 700, marginTop: '2px' }}>
                  Control Plane API Key
                </div>
              </div>
              <button
                type="button"
                className="pill-btn"
                onClick={() => setShowKeyModal(false)}
              >
                Close
              </button>
            </div>

            <div className="node-tag-meta">
              Sign in with username/password (<code>/api/v1/auth/login</code>) or enter an{' '}
              <code>X-Sutra-Api-Key</code> / Bearer JWT. Role is derived strictly from your
              server-verified credential.
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '8px' }}>
              <input
                type="text"
                className="live-select"
                value={usernameDraft}
                onChange={(e) => setUsernameDraft(e.target.value)}
                placeholder="Username (for JWT sign-in)"
              />
              <input
                type="password"
                className="live-select"
                value={passwordDraft}
                onChange={(e) => setPasswordDraft(e.target.value)}
                placeholder="Password"
              />
            </div>

            <div style={{ display: 'flex', justifyContent: 'flex-end' }}>
              <button
                type="button"
                className="pill-btn"
                disabled={authSubmitting || !usernameDraft.trim() || !passwordDraft}
                onClick={handlePasswordSignIn}
              >
                {authSubmitting ? 'Signing in...' : 'Sign In (JWT)'}
              </button>
            </div>

            {authError && (
              <div style={{ fontSize: '12px', color: '#dc2626', fontWeight: 600 }}>{authError}</div>
            )}

            <input
              type="password"
              className="live-select"
              value={apiKeyDraft}
              onChange={(e) => setApiKeyDraft(e.target.value)}
              placeholder="X-Sutra-Api-Key or Bearer JWT"
            />
            <input
              type="text"
              className="live-select"
              value={tenantIdDraft}
              onChange={(e) => setTenantIdDraft(e.target.value)}
              placeholder="Tenant ID (default)"
            />

            <div style={{ display: 'flex', justifyContent: 'flex-end', gap: '8px' }}>
              <button
                type="button"
                className="pill-btn"
                onClick={() => setShowKeyModal(false)}
              >
                Cancel
              </button>
              <button
                type="button"
                className="pill-btn primary"
                onClick={handleSaveApiKey}
              >
                Save Key
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};

import React, { useCallback, useEffect, useState } from 'react';
import { sutraApiClient } from './api/sutraClient';
import { BentoHud } from './components/BentoHud';
import { SceneTheme, SutraTopologyStage } from './scene/SutraTopologyStage';
import {
  applyCancelToSimulation,
  applyManualRetryToSimulation,
  createInitialSimulation,
  DEMO_ORDER_WORKFLOW,
  SimulationState,
  stepSimulation,
} from './simulation/orderWorkflowEngine';
import {
  ControlPlaneMode,
  CreateSchedulePayload,
  ExecutionEventResponse,
  RunStatus,
  ScheduleResponse,
  SimulationScenarioId,
  WorkflowResponse,
  WorkflowRunResponse,
  WorkerResponse,
} from './types/sutra';

export const App: React.FC = () => {
  const [mode, setMode] = useState<ControlPlaneMode>('demo');
  const [scenario, setScenario] = useState<SimulationScenarioId>('happy');
  const [runSeed, setRunSeed] = useState<number>(1);
  const [isPlaying, setIsPlaying] = useState<boolean>(true);
  const [simState, setSimState] = useState<SimulationState>(() =>
    createInitialSimulation('happy', 1)
  );

  const [liveWorkflows, setLiveWorkflows] = useState<WorkflowResponse[]>([]);
  const [liveRuns, setLiveRuns] = useState<WorkflowRunResponse[]>([]);
  const [liveWorkers, setLiveWorkers] = useState<WorkerResponse[]>([]);
  const [liveSchedules, setLiveSchedules] = useState<ScheduleResponse[]>([]);
  const [outboxPendingCount, setOutboxPendingCount] = useState<number>(0);
  const [runStatusFilter, setRunStatusFilter] = useState<'ALL' | RunStatus>('ALL');
  const [activeWorkflow, setActiveWorkflow] = useState<WorkflowResponse>(DEMO_ORDER_WORKFLOW);
  const [activeLiveRun, setActiveLiveRun] = useState<WorkflowRunResponse | null>(null);
  const [liveEvents, setLiveEvents] = useState<ExecutionEventResponse[]>([]);
  const [apiError, setApiError] = useState<string | null>(null);

  const [selectedStepKey, setSelectedStepKey] = useState<string | null>('validate-payment');
  const [resetCameraSignal, setResetCameraSignal] = useState<number>(0);
  const [focusCameraSignal, setFocusCameraSignal] = useState<number>(0);
  const [autoOrbit, setAutoOrbit] = useState<boolean>(false);
  const [sceneTheme, setSceneTheme] = useState<SceneTheme>('studio');
  const [simSpeed, setSimSpeed] = useState<0.5 | 1 | 2>(1);

  // Advance Demo simulation cleanly according to selected playback speed
  useEffect(() => {
    if (mode !== 'demo' || !isPlaying) {
      return;
    }
    const intervalMs = Math.round(1150 / simSpeed);
    const timer = window.setInterval(() => {
      setSimState((prev) => stepSimulation(prev));
    }, intervalMs);
    return () => window.clearInterval(timer);
  }, [mode, isPlaying, simSpeed]);

  // Global keyboard shortcuts for 3D viewport & simulation controls
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      if (
        target &&
        (target.tagName === 'INPUT' ||
          target.tagName === 'TEXTAREA' ||
          target.tagName === 'SELECT' ||
          target.isContentEditable)
      ) {
        return;
      }
      if (e.metaKey || e.ctrlKey || e.altKey) {
        return;
      }
      const key = e.key.toLowerCase();
      if (key === ' ') {
        if (mode === 'demo') {
          e.preventDefault();
          setIsPlaying((p) => !p);
        }
      } else if (key === 'r') {
        setResetCameraSignal((n) => n + 1);
      } else if (key === 'f') {
        setFocusCameraSignal((n) => n + 1);
      } else if (key === 'o') {
        setAutoOrbit((v) => !v);
      } else if (key === 't') {
        setSceneTheme((t) => (t === 'studio' ? 'unreal' : 'studio'));
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [mode]);

  const loadLiveState = useCallback(async (preferredRunId?: string) => {
    try {
      const [workflows, runs, workers, schedules, outboxStats] = await Promise.all([
        sutraApiClient.listWorkflows(),
        sutraApiClient.listRuns(runStatusFilter),
        sutraApiClient.listWorkers(),
        sutraApiClient.listSchedules(),
        sutraApiClient.getOutboxStats().catch(() => ({ pendingCount: 0 })),
      ]);
      setLiveWorkflows(workflows);
      setLiveRuns(runs);
      setLiveWorkers(workers);
      setLiveSchedules(schedules);
      setOutboxPendingCount(outboxStats.pendingCount);
      setApiError(null);

      const targetRun =
        (preferredRunId ? runs.find((r) => r.id === preferredRunId) : undefined) ?? runs[0] ?? null;

      if (targetRun) {
        setActiveLiveRun(targetRun);
        const matchingWf = workflows.find((w) => w.id === targetRun.workflowId);
        if (matchingWf) {
          setActiveWorkflow(matchingWf);
        } else {
          const wf = await sutraApiClient.getWorkflow(targetRun.workflowId);
          setActiveWorkflow(wf);
        }
        const evts = await sutraApiClient.listRunEvents(targetRun.id);
        setLiveEvents(evts);
      } else if (workflows[0]) {
        setActiveWorkflow(workflows[0]);
        setActiveLiveRun(null);
        setLiveEvents([]);
      }
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Unable to reach sutra-api on localhost:8080';
      setApiError(msg);
    }
  }, [runStatusFilter]);

  // Poll control-plane lists in Live API mode
  useEffect(() => {
    if (mode !== 'live') {
      return;
    }
    void loadLiveState(activeLiveRun?.id);
    const timer = window.setInterval(() => {
      void loadLiveState(activeLiveRun?.id);
    }, 2500);
    return () => window.clearInterval(timer);
  }, [mode, loadLiveState, activeLiveRun?.id]);

  // Subscribe to SSE run-snapshot stream for instant 3D state transitions in Live API mode
  useEffect(() => {
    if (mode !== 'live' || !activeLiveRun?.id) {
      return;
    }
    const runId = activeLiveRun.id;
    const source = new EventSource(`/api/runs/${runId}/stream`);
    const handleSnapshot = (event: MessageEvent<string>) => {
      try {
        const snapshot = JSON.parse(event.data) as {
          run: WorkflowRunResponse;
          events: ExecutionEventResponse[];
        };
        if (snapshot.run?.id === runId) {
          setActiveLiveRun(snapshot.run);
          setLiveEvents(snapshot.events ?? []);
        }
      } catch {
        // Ignore malformed SSE frame
      }
    };
    source.addEventListener('run-snapshot', handleSnapshot as EventListener);
    return () => {
      source.removeEventListener('run-snapshot', handleSnapshot as EventListener);
      source.close();
    };
  }, [mode, activeLiveRun?.id]);

  const currentWorkflow = mode === 'demo' ? DEMO_ORDER_WORKFLOW : activeWorkflow;
  const currentRun =
    mode === 'demo'
      ? simState.run
      : activeLiveRun ?? createInitialSimulation('happy', 0).run;
  const currentEvents = mode === 'demo' ? simState.events : liveEvents;
  const selectedTask =
    currentRun.tasks.find((t) => t.stepKey === selectedStepKey) ?? currentRun.tasks[0] ?? null;

  const handleScenarioChange = (nextScenario: SimulationScenarioId) => {
    const nextSeed = runSeed + 1;
    setScenario(nextScenario);
    setRunSeed(nextSeed);
    setSimState(createInitialSimulation(nextScenario, nextSeed));
    setIsPlaying(true);
    setSelectedStepKey('validate-payment');
  };

  const handleStartRun = async (
    customPayload?: Record<string, unknown>,
    idempotencyKey?: string
  ) => {
    if (mode === 'demo') {
      const nextSeed = runSeed + 1;
      setRunSeed(nextSeed);
      setSimState(createInitialSimulation(scenario, nextSeed));
      setIsPlaying(true);
      return;
    }
    try {
      const payload = customPayload ?? {
        orderId: `ord-${Date.now().toString().slice(-4)}`,
        amountCents: 14900,
      };
      const created = await sutraApiClient.startRun(
        currentWorkflow.id,
        payload,
        idempotencyKey?.trim() || undefined
      );
      await loadLiveState(created.id);
    } catch (err) {
      setApiError(err instanceof Error ? err.message : 'Failed to start workflow run');
    }
  };

  const handleRetryTask = async (taskId: string) => {
    if (mode === 'demo') {
      setSimState((prev) => applyManualRetryToSimulation(prev, taskId));
      setIsPlaying(true);
      return;
    }
    try {
      await sutraApiClient.retryTask(taskId);
      await loadLiveState(currentRun.id);
    } catch (err) {
      setApiError(err instanceof Error ? err.message : 'Failed to retry task');
    }
  };

  const handleCancelRun = async () => {
    if (mode === 'demo') {
      setSimState((prev) => applyCancelToSimulation(prev));
      return;
    }
    try {
      await sutraApiClient.cancelRun(currentRun.id);
      await loadLiveState(currentRun.id);
    } catch (err) {
      setApiError(err instanceof Error ? err.message : 'Failed to cancel run');
    }
  };

  const handleCompensateRun = async () => {
    if (mode !== 'live') {
      return;
    }
    try {
      const compRun = await sutraApiClient.compensateRun(currentRun.id);
      await loadLiveState(compRun.id);
    } catch (err) {
      setApiError(err instanceof Error ? err.message : 'Failed to start Saga compensation');
    }
  };

  const handleSeedOrderWorkflow = async () => {
    try {
      const created = await sutraApiClient.registerOrderWorkflowTemplate();
      setActiveWorkflow(created);
      await loadLiveState();
    } catch (err) {
      setApiError(err instanceof Error ? err.message : 'Failed to register Order workflow');
    }
  };

  const handleRegisterCustomWorkflow = async (definition: unknown) => {
    const created = await sutraApiClient.registerWorkflow(definition);
    setActiveWorkflow(created);
    await loadLiveState();
  };

  const handleArchiveWorkflow = async (workflowId: string) => {
    try {
      const archived = await sutraApiClient.archiveWorkflow(workflowId);
      setActiveWorkflow(archived);
      await loadLiveState(activeLiveRun?.id);
    } catch (err) {
      setApiError(err instanceof Error ? err.message : 'Failed to archive workflow');
    }
  };

  const handleCreateSchedule = async (workflowId: string, payload: CreateSchedulePayload) => {
    await sutraApiClient.createSchedule(workflowId, payload);
    await loadLiveState(activeLiveRun?.id);
  };

  const handleToggleSchedule = async (schedule: ScheduleResponse) => {
    if (schedule.status === 'ACTIVE') {
      await sutraApiClient.pauseSchedule(schedule.id);
    } else if (schedule.status === 'PAUSED') {
      await sutraApiClient.resumeSchedule(schedule.id);
    }
    await loadLiveState(activeLiveRun?.id);
  };

  const handleRelayOutbox = async (): Promise<number> => {
    const result = await sutraApiClient.relayOutbox(50);
    setOutboxPendingCount(result.remainingPendingCount);
    await loadLiveState(activeLiveRun?.id);
    return result.relayedCount;
  };

  return (
    <div className={`app-shell ${sceneTheme === 'unreal' ? 'theme-unreal' : ''}`}>
      <SutraTopologyStage
        workflow={currentWorkflow}
        tasks={currentRun.tasks}
        selectedStepKey={selectedTask?.stepKey ?? selectedStepKey}
        onSelectStep={setSelectedStepKey}
        resetCameraSignal={resetCameraSignal}
        focusCameraSignal={focusCameraSignal}
        autoOrbit={autoOrbit}
        sceneTheme={sceneTheme}
      />

      <BentoHud
        mode={mode}
        onModeChange={setMode}
        scenario={scenario}
        onScenarioChange={handleScenarioChange}
        isPlaying={isPlaying}
        onTogglePlay={() => setIsPlaying((p) => !p)}
        simSpeed={simSpeed}
        onCycleSimSpeed={() =>
          setSimSpeed((s) => (s === 1 ? 2 : s === 2 ? 0.5 : 1))
        }
        workflow={currentWorkflow}
        liveWorkflows={liveWorkflows}
        liveRuns={liveRuns}
        liveWorkers={liveWorkers}
        liveSchedules={liveSchedules}
        onSelectLiveWorkflow={(workflowId) => {
          const found = liveWorkflows.find((w) => w.id === workflowId);
          if (found) setActiveWorkflow(found);
        }}
        onSelectLiveRun={(runId) => {
          void loadLiveState(runId);
        }}
        onSeedOrderWorkflow={handleSeedOrderWorkflow}
        onRegisterCustomWorkflow={handleRegisterCustomWorkflow}
        onArchiveWorkflow={handleArchiveWorkflow}
        onCreateSchedule={handleCreateSchedule}
        onToggleSchedule={handleToggleSchedule}
        outboxPendingCount={outboxPendingCount}
        onRelayOutbox={handleRelayOutbox}
        runStatusFilter={runStatusFilter}
        onRunStatusFilterChange={setRunStatusFilter}
        run={currentRun}
        events={currentEvents}
        selectedTask={selectedTask}
        onStartRun={handleStartRun}
        onRetryTask={handleRetryTask}
        onCancelRun={handleCancelRun}
        onCompensateRun={handleCompensateRun}
        onResetCamera={() => setResetCameraSignal((n) => n + 1)}
        onFocusSelectedNode={() => setFocusCameraSignal((n) => n + 1)}
        autoOrbit={autoOrbit}
        onToggleAutoOrbit={() => setAutoOrbit((v) => !v)}
        onRefreshLive={() => void loadLiveState(activeLiveRun?.id)}
        sceneTheme={sceneTheme}
        onToggleSceneTheme={() => setSceneTheme((t) => (t === 'studio' ? 'unreal' : 'studio'))}
        apiError={apiError}
      />
    </div>
  );
};

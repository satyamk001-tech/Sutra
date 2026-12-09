import React, { useCallback, useEffect, useState } from 'react';
import { sutraApiClient } from './api/sutraClient';
import { BentoHud } from './components/BentoHud';
import { SutraTopologyStage } from './scene/SutraTopologyStage';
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
  ExecutionEventResponse,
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
  const [activeWorkflow, setActiveWorkflow] = useState<WorkflowResponse>(DEMO_ORDER_WORKFLOW);
  const [activeLiveRun, setActiveLiveRun] = useState<WorkflowRunResponse | null>(null);
  const [liveEvents, setLiveEvents] = useState<ExecutionEventResponse[]>([]);
  const [apiError, setApiError] = useState<string | null>(null);

  const [selectedStepKey, setSelectedStepKey] = useState<string | null>('validate-payment');
  const [resetCameraSignal, setResetCameraSignal] = useState<number>(0);

  // Advance Demo simulation cleanly every 1.15s while playing
  useEffect(() => {
    if (mode !== 'demo' || !isPlaying) {
      return;
    }
    const timer = window.setInterval(() => {
      setSimState((prev) => stepSimulation(prev));
    }, 1150);
    return () => window.clearInterval(timer);
  }, [mode, isPlaying]);

  const loadLiveState = useCallback(async (preferredRunId?: string) => {
    try {
      const [workflows, runs, workers] = await Promise.all([
        sutraApiClient.listWorkflows(),
        sutraApiClient.listRuns(),
        sutraApiClient.listWorkers(),
      ]);
      setLiveWorkflows(workflows);
      setLiveRuns(runs);
      setLiveWorkers(workers);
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
  }, []);

  // Poll Live API every 1s when Live mode is active
  useEffect(() => {
    if (mode !== 'live') {
      return;
    }
    void loadLiveState(activeLiveRun?.id);
    const timer = window.setInterval(() => {
      void loadLiveState(activeLiveRun?.id);
    }, 1200);
    return () => window.clearInterval(timer);
  }, [mode, loadLiveState, activeLiveRun?.id]);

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

  const handleStartRun = async () => {
    if (mode === 'demo') {
      const nextSeed = runSeed + 1;
      setRunSeed(nextSeed);
      setSimState(createInitialSimulation(scenario, nextSeed));
      setIsPlaying(true);
      return;
    }
    try {
      const created = await sutraApiClient.startRun(currentWorkflow.id, {
        orderId: `ord-${Date.now().toString().slice(-4)}`,
        amountCents: 14900,
      });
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

  return (
    <div className="app-shell">
      <SutraTopologyStage
        workflow={currentWorkflow}
        tasks={currentRun.tasks}
        selectedStepKey={selectedTask?.stepKey ?? selectedStepKey}
        onSelectStep={setSelectedStepKey}
        resetCameraSignal={resetCameraSignal}
      />

      <BentoHud
        mode={mode}
        onModeChange={setMode}
        scenario={scenario}
        onScenarioChange={handleScenarioChange}
        isPlaying={isPlaying}
        onTogglePlay={() => setIsPlaying((p) => !p)}
        workflow={currentWorkflow}
        liveWorkflows={liveWorkflows}
        liveRuns={liveRuns}
        liveWorkers={liveWorkers}
        onSelectLiveWorkflow={(workflowId) => {
          const found = liveWorkflows.find((w) => w.id === workflowId);
          if (found) setActiveWorkflow(found);
        }}
        onSelectLiveRun={(runId) => {
          void loadLiveState(runId);
        }}
        onSeedOrderWorkflow={handleSeedOrderWorkflow}
        onRegisterCustomWorkflow={handleRegisterCustomWorkflow}
        run={currentRun}
        events={currentEvents}
        selectedTask={selectedTask}
        onStartRun={handleStartRun}
        onRetryTask={handleRetryTask}
        onCancelRun={handleCancelRun}
        onResetCamera={() => setResetCameraSignal((n) => n + 1)}
        onRefreshLive={() => void loadLiveState(activeLiveRun?.id)}
        apiError={apiError}
      />
    </div>
  );
};

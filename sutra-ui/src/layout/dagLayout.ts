import { WorkflowResponse } from '../types/sutra';

export interface PositionedDagNode {
  stepKey: string;
  name: string;
  taskType: string;
  layer: number;
  x: number;
  z: number;
}

export interface PositionedDagEdge {
  fromStepKey: string;
  toStepKey: string;
}

export interface DagSceneLayout {
  nodes: PositionedDagNode[];
  edges: PositionedDagEdge[];
}

/**
 * Computes symmetric 3D isometric layer coordinates via Kahn longest-path layering.
 */
export function computeDagLayout(workflow: WorkflowResponse): DagSceneLayout {
  const stepKeys = workflow.steps.map((s) => s.stepKey);
  const childrenByParent = new Map<string, string[]>();
  const inDegree = new Map<string, number>();

  for (const key of stepKeys) {
    childrenByParent.set(key, []);
    inDegree.set(key, 0);
  }

  for (const edge of workflow.edges) {
    const children = childrenByParent.get(edge.fromStepKey);
    if (children && inDegree.has(edge.toStepKey)) {
      children.push(edge.toStepKey);
      inDegree.set(edge.toStepKey, (inDegree.get(edge.toStepKey) ?? 0) + 1);
    }
  }

  const layerByKey = new Map<string, number>();
  const queue: string[] = [];
  for (const key of stepKeys) {
    if ((inDegree.get(key) ?? 0) === 0) {
      layerByKey.set(key, 0);
      queue.push(key);
    }
  }

  while (queue.length > 0) {
    const current = queue.shift()!;
    const currentLayer = layerByKey.get(current) ?? 0;
    for (const child of childrenByParent.get(current) ?? []) {
      layerByKey.set(child, Math.max(layerByKey.get(child) ?? 0, currentLayer + 1));
      const rem = (inDegree.get(child) ?? 1) - 1;
      inDegree.set(child, rem);
      if (rem === 0) {
        queue.push(child);
      }
    }
  }

  const nodesByLayer = new Map<number, typeof workflow.steps>();
  let maxLayer = 0;
  for (const step of workflow.steps) {
    const layer = layerByKey.get(step.stepKey) ?? 0;
    maxLayer = Math.max(maxLayer, layer);
    const list = nodesByLayer.get(layer) ?? [];
    list.push(step);
    nodesByLayer.set(layer, list);
  }

  const layerSpacing = 5.4;
  const laneSpacing = 5.4;
  const xOffset = (maxLayer * layerSpacing) / 2;

  const nodes: PositionedDagNode[] = [];
  for (const [layer, stepsInLayer] of nodesByLayer.entries()) {
    const laneOffset = ((stepsInLayer.length - 1) * laneSpacing) / 2;
    stepsInLayer.forEach((step, idx) => {
      nodes.push({
        stepKey: step.stepKey,
        name: step.name,
        taskType: step.taskType,
        layer,
        x: layer * layerSpacing - xOffset,
        z: idx * laneSpacing - laneOffset,
      });
    });
  }

  const edges: PositionedDagEdge[] = workflow.edges.map((e) => ({
    fromStepKey: e.fromStepKey,
    toStepKey: e.toStepKey,
  }));

  return { nodes, edges };
}

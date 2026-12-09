import React, { useEffect, useRef } from 'react';
import * as THREE from 'three';
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';
import { computeDagLayout } from '../layout/dagLayout';
import { TaskStatus, TaskSummaryResponse, WorkflowResponse } from '../types/sutra';

interface SutraTopologyStageProps {
  workflow: WorkflowResponse;
  tasks: TaskSummaryResponse[];
  selectedStepKey: string | null;
  onSelectStep: (stepKey: string) => void;
  resetCameraSignal: number;
}

const STATUS_COLORS: Record<TaskStatus, number> = {
  PENDING: 0x94a3b8,
  READY: 0x0ea5e9,
  RUNNING: 0x2563eb,
  RETRY_SCHEDULED: 0xf59e0b,
  SUCCEEDED: 0x10b981,
  FAILED: 0xef4444,
  UPSTREAM_FAILED: 0xf87171,
  CANCELLED: 0x64748b,
};

const STATUS_HEX: Record<TaskStatus, string> = {
  PENDING: '#94a3b8',
  READY: '#0ea5e9',
  RUNNING: '#2563eb',
  RETRY_SCHEDULED: '#f59e0b',
  SUCCEEDED: '#10b981',
  FAILED: '#ef4444',
  UPSTREAM_FAILED: '#f87171',
  CANCELLED: '#64748b',
};

interface NodeRig {
  stepKey: string;
  group: THREE.Group;
  hitMesh: THREE.Mesh;
  coreMesh: THREE.Mesh;
  ringA: THREE.Mesh;
  ringB: THREE.Mesh;
  beaconMesh: THREE.Mesh;
  selectionRing: THREE.Mesh;
  anchorWorld: THREE.Vector3;
  targetLift: number;
  currentLift: number;
}

interface ConduitRig {
  fromStepKey: string;
  toStepKey: string;
  curve: THREE.CatmullRomCurve3;
  railMaterials: THREE.MeshStandardMaterial[];
  pulses: { mesh: THREE.Mesh; phase: number }[];
}

export const SutraTopologyStage: React.FC<SutraTopologyStageProps> = ({
  workflow,
  tasks,
  selectedStepKey,
  onSelectStep,
  resetCameraSignal,
}) => {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const labelRefs = useRef<Map<string, HTMLDivElement>>(new Map());
  const tasksRef = useRef<TaskSummaryResponse[]>(tasks);
  const selectedRef = useRef<string | null>(selectedStepKey);
  const onSelectRef = useRef(onSelectStep);
  const resetCamRef = useRef<(() => void) | null>(null);

  tasksRef.current = tasks;
  selectedRef.current = selectedStepKey;
  onSelectRef.current = onSelectStep;

  useEffect(() => {
    if (resetCameraSignal > 0 && resetCamRef.current) {
      resetCamRef.current();
    }
  }, [resetCameraSignal]);

  useEffect(() => {
    const container = containerRef.current;
    if (!container) {
      return;
    }

    const layout = computeDagLayout(workflow);
    const width = container.clientWidth || window.innerWidth;
    const height = container.clientHeight || window.innerHeight;

    const scene = new THREE.Scene();
    scene.background = new THREE.Color(0xeef2f7);
    scene.fog = new THREE.Fog(0xeef2f7, 26, 62);

    const camera = new THREE.PerspectiveCamera(34, width / height, 0.1, 160);
    const setIsoCamera = () => {
      camera.position.set(11.5, 13.5, 17.5);
      camera.lookAt(0, 0.4, 0);
    };
    setIsoCamera();

    const renderer = new THREE.WebGLRenderer({ antialias: true, powerPreference: 'high-performance' });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
    renderer.setSize(width, height);
    renderer.shadowMap.enabled = true;
    renderer.shadowMap.type = THREE.PCFSoftShadowMap;
    renderer.toneMapping = THREE.ACESFilmicToneMapping;
    renderer.toneMappingExposure = 1.06;
    renderer.domElement.className = 'stage-canvas';
    container.innerHTML = '';
    container.appendChild(renderer.domElement);

    const controls = new OrbitControls(camera, renderer.domElement);
    controls.enableDamping = true;
    controls.dampingFactor = 0.06;
    controls.minDistance = 8;
    controls.maxDistance = 36;
    controls.maxPolarAngle = Math.PI / 2.25;
    controls.minPolarAngle = Math.PI / 7;
    controls.target.set(0, 0.4, 0);

    resetCamRef.current = () => {
      setIsoCamera();
      controls.target.set(0, 0.4, 0);
      controls.update();
    };

    // High-key alabaster studio lighting
    const hemi = new THREE.HemisphereLight(0xffffff, 0xd8e1ef, 1.38);
    scene.add(hemi);

    const keyLight = new THREE.DirectionalLight(0xffffff, 1.45);
    keyLight.position.set(12, 22, 10);
    keyLight.castShadow = true;
    keyLight.shadow.mapSize.set(2048, 2048);
    keyLight.shadow.camera.near = 2;
    keyLight.shadow.camera.far = 55;
    keyLight.shadow.camera.left = -18;
    keyLight.shadow.camera.right = 18;
    keyLight.shadow.camera.top = 18;
    keyLight.shadow.camera.bottom = -18;
    keyLight.shadow.bias = -0.0005;
    scene.add(keyLight);

    const rimLight = new THREE.DirectionalLight(0xdbeafe, 0.65);
    rimLight.position.set(-14, 10, -12);
    scene.add(rimLight);

    // Shadow-receiving studio ground + fine architectural grid
    const shadowFloor = new THREE.Mesh(
      new THREE.PlaneGeometry(90, 90),
      new THREE.ShadowMaterial({ opacity: 0.09 })
    );
    shadowFloor.rotation.x = -Math.PI / 2;
    shadowFloor.receiveShadow = true;
    scene.add(shadowFloor);

    const microGrid = new THREE.GridHelper(64, 64, 0xd4dde9, 0xe4eaf3);
    microGrid.position.y = 0.002;
    scene.add(microGrid);

    const disposableGeometries: THREE.BufferGeometry[] = [];
    const disposableMaterials: THREE.Material[] = [];

    const alabasterMat = new THREE.MeshStandardMaterial({
      color: 0xf7f9fc,
      roughness: 0.78,
      metalness: 0.04,
    });
    const plinthStepMat = new THREE.MeshStandardMaterial({
      color: 0xf0f4fa,
      roughness: 0.84,
      metalness: 0.03,
    });
    const edgeLineMat = new THREE.LineBasicMaterial({
      color: 0xcbd5e1,
      transparent: true,
      opacity: 0.7,
    });
    disposableMaterials.push(alabasterMat, plinthStepMat, edgeLineMat);

    // Sculpted Worker Pool Core Monument behind the DAG center
    const clusterMonument = new THREE.Group();
    clusterMonument.position.set(0, 0, -7.2);
    const monumentBaseGeo = new THREE.CylinderGeometry(1.75, 2.0, 0.28, 32);
    const monumentBase = new THREE.Mesh(monumentBaseGeo, plinthStepMat);
    monumentBase.position.y = 0.14;
    monumentBase.castShadow = true;
    monumentBase.receiveShadow = true;
    clusterMonument.add(monumentBase);

    const corePolyGeo = new THREE.IcosahedronGeometry(0.68, 0);
    const corePolyMat = new THREE.MeshStandardMaterial({
      color: 0xffffff,
      roughness: 0.42,
      metalness: 0.15,
      emissive: 0x2563eb,
      emissiveIntensity: 0.12,
    });
    const corePoly = new THREE.Mesh(corePolyGeo, corePolyMat);
    corePoly.position.y = 1.45;
    corePoly.castShadow = true;
    clusterMonument.add(corePoly);

    const cageGeo = new THREE.EdgesGeometry(new THREE.OctahedronGeometry(1.12, 0));
    const cageLines = new THREE.LineSegments(
      cageGeo,
      new THREE.LineBasicMaterial({ color: 0x94a3b8, transparent: true, opacity: 0.65 })
    );
    cageLines.position.y = 1.45;
    clusterMonument.add(cageLines);

    const gyroGeo = new THREE.TorusGeometry(1.05, 0.035, 14, 64);
    const gyroMat = new THREE.MeshStandardMaterial({
      color: 0x2563eb,
      emissive: 0x2563eb,
      emissiveIntensity: 0.35,
      roughness: 0.25,
    });
    const gyroRing = new THREE.Mesh(gyroGeo, gyroMat);
    gyroRing.position.y = 1.45;
    clusterMonument.add(gyroRing);
    scene.add(clusterMonument);

    disposableGeometries.push(monumentBaseGeo, corePolyGeo, cageGeo, gyroGeo);
    disposableMaterials.push(corePolyMat, gyroMat);

    // Build stepped architectural task pedestals
    const nodeRigs: NodeRig[] = [];
    const nodePosMap = new Map<string, THREE.Vector3>();

    const tier1Geo = new THREE.BoxGeometry(3.2, 0.22, 3.2);
    const tier2Geo = new THREE.BoxGeometry(2.45, 0.22, 2.45);
    const tier3Geo = new THREE.BoxGeometry(1.75, 0.2, 1.75);
    const tier1Edges = new THREE.EdgesGeometry(tier1Geo);
    const tier2Edges = new THREE.EdgesGeometry(tier2Geo);
    const coreBoxGeo = new THREE.BoxGeometry(0.62, 0.62, 0.62);
    const ringGeoA = new THREE.TorusGeometry(0.68, 0.032, 12, 48);
    const ringGeoB = new THREE.TorusGeometry(0.86, 0.022, 10, 48);
    const beaconGeo = new THREE.SphereGeometry(0.14, 20, 20);
    const selRingGeo = new THREE.RingGeometry(1.75, 1.92, 4);
    disposableGeometries.push(
      tier1Geo,
      tier2Geo,
      tier3Geo,
      tier1Edges,
      tier2Edges,
      coreBoxGeo,
      ringGeoA,
      ringGeoB,
      beaconGeo,
      selRingGeo
    );

    for (const node of layout.nodes) {
      const group = new THREE.Group();
      group.position.set(node.x, 0, node.z);
      nodePosMap.set(node.stepKey, new THREE.Vector3(node.x, 0, node.z));

      const tier1 = new THREE.Mesh(tier1Geo, plinthStepMat);
      tier1.position.y = 0.11;
      tier1.castShadow = true;
      tier1.receiveShadow = true;
      tier1.add(new THREE.LineSegments(tier1Edges, edgeLineMat));
      group.add(tier1);

      const tier2 = new THREE.Mesh(tier2Geo, alabasterMat);
      tier2.position.y = 0.33;
      tier2.castShadow = true;
      tier2.receiveShadow = true;
      tier2.add(new THREE.LineSegments(tier2Edges, edgeLineMat));
      group.add(tier2);

      const tier3 = new THREE.Mesh(tier3Geo, alabasterMat);
      tier3.position.y = 0.54;
      tier3.castShadow = true;
      tier3.receiveShadow = true;
      group.add(tier3);

      const coreMat = new THREE.MeshStandardMaterial({
        color: 0xffffff,
        roughness: 0.38,
        metalness: 0.12,
        emissive: 0x94a3b8,
        emissiveIntensity: 0.08,
      });
      const coreMesh = new THREE.Mesh(coreBoxGeo, coreMat);
      coreMesh.position.y = 1.15;
      coreMesh.castShadow = true;
      group.add(coreMesh);

      const ringMat = new THREE.MeshStandardMaterial({
        color: 0x94a3b8,
        emissive: 0x94a3b8,
        emissiveIntensity: 0.2,
        roughness: 0.3,
        transparent: true,
        opacity: 0.72,
      });
      const ringA = new THREE.Mesh(ringGeoA, ringMat);
      ringA.position.y = 1.15;
      ringA.rotation.x = Math.PI / 3;
      group.add(ringA);

      const ringB = new THREE.Mesh(ringGeoB, ringMat.clone());
      ringB.position.y = 1.15;
      ringB.rotation.y = Math.PI / 4;
      group.add(ringB);

      const beaconMat = new THREE.MeshStandardMaterial({
        color: 0x94a3b8,
        emissive: 0x94a3b8,
        emissiveIntensity: 0.3,
        roughness: 0.25,
      });
      const beaconMesh = new THREE.Mesh(beaconGeo, beaconMat);
      beaconMesh.position.y = 1.72;
      group.add(beaconMesh);

      const selRingMat = new THREE.MeshBasicMaterial({
        color: 0x2563eb,
        side: THREE.DoubleSide,
        transparent: true,
        opacity: 0,
      });
      const selectionRing = new THREE.Mesh(selRingGeo, selRingMat);
      selectionRing.rotation.x = -Math.PI / 2;
      selectionRing.rotation.z = Math.PI / 4;
      selectionRing.position.y = 0.02;
      group.add(selectionRing);

      disposableMaterials.push(coreMat, ringMat, ringB.material, beaconMat, selRingMat);

      tier1.userData.stepKey = node.stepKey;
      tier2.userData.stepKey = node.stepKey;
      coreMesh.userData.stepKey = node.stepKey;

      scene.add(group);
      nodeRigs.push({
        stepKey: node.stepKey,
        group,
        hitMesh: tier1,
        coreMesh,
        ringA,
        ringB,
        beaconMesh,
        selectionRing,
        anchorWorld: new THREE.Vector3(node.x, 2.25, node.z),
        targetLift: 0,
        currentLift: 0,
      });
    }

    // Bundled 3-rail parallel conduits & animated signal pulses
    const conduitRigs: ConduitRig[] = [];
    const pulseSphereGeo = new THREE.SphereGeometry(0.085, 14, 14);
    disposableGeometries.push(pulseSphereGeo);

    for (const edge of layout.edges) {
      const start = nodePosMap.get(edge.fromStepKey);
      const end = nodePosMap.get(edge.toStepKey);
      if (!start || !end) {
        continue;
      }

      const dir = new THREE.Vector3().subVectors(end, start).normalize();
      const perp = new THREE.Vector3(-dir.z, 0, dir.x);
      const mid1 = new THREE.Vector3().lerpVectors(start, end, 0.35);
      const mid2 = new THREE.Vector3().lerpVectors(start, end, 0.65);

      const railMaterials: THREE.MeshStandardMaterial[] = [];
      let centerCurve: THREE.CatmullRomCurve3 | null = null;

      for (const lateralOffset of [-0.15, 0, 0.15]) {
        const shift = perp.clone().multiplyScalar(lateralOffset);
        const p0 = start.clone().addScaledVector(dir, 1.65).add(shift).setY(0.11);
        const p1 = mid1.clone().add(shift).setY(0.08);
        const p2 = mid2.clone().add(shift).setY(0.08);
        const p3 = end.clone().addScaledVector(dir, -1.65).add(shift).setY(0.11);
        const curve = new THREE.CatmullRomCurve3([p0, p1, p2, p3]);
        if (lateralOffset === 0) {
          centerCurve = curve;
        }
        const tubeGeo = new THREE.TubeGeometry(curve, 28, lateralOffset === 0 ? 0.044 : 0.028, 8, false);
        const tubeMat = new THREE.MeshStandardMaterial({
          color: 0xdbe3ee,
          roughness: 0.65,
          metalness: 0.08,
          emissive: 0x2563eb,
          emissiveIntensity: 0.0,
        });
        const tubeMesh = new THREE.Mesh(tubeGeo, tubeMat);
        tubeMesh.receiveShadow = true;
        scene.add(tubeMesh);

        disposableGeometries.push(tubeGeo);
        disposableMaterials.push(tubeMat);
        railMaterials.push(tubeMat);
      }

      if (centerCurve) {
        const pulses: { mesh: THREE.Mesh; phase: number }[] = [];
        for (let i = 0; i < 2; i++) {
          const pulseMat = new THREE.MeshBasicMaterial({
            color: 0x2563eb,
            transparent: true,
            opacity: 0,
          });
          const pulseMesh = new THREE.Mesh(pulseSphereGeo, pulseMat);
          scene.add(pulseMesh);
          disposableMaterials.push(pulseMat);
          pulses.push({ mesh: pulseMesh, phase: i * 0.5 });
        }
        conduitRigs.push({
          fromStepKey: edge.fromStepKey,
          toStepKey: edge.toStepKey,
          curve: centerCurve,
          railMaterials,
          pulses,
        });
      }
    }

    // Raycaster for node click & hover
    const raycaster = new THREE.Raycaster();
    const pointer = new THREE.Vector2();
    let pointerDownPos = { x: 0, y: 0 };
    let hoveredStepKey: string | null = null;

    const getStepKeyAtPointer = (clientX: number, clientY: number): string | null => {
      const rect = renderer.domElement.getBoundingClientRect();
      pointer.x = ((clientX - rect.left) / rect.width) * 2 - 1;
      pointer.y = -((clientY - rect.top) / rect.height) * 2 + 1;
      raycaster.setFromCamera(pointer, camera);
      const hitTargets = nodeRigs.flatMap((r) => [r.hitMesh, r.coreMesh]);
      const hits = raycaster.intersectObjects(hitTargets, false);
      if (hits.length > 0) {
        return (hits[0].object.userData.stepKey as string) ?? null;
      }
      return null;
    };

    const handlePointerDown = (e: PointerEvent) => {
      pointerDownPos = { x: e.clientX, y: e.clientY };
    };

    const handlePointerMove = (e: PointerEvent) => {
      hoveredStepKey = getStepKeyAtPointer(e.clientX, e.clientY);
      renderer.domElement.style.cursor = hoveredStepKey ? 'pointer' : 'grab';
    };

    const handlePointerUp = (e: PointerEvent) => {
      const dist = Math.hypot(e.clientX - pointerDownPos.x, e.clientY - pointerDownPos.y);
      if (dist < 6) {
        const hit = getStepKeyAtPointer(e.clientX, e.clientY);
        if (hit) {
          onSelectRef.current(hit);
        }
      }
    };

    renderer.domElement.addEventListener('pointerdown', handlePointerDown);
    renderer.domElement.addEventListener('pointermove', handlePointerMove);
    renderer.domElement.addEventListener('pointerup', handlePointerUp);

    const handleResize = () => {
      if (!container) return;
      const w = container.clientWidth || window.innerWidth;
      const h = container.clientHeight || window.innerHeight;
      camera.aspect = w / h;
      camera.updateProjectionMatrix();
      renderer.setSize(w, h);
    };
    window.addEventListener('resize', handleResize);

    // Animation loop
    let frameId = 0;
    const clock = new THREE.Clock();
    const projVec = new THREE.Vector3();

    const animate = () => {
      frameId = requestAnimationFrame(animate);
      const delta = Math.min(clock.getDelta(), 0.05);
      const elapsed = clock.getElapsedTime();

      const taskMap = new Map<string, TaskSummaryResponse>();
      let runningCount = 0;
      for (const task of tasksRef.current) {
        taskMap.set(task.stepKey, task);
        if (task.status === 'RUNNING') {
          runningCount++;
        }
      }

      // Spin Worker Pool Monument proportionally to active load
      const monumentSpeed = runningCount > 0 ? 1.15 : 0.25;
      corePoly.rotation.y += delta * monumentSpeed;
      corePoly.rotation.x = Math.sin(elapsed * 0.7) * 0.15;
      cageLines.rotation.y -= delta * monumentSpeed * 0.6;
      gyroRing.rotation.x = Math.PI / 3 + Math.sin(elapsed * 0.9) * 0.2;
      gyroRing.rotation.z += delta * monumentSpeed * 1.4;

      const rect = renderer.domElement.getBoundingClientRect();

      for (const rig of nodeRigs) {
        const task = taskMap.get(rig.stepKey);
        const status: TaskStatus = task?.status ?? 'PENDING';
        const colorHex = STATUS_COLORS[status];
        const isSelected = selectedRef.current === rig.stepKey;
        const isHovered = hoveredStepKey === rig.stepKey;

        rig.targetLift = isSelected ? 0.22 : isHovered ? 0.1 : status === 'RUNNING' ? 0.08 : 0;
        rig.currentLift += (rig.targetLift - rig.currentLift) * 0.12;
        rig.group.position.y = rig.currentLift;

        const coreMat = rig.coreMesh.material as THREE.MeshStandardMaterial;
        coreMat.emissive.setHex(colorHex);
        const targetIntensity =
          status === 'RUNNING'
            ? 0.48 + Math.sin(elapsed * 5.0) * 0.18
            : status === 'SUCCEEDED'
              ? 0.34
              : status === 'FAILED'
                ? 0.45 + Math.sin(elapsed * 6.0) * 0.2
                : status === 'RETRY_SCHEDULED'
                  ? 0.4
                  : status === 'READY'
                    ? 0.25
                    : 0.05;
        coreMat.emissiveIntensity += (targetIntensity - coreMat.emissiveIntensity) * 0.15;

        const beaconMat = rig.beaconMesh.material as THREE.MeshStandardMaterial;
        beaconMat.color.setHex(colorHex);
        beaconMat.emissive.setHex(colorHex);
        beaconMat.emissiveIntensity = status === 'PENDING' ? 0.15 : 0.9;

        const ringMatA = rig.ringA.material as THREE.MeshStandardMaterial;
        const ringMatB = rig.ringB.material as THREE.MeshStandardMaterial;
        ringMatA.color.setHex(colorHex);
        ringMatA.emissive.setHex(colorHex);
        ringMatB.color.setHex(colorHex);
        ringMatB.emissive.setHex(colorHex);

        if (status === 'RUNNING') {
          rig.coreMesh.rotation.y += delta * 1.6;
          rig.ringA.rotation.z += delta * 2.2;
          rig.ringB.rotation.x += delta * 1.8;
          rig.ringA.scale.setScalar(1.04 + Math.sin(elapsed * 4.5) * 0.05);
        } else {
          rig.coreMesh.rotation.y += delta * 0.22;
          rig.ringA.rotation.z += delta * 0.28;
          rig.ringA.scale.setScalar(1.0);
        }

        const selMat = rig.selectionRing.material as THREE.MeshBasicMaterial;
        selMat.opacity += ((isSelected ? 0.85 : isHovered ? 0.35 : 0) - selMat.opacity) * 0.18;

        // Project 3D anchor cleanly into DOM label overlay
        const labelEl = labelRefs.current.get(rig.stepKey);
        if (labelEl) {
          projVec.set(
            rig.anchorWorld.x,
            rig.anchorWorld.y + rig.currentLift,
            rig.anchorWorld.z
          );
          projVec.project(camera);
          const screenX = (projVec.x * 0.5 + 0.5) * rect.width;
          const screenY = (-projVec.y * 0.5 + 0.5) * rect.height;
          labelEl.style.transform = `translate3d(${Math.round(screenX)}px, ${Math.round(screenY)}px, 0) translate(-50%, -100%)`;
        }
      }

      // Animate dependency conduits & flowing data pulses
      for (const conduit of conduitRigs) {
        const parentTask = taskMap.get(conduit.fromStepKey);
        const childTask = taskMap.get(conduit.toStepKey);
        const parentSucceeded = parentTask?.status === 'SUCCEEDED';
        const childBlocked =
          childTask?.status === 'FAILED' || childTask?.status === 'UPSTREAM_FAILED';

        const activeFlow =
          parentSucceeded &&
          childTask &&
          (childTask.status === 'READY' || childTask.status === 'RUNNING' || childTask.status === 'SUCCEEDED');

        const railColor = childBlocked
          ? 0xfca5a5
          : parentSucceeded
            ? 0x93c5fd
            : 0xdbe3ee;
        const railEmissive = childBlocked ? 0xef4444 : parentSucceeded ? 0x2563eb : 0x000000;
        const railEmissiveIntensity = childBlocked ? 0.2 : activeFlow ? 0.35 : 0.0;

        for (const mat of conduit.railMaterials) {
          mat.color.setHex(railColor);
          mat.emissive.setHex(railEmissive);
          mat.emissiveIntensity += (railEmissiveIntensity - mat.emissiveIntensity) * 0.12;
        }

        for (const pulse of conduit.pulses) {
          const mat = pulse.mesh.material as THREE.MeshBasicMaterial;
          if (activeFlow) {
            pulse.phase = (pulse.phase + delta * 0.55) % 1;
            pulse.mesh.position.copy(conduit.curve.getPointAt(pulse.phase));
            pulse.mesh.position.y += 0.06;
            mat.color.setHex(childTask?.status === 'SUCCEEDED' ? 0x0ea5e9 : 0x2563eb);
            mat.opacity = 0.92;
          } else {
            mat.opacity = 0;
          }
        }
      }

      controls.update();
      renderer.render(scene, camera);
    };

    animate();

    return () => {
      cancelAnimationFrame(frameId);
      window.removeEventListener('resize', handleResize);
      renderer.domElement.removeEventListener('pointerdown', handlePointerDown);
      renderer.domElement.removeEventListener('pointermove', handlePointerMove);
      renderer.domElement.removeEventListener('pointerup', handlePointerUp);
      controls.dispose();
      disposableGeometries.forEach((g) => g.dispose());
      disposableMaterials.forEach((m) => m.dispose());
      renderer.dispose();
    };
  }, [workflow]);

  const taskByKey = new Map(tasks.map((t) => [t.stepKey, t]));

  return (
    <div className="stage-root">
      <div ref={containerRef} className="stage-root" />
      <div className="stage-labels-layer">
        {workflow.steps.map((step) => {
          const task = taskByKey.get(step.stepKey);
          const status: TaskStatus = task?.status ?? 'PENDING';
          const isSelected = selectedStepKey === step.stepKey;
          return (
            <div
              key={step.stepKey}
              ref={(el) => {
                if (el) {
                  labelRefs.current.set(step.stepKey, el);
                } else {
                  labelRefs.current.delete(step.stepKey);
                }
              }}
              className={`node-tag ${isSelected ? 'selected' : ''}`}
            >
              <span
                className="node-tag-dot"
                style={{ backgroundColor: STATUS_HEX[status] }}
              />
              <span>{step.stepKey}</span>
              <span className="node-tag-meta">{status}</span>
            </div>
          );
        })}
      </div>
    </div>
  );
};

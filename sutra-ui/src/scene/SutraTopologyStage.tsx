import React, { useEffect, useRef } from 'react';
import * as THREE from 'three';
import { OrbitControls } from 'three/examples/jsm/controls/OrbitControls.js';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';
import { RoundedBoxGeometry } from 'three/examples/jsm/geometries/RoundedBoxGeometry.js';
import { EffectComposer } from 'three/examples/jsm/postprocessing/EffectComposer.js';
import { RenderPass } from 'three/examples/jsm/postprocessing/RenderPass.js';
import { UnrealBloomPass } from 'three/examples/jsm/postprocessing/UnrealBloomPass.js';
import { OutputPass } from 'three/examples/jsm/postprocessing/OutputPass.js';
import { computeDagLayout } from '../layout/dagLayout';
import { TaskStatus, TaskSummaryResponse, WorkflowResponse } from '../types/sutra';

export type SceneTheme = 'studio' | 'unreal';

interface SutraTopologyStageProps {
  workflow: WorkflowResponse;
  tasks: TaskSummaryResponse[];
  selectedStepKey: string | null;
  onSelectStep: (stepKey: string) => void;
  resetCameraSignal: number;
  focusCameraSignal?: number;
  autoOrbit?: boolean;
  sceneTheme?: SceneTheme;
}

const STATUS_COLORS: Record<TaskStatus, number> = {
  PENDING: 0x94a3b8,
  READY: 0x38bdf8,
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
  trimHalo: THREE.Mesh;
  ringA: THREE.Mesh;
  ringB: THREE.Mesh;
  beaconMesh: THREE.Mesh;
  selectionRing: THREE.Mesh;
  nodeLight: THREE.PointLight;
  anchorWorld: THREE.Vector3;
  targetLift: number;
  currentLift: number;
}

interface ConduitRig {
  fromStepKey: string;
  toStepKey: string;
  curve: THREE.CatmullRomCurve3;
  railMaterials: THREE.MeshStandardMaterial[];
  pulses: { core: THREE.Mesh; halo: THREE.Mesh; phase: number }[];
}

function createArchitecturalFloorTexture(isDark: boolean): THREE.CanvasTexture {
  const canvas = document.createElement('canvas');
  canvas.width = 512;
  canvas.height = 512;
  const ctx = canvas.getContext('2d');
  if (ctx) {
    ctx.fillStyle = isDark ? '#0b1220' : '#eff4fb';
    ctx.fillRect(0, 0, 512, 512);

    ctx.strokeStyle = isDark ? 'rgba(56, 189, 248, 0.08)' : 'rgba(148, 163, 184, 0.16)';
    ctx.lineWidth = 1;
    const minor = 64;
    for (let i = 0; i <= 512; i += minor) {
      ctx.beginPath();
      ctx.moveTo(i + 0.5, 0);
      ctx.lineTo(i + 0.5, 512);
      ctx.stroke();
      ctx.beginPath();
      ctx.moveTo(0, i + 0.5);
      ctx.lineTo(512, i + 0.5);
      ctx.stroke();
    }

    ctx.strokeStyle = isDark ? 'rgba(59, 130, 246, 0.22)' : 'rgba(100, 116, 139, 0.24)';
    ctx.lineWidth = 1.5;
    ctx.strokeRect(0.75, 0.75, 510.5, 510.5);

    ctx.fillStyle = isDark ? 'rgba(56, 189, 248, 0.35)' : 'rgba(37, 99, 235, 0.28)';
    for (const x of [0, 256]) {
      for (const y of [0, 256]) {
        ctx.fillRect(x, y, 4, 4);
      }
    }
  }

  const texture = new THREE.CanvasTexture(canvas);
  texture.wrapS = THREE.RepeatWrapping;
  texture.wrapT = THREE.RepeatWrapping;
  texture.repeat.set(22, 22);
  texture.colorSpace = THREE.SRGBColorSpace;
  texture.anisotropy = 8;
  return texture;
}

export const SutraTopologyStage: React.FC<SutraTopologyStageProps> = ({
  workflow,
  tasks,
  selectedStepKey,
  onSelectStep,
  resetCameraSignal,
  focusCameraSignal = 0,
  autoOrbit = false,
  sceneTheme = 'studio',
}) => {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const labelRefs = useRef<Map<string, HTMLDivElement>>(new Map());
  const tasksRef = useRef<TaskSummaryResponse[]>(tasks);
  const selectedRef = useRef<string | null>(selectedStepKey);
  const onSelectRef = useRef(onSelectStep);
  const resetCamRef = useRef<(() => void) | null>(null);
  const focusNodeRef = useRef<((stepKey: string) => void) | null>(null);
  const controlsRef = useRef<OrbitControls | null>(null);

  tasksRef.current = tasks;
  selectedRef.current = selectedStepKey;
  onSelectRef.current = onSelectStep;

  useEffect(() => {
    if (resetCameraSignal > 0 && resetCamRef.current) {
      resetCamRef.current();
    }
  }, [resetCameraSignal]);

  useEffect(() => {
    if (focusCameraSignal > 0 && selectedRef.current && focusNodeRef.current) {
      focusNodeRef.current(selectedRef.current);
    }
  }, [focusCameraSignal]);

  useEffect(() => {
    if (controlsRef.current) {
      controlsRef.current.autoRotate = Boolean(autoOrbit);
      controlsRef.current.autoRotateSpeed = 0.65;
    }
  }, [autoOrbit]);

  useEffect(() => {
    const container = containerRef.current;
    if (!container) {
      return;
    }

    const isDark = sceneTheme === 'unreal';
    const layout = computeDagLayout(workflow);
    const width = container.clientWidth || window.innerWidth;
    const height = container.clientHeight || window.innerHeight;

    const scene = new THREE.Scene();
    const bgHex = isDark ? 0x070b14 : 0xeef3fa;
    scene.background = new THREE.Color(bgHex);
    scene.fog = new THREE.FogExp2(bgHex, isDark ? 0.017 : 0.014);

    const defaultCamPos = new THREE.Vector3(12.2, 13.8, 18.2);
    const defaultTarget = new THREE.Vector3(0, 0.45, 0);
    const camera = new THREE.PerspectiveCamera(33, width / height, 0.1, 180);
    camera.position.copy(defaultCamPos);
    camera.lookAt(defaultTarget);

    const renderer = new THREE.WebGLRenderer({
      antialias: true,
      powerPreference: 'high-performance',
    });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio, 2));
    renderer.setSize(width, height);
    renderer.shadowMap.enabled = true;
    renderer.shadowMap.type = THREE.PCFSoftShadowMap;
    renderer.toneMapping = THREE.ACESFilmicToneMapping;
    renderer.toneMappingExposure = isDark ? 1.08 : 1.02;
    renderer.domElement.className = 'stage-canvas';
    container.innerHTML = '';
    container.appendChild(renderer.domElement);

    // Unreal-style Studio Image-Based Lighting (IBL) via RoomEnvironment + PMREM
    const pmremGenerator = new THREE.PMREMGenerator(renderer);
    const roomEnv = new RoomEnvironment();
    const envRT = pmremGenerator.fromScene(roomEnv, 0.04);
    scene.environment = envRT.texture;
    scene.environmentIntensity = isDark ? 1.15 : 0.72;

    // HDR EffectComposer + UnrealBloomPass + OutputPass
    const composer = new EffectComposer(renderer);
    const renderPass = new RenderPass(scene, camera);
    const bloomPass = new UnrealBloomPass(
      new THREE.Vector2(width, height),
      isDark ? 0.38 : 0.26,
      0.48,
      isDark ? 0.78 : 0.88
    );
    const outputPass = new OutputPass();
    composer.addPass(renderPass);
    composer.addPass(bloomPass);
    composer.addPass(outputPass);

    const controls = new OrbitControls(camera, renderer.domElement);
    controls.enableDamping = true;
    controls.dampingFactor = 0.055;
    controls.minDistance = 6.5;
    controls.maxDistance = 38;
    controls.maxPolarAngle = Math.PI / 2.22;
    controls.minPolarAngle = Math.PI / 7;
    controls.target.copy(defaultTarget);
    controls.autoRotate = Boolean(autoOrbit);
    controls.autoRotateSpeed = 0.65;
    controlsRef.current = controls;

    let cameraTweenProgress = 0;
    let isTweeningCamera = false;
    const tweenStartPos = new THREE.Vector3();
    const tweenStartTarget = new THREE.Vector3();
    const tweenGoalPos = new THREE.Vector3();
    const tweenGoalTarget = new THREE.Vector3();

    const startCameraGlide = (goalPos: THREE.Vector3, goalTarget: THREE.Vector3) => {
      tweenStartPos.copy(camera.position);
      tweenStartTarget.copy(controls.target);
      tweenGoalPos.copy(goalPos);
      tweenGoalTarget.copy(goalTarget);
      cameraTweenProgress = 0;
      isTweeningCamera = true;
    };

    resetCamRef.current = () => {
      startCameraGlide(defaultCamPos, defaultTarget);
    };

    // High-dynamic architectural key, fill, and rim lighting rig
    const hemi = new THREE.HemisphereLight(
      isDark ? 0x60a5fa : 0xffffff,
      isDark ? 0x0f172a : 0xcbd5e1,
      isDark ? 0.75 : 1.15
    );
    scene.add(hemi);

    const keyLight = new THREE.DirectionalLight(isDark ? 0xe0f2fe : 0xffffff, isDark ? 1.35 : 1.55);
    keyLight.position.set(14, 24, 12);
    keyLight.castShadow = true;
    keyLight.shadow.mapSize.set(2048, 2048);
    keyLight.shadow.camera.near = 2;
    keyLight.shadow.camera.far = 62;
    keyLight.shadow.camera.left = -20;
    keyLight.shadow.camera.right = 20;
    keyLight.shadow.camera.top = 20;
    keyLight.shadow.camera.bottom = -20;
    keyLight.shadow.bias = -0.0004;
    keyLight.shadow.normalBias = 0.025;
    scene.add(keyLight);

    const rimLight = new THREE.DirectionalLight(isDark ? 0x38bdf8 : 0xbfdbfe, isDark ? 1.1 : 0.75);
    rimLight.position.set(-16, 11, -14);
    scene.add(rimLight);

    const disposableGeometries: THREE.BufferGeometry[] = [];
    const disposableMaterials: THREE.Material[] = [];

    // Reflective brushed architectural ground deck
    const floorTex = createArchitecturalFloorTexture(isDark);
    const floorGeo = new THREE.PlaneGeometry(96, 96);
    const floorMat = new THREE.MeshStandardMaterial({
      map: floorTex,
      roughness: isDark ? 0.28 : 0.48,
      metalness: isDark ? 0.65 : 0.14,
      envMapIntensity: isDark ? 1.1 : 0.55,
    });
    const floorMesh = new THREE.Mesh(floorGeo, floorMat);
    floorMesh.rotation.x = -Math.PI / 2;
    floorMesh.receiveShadow = true;
    scene.add(floorMesh);
    disposableGeometries.push(floorGeo);
    disposableMaterials.push(floorMat);

    // Shared PBR architectural materials
    const chassisPrimaryMat = new THREE.MeshPhysicalMaterial({
      color: isDark ? 0x162033 : 0xf7f9fd,
      roughness: isDark ? 0.32 : 0.38,
      metalness: isDark ? 0.55 : 0.12,
      clearcoat: 0.45,
      clearcoatRoughness: 0.3,
      envMapIntensity: 1.0,
    });
    const chassisStepMat = new THREE.MeshPhysicalMaterial({
      color: isDark ? 0x0f172a : 0xe9eff8,
      roughness: isDark ? 0.38 : 0.5,
      metalness: isDark ? 0.62 : 0.18,
      clearcoat: 0.3,
      clearcoatRoughness: 0.4,
      envMapIntensity: 0.9,
    });
    const titaniumFinMat = new THREE.MeshStandardMaterial({
      color: isDark ? 0x334155 : 0xdbe3ef,
      roughness: 0.24,
      metalness: 0.82,
      envMapIntensity: 1.2,
    });
    const acrylicShroudMat = new THREE.MeshPhysicalMaterial({
      color: isDark ? 0x93c5fd : 0xffffff,
      roughness: 0.08,
      metalness: 0.02,
      clearcoat: 1.0,
      clearcoatRoughness: 0.06,
      ior: 1.48,
      transparent: true,
      opacity: isDark ? 0.2 : 0.32,
      depthWrite: false,
      envMapIntensity: 1.35,
    });
    const edgeLineMat = new THREE.LineBasicMaterial({
      color: isDark ? 0x38bdf8 : 0x94a3b8,
      transparent: true,
      opacity: isDark ? 0.32 : 0.45,
    });
    disposableMaterials.push(
      chassisPrimaryMat,
      chassisStepMat,
      titaniumFinMat,
      acrylicShroudMat,
      edgeLineMat
    );

    // Master Orchestrator Turbine Core behind DAG center
    const clusterMonument = new THREE.Group();
    clusterMonument.position.set(0, 0, -7.2);

    const turbineDisc1Geo = new THREE.CylinderGeometry(2.05, 2.28, 0.26, 48);
    const turbineDisc2Geo = new THREE.CylinderGeometry(1.55, 1.72, 0.22, 48);
    const turbineBladeGeo = new THREE.BoxGeometry(0.12, 0.28, 0.68);
    const turbineShroudGeo = new THREE.CylinderGeometry(1.18, 1.26, 1.55, 40, 1, true);
    const corePolyGeo = new THREE.IcosahedronGeometry(0.62, 0);
    const cageGeo = new THREE.EdgesGeometry(new THREE.OctahedronGeometry(1.06, 0));
    const gyroOuterGeo = new THREE.TorusGeometry(1.02, 0.036, 16, 72);
    const gyroInnerGeo = new THREE.TorusGeometry(0.84, 0.024, 14, 64);

    const disc1 = new THREE.Mesh(turbineDisc1Geo, chassisStepMat);
    disc1.position.y = 0.13;
    disc1.castShadow = true;
    disc1.receiveShadow = true;
    clusterMonument.add(disc1);

    const disc2 = new THREE.Mesh(turbineDisc2Geo, chassisPrimaryMat);
    disc2.position.y = 0.37;
    disc2.castShadow = true;
    disc2.receiveShadow = true;
    clusterMonument.add(disc2);

    for (let i = 0; i < 8; i++) {
      const angle = (i / 8) * Math.PI * 2;
      const blade = new THREE.Mesh(turbineBladeGeo, titaniumFinMat);
      blade.position.set(Math.cos(angle) * 1.68, 0.34, Math.sin(angle) * 1.68);
      blade.rotation.y = -angle + Math.PI / 2;
      blade.castShadow = true;
      clusterMonument.add(blade);
    }

    const turbineShroud = new THREE.Mesh(turbineShroudGeo, acrylicShroudMat);
    turbineShroud.position.y = 1.25;
    clusterMonument.add(turbineShroud);

    const corePolyMat = new THREE.MeshStandardMaterial({
      color: 0xffffff,
      roughness: 0.2,
      metalness: 0.3,
      emissive: 0x2563eb,
      emissiveIntensity: isDark ? 1.55 : 0.85,
    });
    const corePoly = new THREE.Mesh(corePolyGeo, corePolyMat);
    corePoly.position.y = 1.48;
    corePoly.castShadow = true;
    clusterMonument.add(corePoly);

    const cageLines = new THREE.LineSegments(
      cageGeo,
      new THREE.LineBasicMaterial({
        color: isDark ? 0x38bdf8 : 0x64748b,
        transparent: true,
        opacity: 0.72,
      })
    );
    cageLines.position.y = 1.48;
    clusterMonument.add(cageLines);

    const gyroOuterMat = new THREE.MeshStandardMaterial({
      color: 0x2563eb,
      emissive: 0x38bdf8,
      emissiveIntensity: isDark ? 1.4 : 0.75,
      roughness: 0.2,
      metalness: 0.75,
    });
    const gyroOuter = new THREE.Mesh(gyroOuterGeo, gyroOuterMat);
    gyroOuter.position.y = 1.48;
    clusterMonument.add(gyroOuter);

    const gyroInner = new THREE.Mesh(gyroInnerGeo, titaniumFinMat);
    gyroInner.position.y = 1.48;
    gyroInner.rotation.x = Math.PI / 2.3;
    clusterMonument.add(gyroInner);

    const monumentLight = new THREE.PointLight(0x3b82f6, isDark ? 4.2 : 2.0, 12, 2);
    monumentLight.position.y = 1.55;
    clusterMonument.add(monumentLight);

    scene.add(clusterMonument);

    disposableGeometries.push(
      turbineDisc1Geo,
      turbineDisc2Geo,
      turbineBladeGeo,
      turbineShroudGeo,
      corePolyGeo,
      cageGeo,
      gyroOuterGeo,
      gyroInnerGeo
    );
    disposableMaterials.push(corePolyMat, gyroOuterMat, cageLines.material as THREE.Material);

    // Sculpted Architectural Task Hardware Pedestals
    const nodeRigs: NodeRig[] = [];
    const nodePosMap = new Map<string, THREE.Vector3>();

    const tier1Geo = new RoundedBoxGeometry(3.32, 0.24, 3.32, 4, 0.06);
    const tier2Geo = new RoundedBoxGeometry(2.52, 0.22, 2.52, 4, 0.05);
    const tier3Geo = new RoundedBoxGeometry(1.78, 0.18, 1.78, 4, 0.04);
    const trimHaloGeo = new RoundedBoxGeometry(3.38, 0.036, 3.38, 2, 0.02);
    const shroudGeo = new RoundedBoxGeometry(1.36, 0.86, 1.36, 3, 0.08);
    const finGeo = new THREE.BoxGeometry(0.11, 0.24, 0.42);
    const pinStemGeo = new THREE.CylinderGeometry(0.018, 0.018, 0.48, 8);
    const pinTipGeo = new THREE.SphereGeometry(0.045, 10, 10);
    const coreCrystalGeo = new THREE.OctahedronGeometry(0.42, 0);
    const ringGeoA = new THREE.TorusGeometry(0.56, 0.028, 14, 56);
    const ringGeoB = new THREE.TorusGeometry(0.72, 0.02, 12, 56);
    const beaconGeo = new THREE.SphereGeometry(0.11, 20, 20);
    const selRingGeo = new THREE.RingGeometry(1.9, 2.08, 4);

    disposableGeometries.push(
      tier1Geo,
      tier2Geo,
      tier3Geo,
      trimHaloGeo,
      shroudGeo,
      finGeo,
      pinStemGeo,
      pinTipGeo,
      coreCrystalGeo,
      ringGeoA,
      ringGeoB,
      beaconGeo,
      selRingGeo
    );

    for (const node of layout.nodes) {
      const group = new THREE.Group();
      group.position.set(node.x, 0, node.z);
      nodePosMap.set(node.stepKey, new THREE.Vector3(node.x, 0, node.z));

      const tier1 = new THREE.Mesh(tier1Geo, chassisStepMat);
      tier1.position.y = 0.12;
      tier1.castShadow = true;
      tier1.receiveShadow = true;
      group.add(tier1);

      const trimHaloMat = new THREE.MeshStandardMaterial({
        color: 0x94a3b8,
        emissive: 0x94a3b8,
        emissiveIntensity: 0.12,
        roughness: 0.3,
      });
      const trimHalo = new THREE.Mesh(trimHaloGeo, trimHaloMat);
      trimHalo.position.y = 0.235;
      group.add(trimHalo);

      const tier2 = new THREE.Mesh(tier2Geo, chassisPrimaryMat);
      tier2.position.y = 0.35;
      tier2.castShadow = true;
      tier2.receiveShadow = true;
      group.add(tier2);

      // Cardinal cooling heatsink fins on tier 2
      for (const side of [
        { x: 1.31, z: 0, rot: 0 },
        { x: -1.31, z: 0, rot: 0 },
        { x: 0, z: 1.31, rot: Math.PI / 2 },
        { x: 0, z: -1.31, rot: Math.PI / 2 },
      ]) {
        for (const offset of [-0.36, 0, 0.36]) {
          const fin = new THREE.Mesh(finGeo, titaniumFinMat);
          fin.position.set(
            side.rot === 0 ? side.x : offset,
            0.35,
            side.rot === 0 ? offset : side.z
          );
          fin.rotation.y = side.rot;
          fin.castShadow = true;
          group.add(fin);
        }
      }

      const tier3 = new THREE.Mesh(tier3Geo, chassisPrimaryMat);
      tier3.position.y = 0.54;
      tier3.castShadow = true;
      tier3.receiveShadow = true;
      group.add(tier3);

      // 4 vertical corner telemetry sensor pins
      for (const cx of [-0.74, 0.74]) {
        for (const cz of [-0.74, 0.74]) {
          const stem = new THREE.Mesh(pinStemGeo, titaniumFinMat);
          stem.position.set(cx, 0.87, cz);
          group.add(stem);

          const tip = new THREE.Mesh(pinTipGeo, trimHaloMat);
          tip.position.set(cx, 1.13, cz);
          group.add(tip);
        }
      }

      // Frosted physical acrylic containment shroud
      const shroud = new THREE.Mesh(shroudGeo, acrylicShroudMat);
      shroud.position.y = 1.1;
      group.add(shroud);

      // Kinetic HDR core crystal
      const coreMat = new THREE.MeshStandardMaterial({
        color: 0xffffff,
        roughness: 0.16,
        metalness: 0.25,
        emissive: 0x94a3b8,
        emissiveIntensity: 0.15,
      });
      const coreMesh = new THREE.Mesh(coreCrystalGeo, coreMat);
      coreMesh.position.y = 1.16;
      coreMesh.castShadow = true;
      group.add(coreMesh);

      const ringMatA = new THREE.MeshStandardMaterial({
        color: 0x94a3b8,
        emissive: 0x94a3b8,
        emissiveIntensity: 0.35,
        roughness: 0.22,
        metalness: 0.75,
      });
      const ringA = new THREE.Mesh(ringGeoA, ringMatA);
      ringA.position.y = 1.16;
      ringA.rotation.x = Math.PI / 3;
      group.add(ringA);

      const ringB = new THREE.Mesh(ringGeoB, ringMatA.clone());
      ringB.position.y = 1.16;
      ringB.rotation.y = Math.PI / 4;
      group.add(ringB);

      const beaconMat = new THREE.MeshStandardMaterial({
        color: 0xffffff,
        emissive: 0x94a3b8,
        emissiveIntensity: 0.5,
        roughness: 0.18,
      });
      const beaconMesh = new THREE.Mesh(beaconGeo, beaconMat);
      beaconMesh.position.y = 1.82;
      group.add(beaconMesh);

      // Local bounce light illuminating ceramic deck when active
      const nodeLight = new THREE.PointLight(0x2563eb, 0, 5.8, 2);
      nodeLight.position.y = 1.25;
      group.add(nodeLight);

      const selRingMat = new THREE.MeshBasicMaterial({
        color: 0x38bdf8,
        side: THREE.DoubleSide,
        transparent: true,
        opacity: 0,
      });
      const selectionRing = new THREE.Mesh(selRingGeo, selRingMat);
      selectionRing.rotation.x = -Math.PI / 2;
      selectionRing.rotation.z = Math.PI / 4;
      selectionRing.position.y = 0.025;
      group.add(selectionRing);

      disposableMaterials.push(
        trimHaloMat,
        coreMat,
        ringMatA,
        ringB.material,
        beaconMat,
        selRingMat
      );

      tier1.userData.stepKey = node.stepKey;
      tier2.userData.stepKey = node.stepKey;
      coreMesh.userData.stepKey = node.stepKey;
      shroud.userData.stepKey = node.stepKey;

      scene.add(group);
      nodeRigs.push({
        stepKey: node.stepKey,
        group,
        hitMesh: tier1,
        coreMesh,
        trimHalo,
        ringA,
        ringB,
        beaconMesh,
        selectionRing,
        nodeLight,
        anchorWorld: new THREE.Vector3(node.x, 2.38, node.z),
        targetLift: 0,
        currentLift: 0,
      });
    }

    // Bundled 4-rail fiber-optic conduits + HDR comet packets
    const conduitRigs: ConduitRig[] = [];
    const pulseCoreGeo = new THREE.SphereGeometry(0.068, 12, 12);
    const pulseHaloGeo = new THREE.SphereGeometry(0.14, 12, 12);
    const socketGeo = new RoundedBoxGeometry(0.56, 0.14, 0.36, 2, 0.03);
    disposableGeometries.push(pulseCoreGeo, pulseHaloGeo, socketGeo);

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

      // Bus termination sockets
      const startSocket = new THREE.Mesh(socketGeo, titaniumFinMat);
      startSocket.position.copy(start).addScaledVector(dir, 1.72).setY(0.07);
      startSocket.lookAt(end.x, 0.07, end.z);
      scene.add(startSocket);

      const endSocket = new THREE.Mesh(socketGeo, titaniumFinMat);
      endSocket.position.copy(end).addScaledVector(dir, -1.72).setY(0.07);
      endSocket.lookAt(start.x, 0.07, start.z);
      scene.add(endSocket);

      const railMaterials: THREE.MeshStandardMaterial[] = [];
      let centerCurve: THREE.CatmullRomCurve3 | null = null;

      for (const lateralOffset of [-0.21, -0.07, 0.07, 0.21]) {
        const shift = perp.clone().multiplyScalar(lateralOffset);
        const p0 = start.clone().addScaledVector(dir, 1.72).add(shift).setY(0.1);
        const p1 = mid1.clone().add(shift).setY(0.065);
        const p2 = mid2.clone().add(shift).setY(0.065);
        const p3 = end.clone().addScaledVector(dir, -1.72).add(shift).setY(0.1);
        const curve = new THREE.CatmullRomCurve3([p0, p1, p2, p3]);
        if (lateralOffset === -0.07) {
          centerCurve = curve;
        }
        const tubeGeo = new THREE.TubeGeometry(
          curve,
          30,
          Math.abs(lateralOffset) < 0.1 ? 0.032 : 0.02,
          8,
          false
        );
        const tubeMat = new THREE.MeshStandardMaterial({
          color: isDark ? 0x1e293b : 0xcfd9e6,
          roughness: 0.35,
          metalness: 0.45,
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
        const pulses: { core: THREE.Mesh; halo: THREE.Mesh; phase: number }[] = [];
        for (let i = 0; i < 3; i++) {
          const coreMat = new THREE.MeshBasicMaterial({
            color: 0x93c5fd,
            transparent: true,
            opacity: 0,
            toneMapped: false,
          });
          const haloMat = new THREE.MeshBasicMaterial({
            color: 0x2563eb,
            transparent: true,
            opacity: 0,
            blending: THREE.AdditiveBlending,
            depthWrite: false,
          });
          const core = new THREE.Mesh(pulseCoreGeo, coreMat);
          const halo = new THREE.Mesh(pulseHaloGeo, haloMat);
          scene.add(core);
          scene.add(halo);
          disposableMaterials.push(coreMat, haloMat);
          pulses.push({ core, halo, phase: i / 3 });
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

    // Subtle volumetric atmospheric dust motes
    const moteCount = 140;
    const motePositions = new Float32Array(moteCount * 3);
    for (let i = 0; i < moteCount; i++) {
      motePositions[i * 3] = (Math.random() - 0.5) * 34;
      motePositions[i * 3 + 1] = 0.6 + Math.random() * 7.5;
      motePositions[i * 3 + 2] = (Math.random() - 0.5) * 34;
    }
    const moteGeo = new THREE.BufferGeometry();
    moteGeo.setAttribute('position', new THREE.BufferAttribute(motePositions, 3));
    const moteMat = new THREE.PointsMaterial({
      color: isDark ? 0x38bdf8 : 0x60a5fa,
      size: isDark ? 0.085 : 0.06,
      transparent: true,
      opacity: isDark ? 0.45 : 0.28,
      depthWrite: false,
    });
    const dustField = new THREE.Points(moteGeo, moteMat);
    scene.add(dustField);
    disposableGeometries.push(moteGeo);
    disposableMaterials.push(moteMat);

    // Raycaster interaction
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

    focusNodeRef.current = (stepKey: string) => {
      const targetPos = nodePosMap.get(stepKey);
      if (!targetPos) {
        return;
      }
      startCameraGlide(
        new THREE.Vector3(targetPos.x + 5.6, 6.2, targetPos.z + 7.4),
        new THREE.Vector3(targetPos.x, 0.9, targetPos.z)
      );
    };

    const handlePointerDown = (e: PointerEvent) => {
      pointerDownPos = { x: e.clientX, y: e.clientY };
      isTweeningCamera = false;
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

    const handleDoubleClick = (e: MouseEvent) => {
      const hit = getStepKeyAtPointer(e.clientX, e.clientY);
      if (hit && focusNodeRef.current) {
        onSelectRef.current(hit);
        focusNodeRef.current(hit);
      }
    };

    renderer.domElement.addEventListener('pointerdown', handlePointerDown);
    renderer.domElement.addEventListener('pointermove', handlePointerMove);
    renderer.domElement.addEventListener('pointerup', handlePointerUp);
    renderer.domElement.addEventListener('dblclick', handleDoubleClick);

    const handleResize = () => {
      if (!container) return;
      const w = container.clientWidth || window.innerWidth;
      const h = container.clientHeight || window.innerHeight;
      camera.aspect = w / h;
      camera.updateProjectionMatrix();
      renderer.setSize(w, h);
      composer.setSize(w, h);
      bloomPass.setSize(w, h);
    };
    window.addEventListener('resize', handleResize);

    // Frame animation loop
    let frameId = 0;
    const clock = new THREE.Clock();
    const projVec = new THREE.Vector3();

    const animate = () => {
      frameId = requestAnimationFrame(animate);
      const delta = Math.min(clock.getDelta(), 0.05);
      const elapsed = clock.getElapsedTime();

      if (isTweeningCamera) {
        cameraTweenProgress = Math.min(1, cameraTweenProgress + delta * 2.5);
        const ease = 1 - Math.pow(1 - cameraTweenProgress, 3);
        camera.position.lerpVectors(tweenStartPos, tweenGoalPos, ease);
        controls.target.lerpVectors(tweenStartTarget, tweenGoalTarget, ease);
        if (cameraTweenProgress >= 1) {
          isTweeningCamera = false;
        }
      }

      const taskMap = new Map<string, TaskSummaryResponse>();
      let runningCount = 0;
      for (const task of tasksRef.current) {
        taskMap.set(task.stepKey, task);
        if (task.status === 'RUNNING') {
          runningCount++;
        }
      }

      const monumentSpeed = runningCount > 0 ? 1.4 : 0.3;
      corePoly.rotation.y += delta * monumentSpeed;
      corePoly.rotation.x = Math.sin(elapsed * 0.7) * 0.16;
      cageLines.rotation.y -= delta * monumentSpeed * 0.65;
      gyroOuter.rotation.x = Math.PI / 3 + Math.sin(elapsed * 0.9) * 0.22;
      gyroOuter.rotation.z += delta * monumentSpeed * 1.45;
      gyroInner.rotation.y -= delta * monumentSpeed * 1.1;
      monumentLight.intensity +=
        ((runningCount > 0 ? (isDark ? 6.5 : 3.2) : isDark ? 2.8 : 1.1) -
          monumentLight.intensity) *
        0.08;

      dustField.rotation.y += delta * 0.025;

      const rect = renderer.domElement.getBoundingClientRect();

      for (const rig of nodeRigs) {
        const task = taskMap.get(rig.stepKey);
        const status: TaskStatus = task?.status ?? 'PENDING';
        const colorHex = STATUS_COLORS[status];
        const isSelected = selectedRef.current === rig.stepKey;
        const isHovered = hoveredStepKey === rig.stepKey;

        rig.targetLift = isSelected ? 0.24 : isHovered ? 0.11 : status === 'RUNNING' ? 0.09 : 0;
        rig.currentLift += (rig.targetLift - rig.currentLift) * 0.12;
        rig.group.position.y = rig.currentLift;

        const coreMat = rig.coreMesh.material as THREE.MeshStandardMaterial;
        coreMat.emissive.setHex(colorHex);
        const targetCoreGlow =
          status === 'RUNNING'
            ? (isDark ? 2.4 : 1.75) + Math.sin(elapsed * 5.2) * 0.45
            : status === 'SUCCEEDED'
              ? isDark
                ? 1.4
                : 0.9
              : status === 'FAILED'
                ? (isDark ? 2.2 : 1.6) + Math.sin(elapsed * 6.5) * 0.4
                : status === 'RETRY_SCHEDULED'
                  ? 1.25
                  : status === 'READY'
                    ? 0.85
                    : 0.08;
        coreMat.emissiveIntensity += (targetCoreGlow - coreMat.emissiveIntensity) * 0.15;

        const trimMat = rig.trimHalo.material as THREE.MeshStandardMaterial;
        trimMat.color.setHex(colorHex);
        trimMat.emissive.setHex(colorHex);
        trimMat.emissiveIntensity =
          status === 'PENDING' ? 0.05 : status === 'RUNNING' ? 0.82 : 0.42;

        const beaconMat = rig.beaconMesh.material as THREE.MeshStandardMaterial;
        beaconMat.emissive.setHex(colorHex);
        beaconMat.emissiveIntensity = status === 'PENDING' ? 0.2 : isDark ? 2.2 : 1.45;

        const ringMatA = rig.ringA.material as THREE.MeshStandardMaterial;
        const ringMatB = rig.ringB.material as THREE.MeshStandardMaterial;
        ringMatA.emissive.setHex(colorHex);
        ringMatA.emissiveIntensity = status === 'RUNNING' ? 1.1 : 0.35;
        ringMatB.emissive.setHex(colorHex);
        ringMatB.emissiveIntensity = status === 'RUNNING' ? 0.85 : 0.25;

        rig.nodeLight.color.setHex(colorHex);
        const targetLightIntensity =
          status === 'PENDING'
            ? 0
            : status === 'RUNNING'
              ? (isDark ? 4.2 : 2.2) + Math.sin(elapsed * 5.2) * 0.6
              : isDark
                ? 2.2
                : 1.0;
        rig.nodeLight.intensity += (targetLightIntensity - rig.nodeLight.intensity) * 0.12;

        if (status === 'RUNNING') {
          rig.coreMesh.rotation.y += delta * 2.1;
          rig.ringA.rotation.z += delta * 2.5;
          rig.ringB.rotation.x += delta * 2.0;
          rig.ringA.scale.setScalar(1.05 + Math.sin(elapsed * 4.8) * 0.06);
        } else {
          rig.coreMesh.rotation.y += delta * 0.28;
          rig.ringA.rotation.z += delta * 0.32;
          rig.ringB.rotation.x -= delta * 0.18;
          rig.ringA.scale.setScalar(1.0);
        }

        const selMat = rig.selectionRing.material as THREE.MeshBasicMaterial;
        selMat.color.setHex(isSelected ? 0x2563eb : 0x38bdf8);
        selMat.opacity += ((isSelected ? 0.92 : isHovered ? 0.42 : 0) - selMat.opacity) * 0.18;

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

      for (const conduit of conduitRigs) {
        const parentTask = taskMap.get(conduit.fromStepKey);
        const childTask = taskMap.get(conduit.toStepKey);
        const parentSucceeded = parentTask?.status === 'SUCCEEDED';
        const childBlocked =
          childTask?.status === 'FAILED' || childTask?.status === 'UPSTREAM_FAILED';

        const activeFlow =
          parentSucceeded &&
          childTask &&
          (childTask.status === 'READY' ||
            childTask.status === 'RUNNING' ||
            childTask.status === 'SUCCEEDED');

        const railColor = childBlocked
          ? 0xfca5a5
          : parentSucceeded
            ? 0x93c5fd
            : isDark
              ? 0x1e293b
              : 0xcfd9e6;
        const railEmissive = childBlocked ? 0xef4444 : parentSucceeded ? 0x2563eb : 0x000000;
        const railEmissiveIntensity = childBlocked
          ? 0.45
          : activeFlow
            ? isDark
              ? 1.1
              : 0.65
            : 0.0;

        for (const mat of conduit.railMaterials) {
          mat.color.setHex(railColor);
          mat.emissive.setHex(railEmissive);
          mat.emissiveIntensity += (railEmissiveIntensity - mat.emissiveIntensity) * 0.12;
        }

        for (const pulse of conduit.pulses) {
          const coreMat = pulse.core.material as THREE.MeshBasicMaterial;
          const haloMat = pulse.halo.material as THREE.MeshBasicMaterial;
          if (activeFlow) {
            pulse.phase = (pulse.phase + delta * 0.6) % 1;
            const pt = conduit.curve.getPointAt(pulse.phase);
            pulse.core.position.copy(pt).setY(pt.y + 0.045);
            pulse.halo.position.copy(pulse.core.position);
            const activeHex = childTask?.status === 'SUCCEEDED' ? 0x38bdf8 : 0x60a5fa;
            coreMat.color.setHex(0xffffff);
            haloMat.color.setHex(activeHex);
            coreMat.opacity = 0.96;
            haloMat.opacity = isDark ? 0.65 : 0.42;
          } else {
            coreMat.opacity = 0;
            haloMat.opacity = 0;
          }
        }
      }

      controls.update();
      composer.render();
    };

    animate();

    return () => {
      cancelAnimationFrame(frameId);
      window.removeEventListener('resize', handleResize);
      renderer.domElement.removeEventListener('pointerdown', handlePointerDown);
      renderer.domElement.removeEventListener('pointermove', handlePointerMove);
      renderer.domElement.removeEventListener('pointerup', handlePointerUp);
      renderer.domElement.removeEventListener('dblclick', handleDoubleClick);
      controlsRef.current = null;
      controls.dispose();
      composer.dispose();
      envRT.dispose();
      roomEnv.dispose();
      pmremGenerator.dispose();
      floorTex.dispose();
      disposableGeometries.forEach((g) => g.dispose());
      disposableMaterials.forEach((m) => m.dispose());
      renderer.dispose();
    };
  }, [workflow, sceneTheme]);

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

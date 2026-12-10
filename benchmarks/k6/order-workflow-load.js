import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE_URL = __ENV.SUTRA_API_URL || 'http://localhost:8080';
const API_KEY = __ENV.SUTRA_API_KEY || '';
const BEARER_TOKEN = __ENV.SUTRA_BEARER_TOKEN || '';
const TENANT_ID = __ENV.SUTRA_TENANT_ID || '';
const MULTI_TENANT = __ENV.SUTRA_MULTI_TENANT === '1';
const RUN_PREFIX = __ENV.K6_RUN_ID || String(Date.now());

function buildHeaders(extra) {
  const headers = { 'Content-Type': 'application/json' };
  if (BEARER_TOKEN) {
    headers.Authorization = `Bearer ${BEARER_TOKEN}`;
  } else if (API_KEY) {
    headers['X-Sutra-Api-Key'] = API_KEY;
  }
  const effectiveTenant = MULTI_TENANT && __VU > 0 ? `k6-tenant-${__VU}` : TENANT_ID;
  if (effectiveTenant) {
    headers['X-Sutra-Tenant-Id'] = effectiveTenant;
  }
  return Object.assign(headers, extra || {});
}

export const options = {
  scenarios: {
    workflow_burst: {
      executor: 'ramping-vus',
      startVUs: 2,
      stages: [
        { duration: '15s', target: 10 },
        { duration: '30s', target: 25 },
        { duration: '15s', target: 0 },
      ],
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<500'],
  },
};

export function setup() {
  const listRes = http.get(`${BASE_URL}/api/v1/workflows?limit=25`, { headers: buildHeaders() });
  check(listRes, { 'workflows list reachable': (r) => r.status === 200 });

  const existing = JSON.parse(listRes.body);
  const found = existing.find((wf) => wf.name === 'order-workflow');
  if (found) {
    return { workflowId: found.id };
  }

  const createPayload = JSON.stringify({
    name: 'order-workflow',
    description: 'k6 benchmark diamond workflow',
    steps: [
      { stepKey: 'validate-payment', name: 'Validate Payment', taskType: 'payment.validate' },
      { stepKey: 'reserve-inventory', name: 'Reserve Inventory', taskType: 'inventory.reserve' },
      { stepKey: 'fraud-check', name: 'Fraud Check', taskType: 'fraud.check' },
      { stepKey: 'arrange-shipment', name: 'Arrange Shipment', taskType: 'shipping.arrange' },
      { stepKey: 'send-confirmation', name: 'Send Confirmation', taskType: 'notification.send' },
    ],
    edges: [
      { fromStepKey: 'validate-payment', toStepKey: 'reserve-inventory' },
      { fromStepKey: 'validate-payment', toStepKey: 'fraud-check' },
      { fromStepKey: 'reserve-inventory', toStepKey: 'arrange-shipment' },
      { fromStepKey: 'fraud-check', toStepKey: 'arrange-shipment' },
      { fromStepKey: 'arrange-shipment', toStepKey: 'send-confirmation' },
    ],
  });

  const createRes = http.post(`${BASE_URL}/api/v1/workflows`, createPayload, {
    headers: buildHeaders(),
  });
  check(createRes, { 'workflow registered (201)': (r) => r.status === 201 });
  return { workflowId: JSON.parse(createRes.body).id };
}

export default function (data) {
  const idemKey = `${RUN_PREFIX}-${__VU}-${__ITER}`;
  const runBody = JSON.stringify({
    orderId: `ord-${__VU}-${__ITER}`,
    amountCents: 14900,
  });

  const startRes = http.post(
    `${BASE_URL}/api/v1/workflows/${data.workflowId}/runs`,
    runBody,
    {
      headers: buildHeaders({ 'Idempotency-Key': idemKey }),
    }
  );
  check(startRes, { 'run started (201)': (r) => r.status === 201 });

  const runId = JSON.parse(startRes.body).id;
  if (runId) {
    const getRes = http.get(`${BASE_URL}/api/v1/runs/${runId}`, { headers: buildHeaders() });
    check(getRes, { 'run readable (200)': (r) => r.status === 200 });
  }
  sleep(0.2);
}

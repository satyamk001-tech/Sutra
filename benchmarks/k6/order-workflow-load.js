import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE_URL = __ENV.SUTRA_API_URL || 'http://localhost:8080';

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
  const listRes = http.get(`${BASE_URL}/api/workflows?limit=25`);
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

  const createRes = http.post(`${BASE_URL}/api/workflows`, createPayload, {
    headers: { 'Content-Type': 'application/json' },
  });
  check(createRes, { 'workflow registered (201)': (r) => r.status === 201 });
  return { workflowId: JSON.parse(createRes.body).id };
}

export default function (data) {
  const idemKey = `k6-${__VU}-${__ITER}`;
  const runBody = JSON.stringify({
    orderId: `ord-${__VU}-${__ITER}`,
    amountCents: 14900,
  });

  const startRes = http.post(
    `${BASE_URL}/api/workflows/${data.workflowId}/runs`,
    runBody,
    {
      headers: {
        'Content-Type': 'application/json',
        'Idempotency-Key': idemKey,
      },
    }
  );
  check(startRes, { 'run started (201)': (r) => r.status === 201 });

  const runId = JSON.parse(startRes.body).id;
  if (runId) {
    const getRes = http.get(`${BASE_URL}/api/runs/${runId}`);
    check(getRes, { 'run readable (200)': (r) => r.status === 200 });
  }
  sleep(0.2);
}

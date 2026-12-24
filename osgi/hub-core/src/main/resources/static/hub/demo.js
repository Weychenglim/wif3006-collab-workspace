import { mountHub } from './hub.js';

const root = document.querySelector('#hub');
const member = document.querySelector('#demo-member');
let dispose = () => {};
fetch('../runtime').then(response => {
  if (!response.ok) throw new Error('Runtime unavailable');
  return response.text();
}).then(runtime => {
  document.querySelector('#runtime').textContent = runtime;
}).catch(() => {
  document.querySelector('#runtime').textContent = 'Runtime unavailable';
});

function mount() {
  const actor = member.value;
  dispose();
  dispose = mountHub(root, {
    async request(method, path = '', body) {
      const response = await fetch('../workspaces/studio/hub' + path, {
        method,
        headers: { 'Content-Type': 'application/json', 'X-Hub-Demo-Actor': actor },
        body: body === undefined ? undefined : JSON.stringify(body),
        cache: 'no-store',
      });
      if (response.status === 204) return null;
      const payload = await response.json();
      if (!response.ok) throw new Error(payload.message || 'The request could not be completed.');
      return payload;
    },
  });
}
member.addEventListener('change', mount);
mount();

import { mountHub } from './hub.js';

const workspaces = document.querySelector('#workspace');
const hub = document.querySelector('#hub');
const status = document.querySelector('#polls-status');
const workspaceLink = document.querySelector('#polls-workspace-link');
let dispose = () => {};

async function request(url, method = 'GET', data) {
  const response = await fetch(url, {
    method,
    body: data === undefined ? undefined : JSON.stringify(data),
    headers: data === undefined ? undefined : { 'Content-Type': 'application/json' },
    cache: 'no-store',
  });
  if (response.status === 204) return null;
  const payload = await response.json();
  if (!response.ok) {
    const error = new Error(payload.message || 'The request could not be completed.');
    error.status = response.status;
    throw error;
  }
  return payload;
}

function mountWorkspace() {
  dispose();
  const endpoint = '/api/workspaces/' + encodeURIComponent(workspaces.value) + '/hub';
  dispose = mountHub(hub, {
    request: (method, path = '', data) => request(endpoint + path, method, data),
  });
}

async function loadWorkspaces() {
  try {
    const session = await request('/api/auth/me');
    if (session.workspaces.length === 0) {
      status.textContent = 'Create or join a workspace to open team polls.';
      workspaceLink.hidden = false;
      return;
    }
    workspaces.replaceChildren(...session.workspaces.map(workspace =>
      new Option(workspace.name, workspace.id, false, workspace.id === session.activeWorkspaceId)));
    workspaces.disabled = false;
    status.hidden = true;
    mountWorkspace();
  } catch (error) {
    status.textContent = error.status === 401 ? 'Sign in to open team polls.' : error.message;
    workspaceLink.hidden = false;
  }
}

workspaces.addEventListener('change', mountWorkspace);
loadWorkspaces();

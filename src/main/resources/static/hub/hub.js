const escape = value => String(value ?? '').replace(/[&<>"']/g,
  char => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[char]);
const time = value => new Date(value).toLocaleString(undefined,
  { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });

const sectionIcons = {
  polls: '<path d="M5 19V9m7 10V5m7 14v-7"/>',
  inbox: '<path d="M4 13 7 5h10l3 8v6H4z"/><path d="M4 13h5l2 3h2l2-3h5"/>',
  activity: '<path d="M3 12h4l3-7 4 14 3-7h4"/>',
};
const sectionIcon = name => `<span class="hub-section-icon" aria-hidden="true"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">${sectionIcons[name]}</svg></span>`;

function renderPoll(poll, canEditPolls) {
  const checked = poll.myVote !== null;
  const options = poll.options.map((option, index) => {
    const percentage = poll.votes ? Math.round(option.votes * 100 / poll.votes) : 0;
    return `<div class="hub-option">
      <div class="hub-option-content">
        <div class="hub-option-label"><span>${escape(option.label)}${poll.myVote === index ? ' · Your vote' : ''}</span>
          <span class="hub-result">${option.votes} · ${percentage}%</span></div>
        <div class="hub-meter"><span style="width:${percentage}%"></span></div>
      </div>
      ${poll.closed || checked || !canEditPolls ? '' : `<button type="button" class="hub-quiet" data-action="vote" data-id="${escape(poll.id)}"
        data-option="${index}" aria-label="Vote for ${escape(option.label)}">Vote</button>`}
    </div>`;
  }).join('');
  return `<article class="hub-poll">
    <div class="hub-row"><span class="hub-tag ${poll.closed ? '' : 'hub-open'}">${poll.closed ? 'Closed' : 'Open'}</span>
      <small>${poll.votes} ${poll.votes === 1 ? 'vote' : 'votes'}</small></div>
    <h3>${escape(poll.question)}</h3>
    <div class="hub-options">${options}</div>
    ${poll.canClose ? `<div class="hub-poll-footer"><button type="button" class="hub-quiet" data-action="close" data-id="${escape(poll.id)}">Close poll</button></div>` : ''}
  </article>`;
}

function renderAlert(alert) {
  return `<li class="${alert.read ? '' : 'hub-unread'}"><div class="hub-row">
    <strong>${escape(alert.channel)}</strong><small>${escape(time(alert.time))}</small></div>
    <p>${escape(alert.message)}</p>
    ${alert.read ? '<small>Read</small>' : `<button type="button" class="hub-quiet" data-action="read" data-id="${escape(alert.id)}">Mark read</button>`}
  </li>`;
}

export function mountHub(root, { request }) {
  root.classList.add('hub-shell');
  let dashboard;
  let disposed = false;
  let busy = false;
  let notice = '';
  let failed = false;
  let draftOpen = false;
  let draftQuestion = '';
  let draftOptions = ['', ''];

  function render() {
    const toolbar = `<header class="hub-heading"><div><h1>Team Polls &amp; Notification Hub</h1>
      ${dashboard ? `<p>Signed in as ${escape(dashboard.member)}</p>` : ''}</div>
      <button type="button" class="hub-quiet" data-action="refresh">Refresh</button></header>`;
    const status = `<div class="hub-status ${failed ? 'hub-error' : ''}" role="${failed ? 'alert' : 'status'}">${escape(notice)}</div>`;
    if (!dashboard) {
      root.innerHTML = toolbar + status;
      return;
    }
    const newPoll = draftOpen ? `<form class="hub-form" id="publish-poll">
      <label>Question <input name="question" required maxlength="160" value="${escape(draftQuestion)}"></label>
      <div class="hub-input-grid">${draftOptions.map((option, index) =>
        `<label>Option ${index + 1}<input name="option" required maxlength="80" value="${escape(option)}"></label>`).join('')}</div>
      <div class="hub-actions">
        ${draftOptions.length < 6 ? '<button type="button" class="hub-quiet" data-action="add">Add option</button>' : ''}
        <button type="button" class="hub-quiet" data-action="draft">Cancel</button>
        <button class="hub-primary">Publish poll</button>
      </div></form>` : '';
    root.innerHTML = toolbar + status + `<div class="hub-grid">
      <section aria-labelledby="poll-title">
        <div class="hub-section-title"><h2 id="poll-title">${sectionIcon('polls')}Team polls</h2>
          ${draftOpen || !dashboard.canEditPolls ? '' : '<button type="button" class="hub-primary" data-action="draft">New poll</button>'}</div>
        ${newPoll}
        <div class="hub-polls">${dashboard.polls.map(poll => renderPoll(poll, dashboard.canEditPolls)).join('') || '<p class="hub-empty">No polls yet.</p>'}</div>
      </section>
      <aside class="hub-side">
        <section class="hub-panel" aria-labelledby="inbox-title">
          <div class="hub-section-title"><h2 id="inbox-title">${sectionIcon('inbox')}Inbox</h2>
            <span class="hub-badge" aria-label="${dashboard.unread} unread">${dashboard.unread} unread</span></div>
          <div class="hub-inbox-settings">
            <label><input type="checkbox" data-mute ${dashboard.muted ? 'checked' : ''}> Mute new poll alerts</label>
            <small>Dispatcher · ${escape(dashboard.dispatcher)}</small></div>
          ${dashboard.unread ? '<button type="button" data-action="read-all" class="hub-quiet hub-read-all">Mark all read</button>' : ''}
          <ul class="hub-list">${dashboard.alerts.map(renderAlert).join('') || '<li>No poll alerts yet.</li>'}</ul>
        </section>
        <section class="hub-panel" aria-labelledby="activity-title">
          <div class="hub-section-title"><h2 id="activity-title">${sectionIcon('activity')}Activity timeline</h2></div>
          <ol class="hub-list hub-activity">${dashboard.activity.map(item => `<li><div class="hub-row">
            <strong>${escape(item.action)}</strong><small>${escape(time(item.time))}</small></div>
            <p>${escape(item.detail)}</p></li>`).join('') || '<li>No activity yet.</li>'}</ol>
        </section>
      </aside>
    </div>`;
  }

  function captureDraft() {
    const form = root.querySelector('#publish-poll');
    if (!form) return;
    const data = new FormData(form);
    draftQuestion = data.get('question');
    draftOptions = data.getAll('option');
  }

  async function run(action, success = '') {
    if (busy || disposed) return;
    captureDraft();
    busy = true;
    root.setAttribute('aria-busy', 'true');
    try {
      if (action) await action();
      dashboard = await request('GET');
      notice = success;
      failed = false;
    } catch (error) {
      notice = error.message || 'The request could not be completed.';
      failed = true;
    } finally {
      busy = false;
      if (!disposed) {
        root.removeAttribute('aria-busy');
        render();
      }
    }
  }

  function click(event) {
    const control = event.target.closest('button[data-action]');
    if (!control || busy) return;
    const { action, id, option } = control.dataset;
    const key = id ? encodeURIComponent(id) : '';
    switch (action) {
      case 'refresh': run(); break;
      case 'draft':
        captureDraft();
        draftOpen = !draftOpen;
        render();
        if (draftOpen) root.querySelector('[name="question"]').focus();
        break;
      case 'add':
        captureDraft();
        if (draftOptions.length >= 6) break;
        draftOptions.push('');
        render();
        [...root.querySelectorAll('[name="option"]')].at(-1).focus();
        break;
      case 'vote': run(() => request('PUT', `/polls/${key}/vote`, { option: Number(option) }), 'Vote recorded.'); break;
      case 'close': run(() => request('PUT', `/polls/${key}/close`), 'Poll closed.'); break;
      case 'read': run(() => request('PUT', `/alerts/${key}/read`), 'Alert marked read.'); break;
      case 'read-all': run(() => request('PUT', '/alerts/read'), 'All alerts marked read.'); break;
    }
  }

  function change(event) {
    if (!event.target.matches('[data-mute]')) return;
    if (busy) {
      event.target.checked = dashboard.muted;
      return;
    }
    const muted = event.target.checked;
    run(() => request('PUT', '/mute', { muted }), muted ? 'New poll alerts muted.' : 'New poll alerts unmuted.');
  }

  function submit(event) {
    if (event.target.id !== 'publish-poll') return;
    event.preventDefault();
    run(async () => {
      await request('POST', '/polls', { question: draftQuestion, options: draftOptions });
      draftOpen = false;
      draftQuestion = '';
      draftOptions = ['', ''];
    }, 'Poll published.');
  }

  root.addEventListener('click', click);
  root.addEventListener('change', change);
  root.addEventListener('submit', submit);
  notice = 'Loading workspace hub…';
  render();
  run();
  return () => {
    disposed = true;
    root.removeEventListener('click', click);
    root.removeEventListener('change', change);
    root.removeEventListener('submit', submit);
    root.removeAttribute('aria-busy');
    root.replaceChildren();
  };
}

'use strict';

const rows = document.getElementById('events');
const eventStatus = document.getElementById('status');
const refresh = document.getElementById('refresh');
const clock = new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai', month: 'numeric', day: 'numeric',
    hour: '2-digit', minute: '2-digit',
});

function eventRow(event) {
    const row = document.createElement('li');
    const start = new Date(event.start_at);
    const time = document.createElement('time');
    time.dateTime = start.toISOString();
    time.textContent = clock.format(start);
    const detail = document.createElement('div');
    const title = document.createElement('h3');
    title.textContent = event.title;
    const place = document.createElement('p');
    place.textContent = event.location + (event.cancelled ? ' · 已取消' : '');
    detail.append(title, place);
    row.append(time, detail);
    return row;
}

async function load() {
    refresh.disabled = true;
    eventStatus.hidden = false;
    eventStatus.textContent = '正在加载活动…';
    try {
        const response = await fetch('./api/events', { credentials: 'omit', cache: 'no-store' });
        if (!response.ok) throw new Error('Events request failed');
        const { events } = await response.json();
        rows.replaceChildren(...events.map(eventRow));
        eventStatus.textContent = events.length ? '' : '暂时没有公开活动。';
        eventStatus.hidden = events.length > 0;
    } catch {
        eventStatus.textContent = '暂时无法加载活动，请稍后刷新。';
    } finally {
        refresh.disabled = false;
    }
}

refresh.addEventListener('click', load);
load();

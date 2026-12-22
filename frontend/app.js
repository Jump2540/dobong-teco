/* 도봉 테코 — Monochrome Hybrid Control Console */
(function () {
  'use strict';

  const STORAGE_KEY = 'dobong_teco_state_v1';
  const DEFAULT_FACILITIES = [
    {
      cId: '05', name: '다락원체육공원', openStartDay: '23', openTimeHm: '0900', minHoursDefault: 1, maxHours: 4,
      courts: [
        { name: '실내코트1', tcode: '01903901', group: 'indoor', minHours: 1, weekdayRate: 12500, peakRate: 16250 },
        { name: '실내코트2', tcode: '01903902', group: 'indoor', minHours: 1, weekdayRate: 12500, peakRate: 16250 },
        { name: '실내코트3', tcode: '01903903', group: 'indoor', minHours: 1, weekdayRate: 12500, peakRate: 16250 },
        { name: '실외코트4', tcode: '02203901', group: 'outdoor', minHours: 1, weekdayRate: 4000, peakRate: 5200 },
        { name: '실외코트5', tcode: '02203902', group: 'outdoor', minHours: 1, weekdayRate: 4000, peakRate: 5200 },
        { name: '실외코트6', tcode: '02203903', group: 'outdoor', minHours: 1, weekdayRate: 4000, peakRate: 5200 },
        { name: '실외코트7', tcode: '02203904', group: 'outdoor', minHours: 1, weekdayRate: 4000, peakRate: 5200 },
        { name: '실외코트8', tcode: '02203905', group: 'outdoor', minHours: 1, weekdayRate: 4000, peakRate: 5200 },
        { name: '다락원축구장', tcode: '02100801', group: 'soccer', minHours: 2, weekdayRate: 0, peakRate: 0 }
      ]
    },
    {
      cId: '01', name: '창동문화체육센터', openStartDay: '16', openTimeHm: '1000', minHoursDefault: 1, maxHours: 4,
      courts: [
        { name: 'G.X 스튜디오', tcode: '02605201', group: 'studio', minHours: 1, weekdayRate: 0, peakRate: 0 },
        { name: '풋살구장', tcode: '02505301', group: 'futsal', minHours: 2, weekdayRate: 0, peakRate: 0 },
        { name: '스크린1', tcode: '02805901', group: 'screen', minHours: 1, weekdayRate: 0, peakRate: 0 },
        { name: '스크린2', tcode: '02805902', group: 'screen', minHours: 1, weekdayRate: 0, peakRate: 0 },
        { name: '스크린3', tcode: '02805903', group: 'screen', minHours: 1, weekdayRate: 0, peakRate: 0 }
      ]
    },
    {
      cId: '02', name: '도봉동 실내스포츠센터', openStartDay: '23', openTimeHm: '1000', minHoursDefault: 2, maxHours: 4,
      courts: [{ name: '실내체육관', tcode: '00603001', group: 'gym', minHours: 2, weekdayRate: 0, peakRate: 0 }]
    },
    {
      cId: '07', name: '창골운동장', openStartDay: '16', openTimeHm: '1600', minHoursDefault: 2, maxHours: 4,
      courts: [
        { name: '창골축구장', tcode: '02300801', group: 'soccer', minHours: 2, weekdayRate: 0, peakRate: 0 },
        { name: '창골풋살구장', tcode: '02400801', group: 'futsal', minHours: 2, weekdayRate: 0, peakRate: 0 }
      ]
    },
    { cId: '11', name: '도봉동 실내스포츠센터 별관', openStartDay: '10', openTimeHm: '0900', minHoursDefault: 1, maxHours: 4, courts: [] },
    { cId: '12', name: '쌍문종합체육센터', openStartDay: '22', openTimeHm: '1000', minHoursDefault: 3, maxHours: 4, courts: [] }
  ];

  const bridge = (typeof window !== 'undefined' && window.AndroidBridge) ? window.AndroidBridge : null;

  let facilities = DEFAULT_FACILITIES.slice();
  let slotCallbacks = {};
  let reqSeq = 1;
  let toastTimer = null;
  let activeTab = 'exec';
  let activeRsvSub = 'server';
  let taskFilter = 'all';
  let runningBatchId = null;
  let wizardStep = 1;
  let wizardEditingId = null;
  let wizardSelectedCourt = '실내코트1';
  let allocSelectedCourts = ['실외코트4', '실외코트5'];

  const state = loadState();
  let scheduler = { isScheduled: false, targetTimestamp: 0, rawTargetTimestamp: 0, isDryRun: true, retryCount: 6 };
  let endpoints = { clockSkewMs: 0, clockSyncEnabled: true, lastSyncedAt: '' };
  let network = { isOnline: true, transport: 'WIFI', summaryText: '온라인' };
  let policy = { executionTier: 'OPTIMAL', batteryOptimizationIgnored: true, canScheduleExactAlarms: true, canPostNotifications: true, isPowerSaveMode: false, warnings: [], oemGuideTitle: '표준 Android 안내', oemGuideSteps: '백그라운드 제한 없음 및 정확한 알람 허용을 권장합니다.' };

  function pad2(n) { return String(n).padStart(2, '0'); }
  function esc(s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }
  function $(id) { return document.getElementById(id); }

  function defaultOpenIsoKst(day = 23, hour = 9, minute = 0) {
    const now = new Date();
    const kst = new Date(now.getTime() + 9 * 3600000);
    let y = kst.getUTCFullYear();
    let m = kst.getUTCMonth();
    const candUtc = Date.UTC(y, m, day, hour - 9, minute, 0);
    if (candUtc <= now.getTime()) {
      m += 1;
      if (m > 11) { m = 0; y += 1; }
    }
    return `${y}-${pad2(m + 1)}-${pad2(day)}T${pad2(hour)}:${pad2(minute)}:00`;
  }

  function datePlusDays(days) {
    const now = new Date(Date.now() + 9 * 3600000 + days * 86400000);
    return `${now.getUTCFullYear()}-${pad2(now.getUTCMonth() + 1)}-${pad2(now.getUTCDate())}`;
  }

  function parseKstIsoMs(raw) {
    if (!raw) return 0;
    let s = String(raw).trim().replace(' ', 'T');
    if (/^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}$/.test(s)) s += ':00';
    if (!/[+-]\d{2}:\d{2}|Z$/.test(s)) s += '+09:00';
    const ms = Date.parse(s);
    return Number.isFinite(ms) ? ms : 0;
  }

  function formatKstDisplay(ms) {
    const d = new Date(ms + 9 * 3600000);
    return `${d.getUTCFullYear()}-${pad2(d.getUTCMonth() + 1)}-${pad2(d.getUTCDate())} ${pad2(d.getUTCHours())}:${pad2(d.getUTCMinutes())}:${pad2(d.getUTCSeconds())}`;
  }

  function formatCountdown(ms) {
    const clamped = Math.max(0, ms);
    const totalSec = Math.floor(clamped / 1000);
    const h = Math.floor(totalSec / 3600);
    const m = Math.floor((totalSec % 3600) / 60);
    const s = totalSec % 60;
    const d = Math.floor((clamped % 1000) / 100);
    return `${pad2(h)}:${pad2(m)}:${pad2(s)}.${d}`;
  }

  function getFacility(cId) {
    return facilities.find((f) => f.cId === cId) || facilities[0];
  }

  function isWeekendDate(ymd) {
    const ms = Date.parse(`${ymd}T00:00:00+09:00`);
    if (!Number.isFinite(ms)) return false;
    const day = new Date(ms + 9 * 3600000).getUTCDay();
    return day === 0 || day === 6;
  }

  function validateRuleLocal(cId, dateStr, courtName, startHour, endHour) {
    const fac = getFacility(cId);
    const issues = [];
    const warnings = [];
    if (!/^\d{4}-\d{2}-\d{2}$/.test(dateStr || '')) issues.push('날짜 형식을 확인하세요.');
    const today = datePlusDays(0);
    if (dateStr && dateStr < today) issues.push('지난 날짜는 예약할 수 없습니다.');
    if (dateStr && dateStr === today) issues.push('도봉 시설은 당일 온라인 예약이 불가합니다.');
    const span = endHour - startHour;
    if (startHour < 6 || endHour > 22 || span <= 0) issues.push('운영시간은 06:00~22:00입니다.');
    if (span > fac.maxHours) issues.push(`1회 최대 연속 ${fac.maxHours}시간까지 예약 가능합니다.`);
    const courtObj = fac.courts.find((c) => c.name === courtName);
    const minH = courtObj ? courtObj.minHours : fac.minHoursDefault;
    if (span > 0 && span < minH) issues.push(`${courtName}은(는) 최소 ${minH}시간 이상 선택해야 합니다.`);
    if (cId === '05' && courtName && courtName.startsWith('실내코트')) {
      const wknd = isWeekendDate(dateStr);
      if (!wknd && startHour <= 12 && endHour > 12) issues.push('실내코트 평일 12:00~13:00은 클리닝타임입니다.');
      if (wknd && endHour > 21) issues.push('실내코트 주말은 21:00 마감입니다.');
    }
    if (cId === '05' && courtName === '다락원축구장') warnings.push('축구장은 팀 회원 전용일 수 있습니다.');

    let estWon = 0;
    if (courtObj && span > 0) {
      const wknd = isWeekendDate(dateStr);
      for (let h = startHour; h < endHour; h++) {
        const isNight = h >= 18 || h < 6;
        estWon += (wknd || isNight) ? courtObj.peakRate : courtObj.weekdayRate;
      }
    }
    return { valid: issues.length === 0, issues, warnings, estWon, hours: Math.max(0, span) };
  }

  function defaultState() {
    return {
      darkTheme: true,
      mode: 'dry_run',
      targetOpenIso: defaultOpenIsoKst(23, 9, 0),
      retryCount: 6,
      swarm: { agentCount: 1, staggerMs: 40, enableScout: true, retryIntervalMs: 450, watchIntervalSec: 20, useDiscount: false },
      accounts: [],
      tasks: [],
      reservations: [],
      lastReport: null
    };
  }

  function loadState() {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) return defaultState();
      const parsed = JSON.parse(raw);
      return Object.assign(defaultState(), parsed, {
        swarm: Object.assign(defaultState().swarm, parsed.swarm || {})
      });
    } catch (_e) {
      return defaultState();
    }
  }

  function saveState() {
    try {
      // Never persist passwords or session cookies in localStorage
      const safeAccounts = state.accounts.map((a) => ({
        id: a.id, name: a.name, userId: a.userId,
        sessionState: a.sessionState || 'UNKNOWN',
        maskedSession: a.maskedSession || '',
        hasPassword: !!a.hasPassword,
        hasSession: !!a.hasSession,
        activeMonthBookings: a.activeMonthBookings || 0,
        updatedAtMs: a.updatedAtMs || 0,
        lastMessage: a.lastMessage || ''
      }));
      localStorage.setItem(STORAGE_KEY, JSON.stringify({
        darkTheme: state.darkTheme,
        mode: state.mode,
        targetOpenIso: state.targetOpenIso,
        retryCount: state.retryCount,
        swarm: state.swarm,
        accounts: safeAccounts,
        tasks: state.tasks,
        reservations: state.reservations,
        lastReport: state.lastReport
      }));
    } catch (_e) {}
    if (bridge && bridge.syncRegisteredAccountsSnapshotNative) {
      try {
        bridge.syncRegisteredAccountsSnapshotNative(JSON.stringify(state.accounts));
      } catch (_e) {}
    }
  }

  function haptic(kind) {
    if (bridge && bridge.hapticNative) {
      try { bridge.hapticNative(kind || 'tap'); } catch (_e) {}
    }
  }

  function showToast(msg, _kind) {
    const el = $('toast');
    if (!el) return;
    el.textContent = String(msg || '');
    el.classList.add('show');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.classList.remove('show'), 2500);
  }
  window.showToast = showToast;

  function applyTheme(isDark, syncNative) {
    state.darkTheme = !!isDark;
    document.body.classList.toggle('theme-light', !state.darkTheme);
    const sw = $('themeSwitch');
    if (sw) sw.checked = state.darkTheme;
    if (syncNative && bridge && bridge.setSystemThemeNative) {
      try { bridge.setSystemThemeNative(state.darkTheme); } catch (_e) {}
    }
    saveState();
  }

  function openModal(id) {
    const el = $(id);
    if (el) el.classList.add('open');
  }
  function closeModal(id) {
    const el = $(id);
    if (el) el.classList.remove('open');
  }
  function closeTopModal() {
    const open = Array.from(document.querySelectorAll('.modal-backdrop.open'));
    if (open.length) {
      open[open.length - 1].classList.remove('open');
      return true;
    }
    return false;
  }

  window.handleAppBackPress = function () {
    if (closeTopModal()) return true;
    if (activeTab !== 'exec') {
      switchTab('exec');
      return true;
    }
    return false;
  };

  function switchTab(tab) {
    activeTab = tab;
    document.querySelectorAll('.tab-panel').forEach((p) => p.classList.toggle('active', p.id === `tab-${tab}`));
    document.querySelectorAll('.nav-btn').forEach((b) => b.classList.toggle('active', b.dataset.tab === tab));
    haptic('light');
    if (tab === 'dash') renderDash();
    if (tab === 'sessions') renderSessions();
    if (tab === 'tasks') renderTasks();
    if (tab === 'rsv') renderReservationsTab();
    if (tab === 'settings') renderSettings();
    if (tab === 'exec') renderExec();
  }

  function populateFacilitySelect(selectEl, selectedCId) {
    if (!selectEl) return;
    selectEl.innerHTML = facilities.map((f) => `<option value="${esc(f.cId)}">${esc(f.name)}</option>`).join('');
    selectEl.value = selectedCId || '05';
  }

  function populateHourSelect(selectEl, start, end, selected) {
    if (!selectEl) return;
    let html = '';
    for (let h = start; h <= end; h++) {
      html += `<option value="${h}">${pad2(h)}:00</option>`;
    }
    selectEl.innerHTML = html;
    selectEl.value = String(selected);
  }

  function populateAccountSelect(selectEl, selectedId) {
    if (!selectEl) return;
    if (!state.accounts.length) {
      selectEl.innerHTML = '<option value="">등록된 계정 없음 (세션 탭에서 추가)</option>';
      return;
    }
    selectEl.innerHTML = state.accounts.map((a) => `<option value="${esc(a.id)}">${esc(a.name || a.userId)} (${esc(a.userId)})</option>`).join('');
    if (selectedId && state.accounts.some((a) => a.id === selectedId)) selectEl.value = selectedId;
  }

  function refreshAccountStatusesFromVault() {
    if (!bridge || !bridge.getAllAccountStatusesNative || !state.accounts.length) return;
    try {
      const map = JSON.parse(bridge.getAllAccountStatusesNative(JSON.stringify(state.accounts.map((a) => a.id))));
      state.accounts.forEach((a) => {
        const st = map[a.id];
        if (!st) return;
        a.hasPassword = !!st.hasPassword;
        a.hasSession = !!st.hasSession;
        a.maskedSession = st.maskedSession || '';
        a.updatedAtMs = st.updatedAtMs || 0;
        if (st.decryptError) a.sessionState = 'ERROR';
        else if (st.hasSession && a.sessionState !== 'OK') a.sessionState = 'SAVED';
      });
    } catch (_e) {}
  }

  /* ---- RENDERERS ---- */
  function renderTopbar() {
    const netPill = $('netPill');
    const netLabel = $('netLabel');
    if (netPill && netLabel) {
      netPill.className = `pill ${network.isOnline ? 'ok' : 'err'}`;
      netLabel.textContent = network.isOnline ? (network.transport || 'ONLINE') : 'OFFLINE';
    }
    const modeBtn = $('modeToggleBtn');
    if (modeBtn) {
      const live = state.mode === 'live';
      modeBtn.className = `mode-toggle ${live ? 'is-live' : 'is-dry'}`;
      modeBtn.textContent = live ? 'LIVE' : 'DRY-RUN';
    }
  }

  function renderExec() {
    const enabledTasks = state.tasks.filter((t) => t.enabled !== false);
    const live = state.mode === 'live';
    const armed = scheduler.isScheduled;
    const pulse = $('armPulse');
    if (pulse) pulse.className = `pulse-dot ${armed ? (scheduler.isDryRun ? 'armed' : 'live-armed') : ''}`;
    $('execStatusText').textContent = runningBatchId
      ? '예약 엔진 실행 중...'
      : armed
        ? `정밀 알람 대기 중 (${scheduler.isDryRun ? 'DRY-RUN' : 'LIVE'})`
        : '예약 대기 중';

    const targetMs = armed ? scheduler.targetTimestamp : parseKstIsoMs(state.targetOpenIso);
    $('targetTimeLabel').textContent = targetMs > 0 ? formatKstDisplay(targetMs) : state.targetOpenIso;

    const skewMs = endpoints.clockSkewMs || 0;
    $('skewBadge').textContent = `편차 ${(skewMs / 1000 >= 0 ? '+' : '')}${(skewMs / 1000).toFixed(2)}s`;

    const armBtn = $('armToggleBtn');
    armBtn.textContent = armed ? '예약 대기 중지' : (live ? '실전(LIVE) 예약 대기 시작' : '테스트(DRY-RUN) 대기 시작');
    armBtn.className = `btn btn-full ${armed ? 'btn-outline-danger' : (live ? 'btn-danger' : 'btn-primary')}`;

    $('execScopeSummary').textContent = `활성 작업 ${enabledTasks.length}건 / 전체 ${state.tasks.length}건`;
    const readySessions = state.accounts.filter((a) => a.hasSession || a.hasPassword).length;
    $('execSessionSummary').textContent = `${readySessions}/${state.accounts.length} 준비됨`;
    $('execSwarmSummary').textContent = `워커 ${state.swarm.agentCount} · 시차 ${state.swarm.staggerMs}ms · 정찰 ${state.swarm.enableScout ? 'ON' : 'OFF'}`;
    $('execRetrySummary').textContent = `${state.retryCount}회 · ${state.swarm.retryIntervalMs}ms`;

    const warnBox = $('execWarnCallout');
    if (!enabledTasks.length) {
      warnBox.style.display = 'block';
      warnBox.textContent = '등록된 활성 작업이 없습니다. 하단 [작업] 탭에서 예약할 코트와 시간을 등록하세요.';
    } else if (live && !readySessions) {
      warnBox.style.display = 'block';
      warnBox.textContent = '실전(LIVE) 모드는 로그인된 계정이 필요합니다. [세션] 탭에서 계정을 추가하세요.';
    } else {
      warnBox.style.display = 'none';
    }
  }

  function renderDash() {
    refreshAccountStatusesFromVault();
    const okSessions = state.accounts.filter((a) => a.hasSession || a.hasPassword).length;
    const activeTasks = state.tasks.filter((t) => t.enabled !== false).length;
    const usedQuota = state.accounts.reduce((max, a) => Math.max(max, a.activeMonthBookings || 0), 0);
    const pct = Math.min(100, Math.round((usedQuota / 4) * 100));

    $('kpiSessions').textContent = `${okSessions}/${state.accounts.length}`;
    $('kpiTasks').textContent = String(activeTasks);
    $('kpiTasksSub').textContent = `전체 ${state.tasks.length}건 중 활성`;
    $('kpiQuota').textContent = `${usedQuota}/4`;
    $('kpiSkew').textContent = `${endpoints.clockSkewMs >= 0 ? '+' : ''}${endpoints.clockSkewMs || 0}ms`;
    $('kpiSkewSub').textContent = endpoints.lastSyncedAt ? endpoints.lastSyncedAt.slice(11, 19) : '미측정';

    $('quotaPctText').textContent = `${pct}%`;
    const fill = $('quotaRailFill');
    fill.style.width = `${pct}%`;
    fill.className = `rail-fill ${usedQuota >= 4 ? 'err' : usedQuota >= 3 ? 'warn' : 'ok'}`;

    $('facilityScheduleList').innerHTML = facilities.map((f) => {
      const hh = f.openTimeHm.slice(0, 2);
      const mm = f.openTimeHm.slice(2, 4);
      return `<div class="kv-row">
        <span class="kv-key">${esc(f.name)}</span>
        <span class="kv-val mono-tag">매월 ${esc(f.openStartDay)}일 ${esc(hh)}:${esc(mm)}</span>
      </div>`;
    }).join('');
  }

  function renderSessions() {
    refreshAccountStatusesFromVault();
    const el = $('accountsList');
    if (!state.accounts.length) {
      el.innerHTML = `<div class="card empty-state">
        <div>등록된 공단 계정이 없습니다.</div>
        <button type="button" class="btn btn-primary btn-sm" id="emptyAddAccBtn">+ 첫 계정 추가</button>
      </div>`;
      const b = $('emptyAddAccBtn');
      if (b) b.onclick = () => openModal('modalAccount');
      return;
    }
    el.innerHTML = state.accounts.map((a) => {
      const badgeCls = a.sessionState === 'OK' ? 'ok'
        : a.sessionState === 'ERROR' || a.sessionState === 'EXPIRED' ? 'err'
        : a.hasSession ? 'info' : 'warn';
      const badgeTxt = a.sessionState === 'OK' ? '세션 정상'
        : a.sessionState === 'EXPIRED' ? '재로그인 필요'
        : a.sessionState === 'ERROR' ? '복호화 오류'
        : a.hasSession ? '세션 보관됨' : '로그인 대기';
      const chargePct = a.hasSession ? 100 : a.hasPassword ? 50 : 12;
      return `<div class="card card-tight session-card">
        <div class="card-row">
          <div>
            <div class="card-title">${esc(a.name || a.userId)}</div>
            <div class="mono-tag">${esc(a.userId)} ${a.maskedSession ? `· ${esc(a.maskedSession)}` : ''}</div>
          </div>
          <span class="pill ${badgeCls}">${esc(badgeTxt)}</span>
        </div>
        <div class="task-meta">
          <span class="pill">${a.hasPassword ? 'PW 암호화 저장' : 'PW 미저장'}</span>
          <span class="pill">이번 달 ${a.activeMonthBookings || 0}/4건</span>
        </div>
        ${a.lastMessage ? `<div class="callout ${a.sessionState === 'OK' ? 'ok' : 'err'}" style="padding:7px 10px;font-size:11.5px;">${esc(a.lastMessage)}</div>` : ''}
        <div class="task-actions">
          <span class="muted">${a.updatedAtMs ? `갱신 ${formatKstDisplay(a.updatedAtMs).slice(5, 16)}` : '미갱신'}</span>
          <div class="task-btn-group">
            <button type="button" class="btn btn-ghost btn-sm" data-acc-act="verify" data-acc-id="${esc(a.id)}">점검</button>
            <button type="button" class="btn btn-ghost btn-sm" data-acc-act="login" data-acc-id="${esc(a.id)}">재로그인</button>
            <button type="button" class="btn btn-outline-danger btn-sm" data-acc-act="del" data-acc-id="${esc(a.id)}">삭제</button>
          </div>
        </div>
        <div class="session-charge" style="width:${chargePct}%"></div>
      </div>`;
    }).join('');
  }

  function renderTasks() {
    const q = ($('taskSearchInput').value || '').trim().toLowerCase();
    const list = state.tasks
      .slice()
      .sort((a, b) => (a.priority || 10) - (b.priority || 10))
      .filter((t) => {
        if (taskFilter === 'open_snipe' && t.mode !== 'open_snipe') return false;
        if (taskFilter === 'watch' && t.mode !== 'watch') return false;
        if (taskFilter === 'indoor' && !String(t.court || '').includes('실내')) return false;
        if (taskFilter === 'outdoor' && !String(t.court || '').includes('실외')) return false;
        if (q) {
          const hay = `${t.memo || ''} ${t.court || ''} ${t.date || ''} ${getFacility(t.cId).name}`.toLowerCase();
          if (!hay.includes(q)) return false;
        }
        return true;
      });

    const el = $('tasksList');
    if (!list.length) {
      el.innerHTML = `<div class="card empty-state">
        <div>조건에 맞는 예약 작업이 없습니다.</div>
        <button type="button" class="btn btn-primary btn-sm" id="emptyAddTaskBtn">+ 작업 등록 마법사</button>
      </div>`;
      const b = $('emptyAddTaskBtn');
      if (b) b.onclick = () => openWizard(null);
      return;
    }

    el.innerHTML = list.map((t) => {
      const fac = getFacility(t.cId);
      const acc = state.accounts.find((a) => a.id === t.accountId);
      const check = validateRuleLocal(t.cId, t.date, t.court, t.startHour, t.endHour);
      return `<div class="card card-tight task-card ${t.enabled === false ? 'disabled' : ''}">
        <div class="card-row">
          <div>
            <div class="card-title">#${esc(t.priority || 10)} ${esc(t.memo || `${t.date} ${t.court}`)}</div>
            <div class="mono-tag">${esc(fac.name)} · ${esc(t.date)}<br>${esc(t.court)} · ${pad2(t.startHour)}:00~${pad2(t.endHour)}:00</div>
          </div>
          <label class="switch"><input type="checkbox" data-task-toggle="${esc(t.id)}" ${t.enabled !== false ? 'checked' : ''}/><span class="switch-slider"></span></label>
        </div>
        <div class="task-meta">
          <span class="pill ${t.mode === 'watch' ? 'info' : 'ok'}">${t.mode === 'watch' ? '취소감시' : '오픈정각'}</span>
          <span class="pill">${esc(acc ? acc.name : '계정 미지정')}</span>
          ${check.estWon ? `<span class="pill">${check.estWon.toLocaleString()}원</span>` : ''}
          ${!check.valid ? `<span class="pill err">규칙 경고</span>` : ''}
        </div>
        <div class="task-actions">
          <span class="muted">${esc(fallbackLabel(t.fallbackPolicy))}</span>
          <div class="task-btn-group">
            <button type="button" class="btn btn-ghost btn-sm" data-task-act="dry" data-task-id="${esc(t.id)}">테스트</button>
            <button type="button" class="btn btn-ghost btn-sm" data-task-act="edit" data-task-id="${esc(t.id)}">편집</button>
            <button type="button" class="btn btn-outline-danger btn-sm" data-task-act="del" data-task-id="${esc(t.id)}">삭제</button>
          </div>
        </div>
      </div>`;
    }).join('');
  }

  function fallbackLabel(code) {
    switch (code) {
      case 'ANY_OPEN_INDOOR': return '빈 실내 전체';
      case 'ANY_OPEN_OUTDOOR': return '빈 실외 전체';
      case 'STRICT_ONLY': return '지정 코트만';
      default: return '동시간 타코트';
    }
  }

  function renderReservationsTab() {
    populateAccountSelect($('rsvAccountSelect'));
    document.querySelectorAll('#rsvSeg .seg-btn').forEach((b) => b.classList.toggle('active', b.dataset.sub === activeRsvSub));
    $('rsvSub-server').style.display = activeRsvSub === 'server' ? 'flex' : 'none';
    $('rsvSub-report').style.display = activeRsvSub === 'report' ? 'flex' : 'none';
    $('rsvSub-sim').style.display = activeRsvSub === 'sim' ? 'flex' : 'none';

    renderServerReservations();
    renderReport();
    renderSimulatorInit();
  }

  function renderServerReservations() {
    const el = $('rsvList');
    if (!state.reservations.length) {
      el.innerHTML = `<div class="card empty-state">조회된 예약 내역이 없습니다.<br>계정 선택 후 [내역 조회]를 누르세요.</div>`;
      return;
    }
    el.innerHTML = state.reservations.map((r) => {
      const isPending = String(r.status || '').includes('결제대기');
      const isCancel = String(r.status || '').includes('취소') || String(r.status || '').includes('경과');
      const cls = isPending ? 'warn' : isCancel ? 'err' : 'ok';
      return `<div class="card card-tight">
        <div class="card-row">
          <div>
            <div class="card-title">${esc(r.facilityName)} · ${esc(r.courtName)}</div>
            <div class="mono-tag">${esc(r.receiptNo)} · ${esc(r.useDate)} ${esc(r.useTime)}</div>
          </div>
          <span class="pill ${cls}">${esc(r.status)}</span>
        </div>
        ${isPending ? `<div class="callout warn" style="margin-top:8px;">결제대기 상태입니다. 6시간 이내 마이페이지에서 결제를 완료하세요.</div>` : ''}
      </div>`;
    }).join('');
  }

  function renderReport() {
    const el = $('reportContainer');
    const rep = state.lastReport;
    if (!rep) {
      el.innerHTML = `<div class="card empty-state">아직 실행 리포트가 없습니다.<br>[실행] 탭에서 테스트 또는 실전 실행을 해보세요.</div>`;
      return;
    }
    const items = Array.isArray(rep.items) ? rep.items : [];
    const header = `<div class="card card-tight">
      <div class="card-row" style="margin-bottom:8px;">
        <div class="card-title">${rep.isDryRun ? '드라이런 리포트' : '실전 실행 리포트'}</div>
        <span class="pill ${rep.needsRecovery ? 'err' : rep.successCount > 0 ? 'ok' : 'warn'}">${rep.successCount || 0}/${rep.totalTargets || 0} 성공</span>
      </div>
      <div class="muted">${esc(rep.formattedTime || '')} · 워커 ${esc(rep.agentCount || 1)}명 ${rep.cancelled ? '· 중지됨' : ''}</div>
      ${rep.error ? `<div class="callout err" style="margin-top:8px;">${esc(rep.error)}</div>` : ''}
      ${(!rep.isDryRun && rep.successCount > 0) ? `<button type="button" class="btn btn-primary btn-sm btn-full" id="repOpenMypageBtn" style="margin-top:10px;">마이페이지에서 6시간 이내 결제</button>` : ''}
    </div>`;

    const body = items.map((it) => {
      const ok = it.status === 'SUCCESS' || it.status === 'DRY_RUN_OK';
      const cls = ok ? 'ok' : it.status === 'RECOVERY_NEEDED' ? 'err' : 'warn';
      return `<div class="card card-tight">
        <div class="card-row">
          <div>
            <div class="card-title">${esc(it.matchedLabel || it.court)}</div>
            <div class="mono-tag">${esc(it.date)} · ${esc(it.name)} ${it.rttMs ? `· ${it.rttMs}ms` : ''} ${it.rstate ? `· rstate=${esc(it.rstate)}` : ''}</div>
          </div>
          <span class="pill ${cls}">${esc(it.status)}</span>
        </div>
        <div class="muted" style="margin-top:6px;">${esc(it.responseMsg || '')}</div>
        ${it.payloadPreview ? `<div class="code-box" style="margin-top:6px;">${esc(it.payloadPreview)}</div>` : ''}
      </div>`;
    }).join('');
    el.innerHTML = header + body;
    const b = $('repOpenMypageBtn');
    if (b) b.onclick = () => openMypage('/mypage/rlist.php');
  }

  function renderSimulatorInit() {
    if (!$('simFacility').options.length) {
      populateFacilitySelect($('simFacility'), '05');
      $('simDate').value = datePlusDays(7);
      populateHourSelect($('simStart'), 6, 21, 19);
      populateHourSelect($('simEnd'), 7, 22, 21);
      syncSimCourts();
    }
  }

  function syncSimCourts() {
    const fac = getFacility($('simFacility').value);
    const list = fac.courts.length ? fac.courts : [{ name: '기본코트' }];
    $('simCourt').innerHTML = list.map((c) => `<option value="${esc(c.name)}">${esc(c.name)}</option>`).join('');
  }

  function renderSettings() {
    $('themeSwitch').checked = state.darkTheme;
    $('clockSyncSwitch').checked = !!endpoints.clockSyncEnabled;
    $('defaultModeSelect').value = state.mode;
    if (bridge && bridge.getRuntimePolicyDiagnosticsNative) {
      try { policy = JSON.parse(bridge.getRuntimePolicyDiagnosticsNative()); } catch (_e) {}
    }
    const tierPill = $('policyTierPill');
    tierPill.textContent = policy.executionTier || 'OPTIMAL';
    tierPill.className = `pill ${policy.executionTier === 'OPTIMAL' ? 'ok' : policy.executionTier === 'BLOCKED' ? 'err' : 'warn'}`;

    $('policyRows').innerHTML = [
      ['배터리 최적화 예외', policy.batteryOptimizationIgnored ? '허용' : '필요', policy.batteryOptimizationIgnored],
      ['정확한 알람 권한', policy.canScheduleExactAlarms ? '허용' : '필요', policy.canScheduleExactAlarms],
      ['알림 권한', policy.canPostNotifications ? '허용' : '필요', policy.canPostNotifications],
      ['절전 모드', policy.isPowerSaveMode ? '켜짐(주의)' : '꺼짐', !policy.isPowerSaveMode]
    ].map(([k, v, ok]) => `<div class="kv-row"><span class="kv-key">${esc(k)}</span><span class="pill ${ok ? 'ok' : 'warn'}">${esc(v)}</span></div>`).join('');

    const warnEl = $('policyWarnings');
    if (policy.warnings && policy.warnings.length) {
      warnEl.style.display = 'block';
      warnEl.innerHTML = policy.warnings.map((w) => `• ${esc(w)}`).join('<br>');
    } else {
      warnEl.style.display = 'none';
    }
    $('oemGuideBox').innerHTML = `<strong>${esc(policy.oemGuideTitle || '')}</strong><br>${esc(policy.oemGuideSteps || '')}`;

    if (bridge && bridge.getDiscordWebhookNative) {
      try { $('webhookInput').value = bridge.getDiscordWebhookNative(); } catch (_e) {}
    }
  }

  function renderSwarmLive(snap) {
    const card = $('swarmLiveCard');
    if (!snap || !snap.workers || !snap.workers.length) {
      card.style.display = 'none';
      return;
    }
    card.style.display = 'block';
    $('swarmPhasePill').textContent = snap.phase || 'RUN';
    $('swarmWorkersList').innerHTML = snap.workers.map((w) => {
      const cls = w.status === 'WON' ? 'ok' : w.status === 'FAILED' ? 'err' : w.status === 'STRIKING' || w.status === 'SCOUTING' ? 'info' : '';
      return `<div class="worker-row">
        <div><strong>${esc(w.role)}</strong> · ${esc(w.court)} ${esc(w.timeSlot)}<div class="muted">${esc(w.message)}</div></div>
        <span class="pill ${cls}">${esc(w.status)}</span>
      </div>`;
    }).join('');
  }

  function renderSlotMatrix(container, avail) {
    if (!container) return;
    if (!avail || !avail.success) {
      container.style.display = 'flex';
      container.innerHTML = `<div class="callout err">${esc((avail && avail.message) || '조회 실패')}</div>`;
      return;
    }
    const courts = avail.courts || [];
    if (!courts.length) {
      container.style.display = 'flex';
      container.innerHTML = `<div class="callout warn">${esc(avail.dayStatus || '미오픈/데이터 없음')} — ${esc(avail.message || '')}</div>`;
      return;
    }
    container.style.display = 'flex';
    container.innerHTML = courts.map((c) => {
      const openCnt = (c.slots || []).filter((s) => s.available).length;
      const tags = (c.slots || []).map((s) => {
        const cls = s.isCleaning ? 'clean' : s.available ? 'open' : '';
        return `<span class="hr-tag ${cls}">${pad2(s.hour)}${s.isCleaning ? '청' : ''}</span>`;
      }).join('');
      return `<div class="slot-court-row">
        <div class="slot-court-name"><span>${esc(c.name)}</span><span class="mono-tag">${openCnt}칸 가능</span></div>
        <div class="slot-hours">${tags}</div>
      </div>`;
    }).join('');
  }

  /* ---- WIZARD ---- */
  function openWizard(editId) {
    wizardEditingId = editId || null;
    wizardStep = 1;
    populateFacilitySelect($('wizFacility'), '05');
    populateHourSelect($('wizStartHour'), 6, 21, 19);
    populateHourSelect($('wizEndHour'), 7, 22, 21);
    populateAccountSelect($('wizAccount'));

    if (editId) {
      const t = state.tasks.find((x) => x.id === editId);
      if (t) {
        $('wizardTitle').textContent = '예약 작업 편집';
        $('wizFacility').value = t.cId;
        $('wizDate').value = t.date;
        wizardSelectedCourt = t.court;
        $('wizStartHour').value = String(t.startHour);
        $('wizEndHour').value = String(t.endHour);
        $('wizFallbackPolicy').value = t.fallbackPolicy || 'SAME_TIME_OTHER_COURT';
        $('wizAccount').value = t.accountId || '';
        $('wizMode').value = t.mode || 'open_snipe';
        $('wizPriority').value = String(t.priority || 10);
        $('wizMemo').value = t.memo || '';
      }
    } else {
      $('wizardTitle').textContent = '예약 작업 등록';
      $('wizDate').value = datePlusDays(7);
      wizardSelectedCourt = '실내코트1';
      $('wizMemo').value = '';
      $('wizPriority').value = String((state.tasks.length + 1) * 10);
    }
    $('wizSlotMatrix').style.display = 'none';
    renderWizardCourts();
    renderWizardStep();
    openModal('modalWizard');
  }

  function renderWizardCourts() {
    const fac = getFacility($('wizFacility').value);
    const list = fac.courts.length ? fac.courts : [{ name: '기본코트' }];
    if (!list.some((c) => c.name === wizardSelectedCourt)) wizardSelectedCourt = list[0].name;
    $('wizCourtGrid').innerHTML = list.map((c) => `<button type="button" class="court-chip ${c.name === wizardSelectedCourt ? 'selected' : ''}" data-wiz-court="${esc(c.name)}">${esc(c.name)}</button>`).join('');
    updateWizardRulePreview();
  }

  function updateWizardRulePreview() {
    const cId = $('wizFacility').value;
    const date = $('wizDate').value;
    const sh = parseInt($('wizStartHour').value, 10) || 6;
    const eh = parseInt($('wizEndHour').value, 10) || 8;
    const res = validateRuleLocal(cId, date, wizardSelectedCourt, sh, eh);
    const box = $('wizRulePreview');
    if (res.valid) {
      box.className = 'callout ok';
      box.textContent = `규칙 통과 · ${res.hours}시간 연속${res.estWon ? ` · 예상 요금 ${res.estWon.toLocaleString()}원` : ''}${res.warnings.length ? ` (${res.warnings.join(', ')})` : ''}`;
    } else {
      box.className = 'callout err';
      box.textContent = res.issues.join(' / ');
    }
  }

  function renderWizardStep() {
    const labels = ['1단계 · 시설 및 날짜', '2단계 · 코트 · 시간 · 폴백', '3단계 · 계정 및 실행 방식', '4단계 · 최종 확인'];
    $('wizardStepLabel').textContent = labels[wizardStep - 1];
    document.querySelectorAll('#wizardStepper .step-dot').forEach((d, idx) => d.classList.toggle('active', idx < wizardStep));
    for (let i = 1; i <= 4; i++) {
      $(`wizStep${i}`).style.display = i === wizardStep ? 'flex' : 'none';
    }
    $('wizPrevBtn').disabled = wizardStep === 1;
    $('wizNextBtn').textContent = wizardStep === 4 ? '작업 저장' : '다음';

    if (wizardStep === 4) {
      const cId = $('wizFacility').value;
      const fac = getFacility(cId);
      const date = $('wizDate').value;
      const sh = parseInt($('wizStartHour').value, 10) || 6;
      const eh = parseInt($('wizEndHour').value, 10) || 8;
      const acc = state.accounts.find((a) => a.id === $('wizAccount').value);
      const res = validateRuleLocal(cId, date, wizardSelectedCourt, sh, eh);
      $('wizConfirmSummary').innerHTML = `
        <div class="kv-row"><span class="kv-key">시설</span><span class="kv-val">${esc(fac.name)}</span></div>
        <div class="kv-row"><span class="kv-key">날짜 / 시간</span><span class="kv-val">${esc(date)} · ${pad2(sh)}:00~${pad2(eh)}:00</span></div>
        <div class="kv-row"><span class="kv-key">코트</span><span class="kv-val">${esc(wizardSelectedCourt)} (${esc(fallbackLabel($('wizFallbackPolicy').value))})</span></div>
        <div class="kv-row"><span class="kv-key">계정 / 방식</span><span class="kv-val">${esc(acc ? acc.name : '미지정')} · ${$('wizMode').value === 'watch' ? '취소표 감시' : '오픈 정각'}</span></div>
        <div class="kv-row"><span class="kv-key">예상 요금</span><span class="kv-val">${res.estWon ? `${res.estWon.toLocaleString()}원` : '서버 확정'}</span></div>
        <div class="kv-row"><span class="kv-key">규칙 상태</span><span class="pill ${res.valid ? 'ok' : 'err'}">${res.valid ? '통과' : esc(res.issues[0] || '확인 필요')}</span></div>
      `;
    }
  }

  function saveWizardTask() {
    const cId = $('wizFacility').value;
    const date = $('wizDate').value;
    const sh = parseInt($('wizStartHour').value, 10) || 6;
    const eh = parseInt($('wizEndHour').value, 10) || 8;
    const check = validateRuleLocal(cId, date, wizardSelectedCourt, sh, eh);
    if (!check.valid) {
      showToast(check.issues[0], 'err');
      wizardStep = 2;
      renderWizardStep();
      return;
    }
    const taskObj = {
      id: wizardEditingId || `task_${Date.now().toString(36)}`,
      cId,
      date,
      court: wizardSelectedCourt,
      startHour: sh,
      endHour: eh,
      fallbackPolicy: $('wizFallbackPolicy').value,
      accountId: $('wizAccount').value || (state.accounts[0] && state.accounts[0].id) || 'default',
      mode: $('wizMode').value,
      priority: parseInt($('wizPriority').value, 10) || 10,
      memo: ($('wizMemo').value || '').trim() || `${date} ${wizardSelectedCourt} ${pad2(sh)}~${pad2(eh)}`,
      enabled: true
    };
    if (wizardEditingId) {
      const idx = state.tasks.findIndex((x) => x.id === wizardEditingId);
      if (idx >= 0) state.tasks[idx] = taskObj;
    } else {
      state.tasks.push(taskObj);
    }
    saveState();
    closeModal('modalWizard');
    renderTasks();
    renderExec();
    showToast(wizardEditingId ? '작업이 수정되었습니다.' : '예약 작업이 등록되었습니다.');
  }

  /* ---- SMART ALLOCATOR ---- */
  function openAllocator() {
    populateFacilitySelect($('allocFacility'), '05');
    $('allocDate').value = datePlusDays(7);
    populateHourSelect($('allocStart'), 6, 21, 19);
    populateHourSelect($('allocEnd'), 7, 22, 21);
    renderAllocCourts();
    openModal('modalAllocator');
  }

  function renderAllocCourts() {
    const fac = getFacility($('allocFacility').value);
    const list = fac.courts.length ? fac.courts : [{ name: '기본코트' }];
    $('allocCourtGrid').innerHTML = list.map((c) => {
      const sel = allocSelectedCourts.includes(c.name);
      return `<button type="button" class="court-chip ${sel ? 'selected' : ''}" data-alloc-court="${esc(c.name)}">${esc(c.name)}</button>`;
    }).join('');
    const accCount = Math.max(1, state.accounts.length);
    $('allocPreview').textContent = `선택 코트 ${allocSelectedCourts.length}개 → 계정 ${accCount}개에 균등 배정 (${allocSelectedCourts.length}건 생성 예정)`;
  }

  /* ---- ACTIONS ---- */
  function openMypage(path) {
    if (bridge && bridge.openMypageNative) {
      bridge.openMypageNative(path || '/mypage/rlist.php');
    } else {
      showToast('앱 환경에서 도봉구시설관리공단 페이지가 열립니다.');
    }
  }

  function runBatch(tasksToRun, isDryRun) {
    if (!tasksToRun.length) {
      showToast('실행할 활성 작업이 없습니다.');
      return;
    }
    if (!bridge || !bridge.runBatchNative) {
      // Browser preview safe dry-run simulation
      const items = tasksToRun.map((t) => {
        const chk = validateRuleLocal(t.cId, t.date, t.court, t.startHour, t.endHour);
        return {
          id: t.id, name: t.memo, date: t.date, court: t.court,
          matchedLabel: `${t.court} (${pad2(t.startHour)}:00~${pad2(t.endHour)}:00)`,
          status: chk.valid ? 'DRY_RUN_OK' : 'BLOCKED',
          rttMs: 42, rstate: '',
          responseMsg: chk.valid ? `[미리보기 OK · ${chk.estWon.toLocaleString()}원]` : chk.issues.join(' / ')
        };
      });
      state.lastReport = {
        isDryRun: true, formattedTime: formatKstDisplay(Date.now()),
        totalTargets: items.length, successCount: items.filter((i) => i.status === 'DRY_RUN_OK').length,
        failCount: items.filter((i) => i.status !== 'DRY_RUN_OK').length,
        agentCount: state.swarm.agentCount, items
      };
      saveState();
      activeRsvSub = 'report';
      switchTab('rsv');
      showToast('브라우저 미리보기 시뮬레이션 완료');
      return;
    }
    runningBatchId = `run_${Date.now()}`;
    $('swarmLiveCard').style.display = 'block';
    renderExec();
    bridge.runBatchNative(runningBatchId, JSON.stringify(tasksToRun), state.retryCount, !!isDryRun);
  }

  function toggleArmSchedule() {
    if (scheduler.isScheduled) {
      if (bridge && bridge.cancelScheduleNative) bridge.cancelScheduleNative();
      scheduler.isScheduled = false;
      renderExec();
      showToast('예약 알람 대기가 중지되었습니다.');
      return;
    }
    const enabled = state.tasks.filter((t) => t.enabled !== false);
    if (!enabled.length) {
      showToast('먼저 [작업] 탭에서 예약 작업을 등록하세요.');
      return;
    }
    const rawTarget = parseKstIsoMs(state.targetOpenIso);
    if (rawTarget <= Date.now() + 2000) {
      showToast('목표 시각을 현재보다 미래로 설정하세요.');
      return;
    }
    const isDryRun = state.mode !== 'live';
    if (bridge && bridge.scheduleReservationNative) {
      const res = JSON.parse(bridge.scheduleReservationNative(rawTarget, JSON.stringify(enabled), state.retryCount, isDryRun));
      scheduler = { isScheduled: true, rawTargetTimestamp: rawTarget, targetTimestamp: res.adjustedTargetMs || rawTarget, isDryRun, retryCount: state.retryCount };
    } else {
      scheduler = { isScheduled: true, rawTargetTimestamp: rawTarget, targetTimestamp: rawTarget, isDryRun, retryCount: state.retryCount };
    }
    renderExec();
    showToast(`${isDryRun ? '테스트' : '실전'} 정밀 알람 대기 시작 (T-35초 사전 워밍업)`);
  }

  function fetchSlotsWithCallback(cId, dateStr, cb) {
    if (!bridge || !bridge.fetchDaySlotsNative) {
      cb({ success: false, message: '실시간 서버 조회는 Android 앱에서 동작합니다.' });
      return;
    }
    const reqId = `sl_${reqSeq++}`;
    slotCallbacks[reqId] = cb;
    const accId = (state.accounts[0] && state.accounts[0].id) || '';
    bridge.fetchDaySlotsNative(reqId, accId, cId, dateStr);
  }

  /* ---- NATIVE CALLBACKS ---- */
  window.onNetworkStateChanged = function (raw) {
    try { network = JSON.parse(raw); renderTopbar(); } catch (_e) {}
  };
  window.onServerPingResult = function (raw) {
    try {
      const res = JSON.parse(raw);
      if (res.success) {
        endpoints.clockSkewMs = res.clockSkewMs;
        endpoints.lastSyncedAt = res.syncedAt;
        showToast(res.message);
      } else {
        showToast(res.message || '시계 동기화 실패');
      }
      renderExec();
      renderDash();
    } catch (_e) {}
  };
  window.onLoginResult = function (raw) {
    try {
      const res = JSON.parse(raw);
      const acc = state.accounts.find((a) => a.id === res.accountId);
      if (acc) {
        acc.sessionState = res.success ? 'OK' : 'EXPIRED';
        acc.lastMessage = res.message || (res.success ? '로그인 성공' : '로그인 실패');
        if (res.status) {
          acc.hasPassword = !!res.status.hasPassword;
          acc.hasSession = !!res.status.hasSession;
          acc.maskedSession = res.status.maskedSession || '';
          acc.updatedAtMs = res.status.updatedAtMs || Date.now();
        }
        saveState();
      }
      renderSessions();
      renderExec();
      showToast(res.message || (res.success ? '로그인 성공' : '로그인 실패'));
    } catch (_e) {}
  };
  window.onSessionVerifyResult = function (raw) {
    try {
      const res = JSON.parse(raw);
      const acc = state.accounts.find((a) => a.id === res.accountId);
      if (acc) {
        acc.sessionState = res.state === 'OK' ? 'OK' : res.state === 'EXPIRED' ? 'EXPIRED' : acc.sessionState;
        acc.lastMessage = res.message || '';
        saveState();
      }
      renderSessions();
      showToast(res.message || '점검 완료');
    } catch (_e) {}
  };
  window.onPreWarmCompleted = function (raw) {
    try {
      const sum = JSON.parse(raw);
      (sum.items || []).forEach((it) => {
        const acc = state.accounts.find((a) => a.id === it.accountId);
        if (acc) {
          acc.sessionState = (it.status === 'VALID' || it.status === 'REFRESHED') ? 'OK' : it.status === 'EXPIRED' ? 'EXPIRED' : acc.sessionState;
          if (typeof it.activeMonthBookings === 'number') acc.activeMonthBookings = it.activeMonthBookings;
        }
      });
      saveState();
      renderSessions();
      renderDash();
      if (sum.conflictWarnings && sum.conflictWarnings.length) {
        showToast(sum.conflictWarnings[0].message);
      } else {
        showToast(`사전 점검 완료: 정상 ${(sum.validCount || 0) + (sum.refreshedCount || 0)}/${sum.totalAccounts || 0}`);
      }
    } catch (_e) {}
  };
  window.onDaySlotsResult = function (reqId, raw) {
    const cb = slotCallbacks[reqId];
    delete slotCallbacks[reqId];
    if (cb) {
      try { cb(JSON.parse(raw)); } catch (_e) {}
    }
  };
  window.onReservationsResult = function (raw) {
    try {
      const res = JSON.parse(raw);
      if (res.success) {
        state.reservations = res.items || [];
        const acc = state.accounts.find((a) => a.id === res.accountId);
        if (acc && typeof res.activeMonthCount === 'number') acc.activeMonthBookings = res.activeMonthCount;
        saveState();
        renderServerReservations();
        showToast(res.message || '조회 완료');
      } else {
        showToast(res.message || '조회 실패');
      }
    } catch (_e) {}
  };
  window.onSwarmProgress = function (_batchId, raw) {
    try { renderSwarmLive(JSON.parse(raw)); } catch (_e) {}
  };
  window.onBatchReport = function (raw) {
    try {
      runningBatchId = null;
      const rep = JSON.parse(raw);
      state.lastReport = rep;
      saveState();
      if (bridge && bridge.getSchedulerStatusNative) {
        scheduler = JSON.parse(bridge.getSchedulerStatusNative());
      }
      renderExec();
      activeRsvSub = 'report';
      switchTab('rsv');
      showToast(rep.isDryRun ? `드라이런 완료 (${rep.successCount}/${rep.totalTargets})` : `실행 완료 (${rep.successCount}/${rep.totalTargets})`);
    } catch (_e) {}
  };
  window.onHydrateLastReport = function (raw) {
    try {
      if (!state.lastReport) { state.lastReport = JSON.parse(raw); saveState(); }
    } catch (_e) {}
  };
  window.onTargetRecalibrated = function (ms) {
    scheduler.targetTimestamp = Number(ms) || scheduler.targetTimestamp;
    renderExec();
  };
  window.onWebhookTestResult = function (_ok, msg) {
    showToast(msg);
  };
  window.onAppResumed = function () {
    refreshAccountStatusesFromVault();
    if (bridge && bridge.getSchedulerStatusNative) {
      try { scheduler = JSON.parse(bridge.getSchedulerStatusNative()); } catch (_e) {}
    }
    if (activeTab === 'settings') renderSettings();
    renderExec();
  };
  window.onAppPaused = function () {};

  /* ---- EVENT BINDING ---- */
  function bindEvents() {
    document.querySelectorAll('.nav-btn').forEach((b) => b.onclick = () => switchTab(b.dataset.tab));
    document.querySelectorAll('[data-close]').forEach((b) => b.onclick = () => closeModal(b.dataset.close));
    document.querySelectorAll('.modal-backdrop').forEach((m) => {
      m.addEventListener('click', (e) => { if (e.target === m) m.classList.remove('open'); });
    });

    $('modeToggleBtn').onclick = () => {
      state.mode = state.mode === 'live' ? 'dry_run' : 'live';
      saveState();
      renderTopbar();
      renderExec();
      haptic('tap');
      showToast(state.mode === 'live' ? '실전(LIVE) 모드 전환 — 실제 예약 POST 전송됨' : '테스트(DRY-RUN) 안전 모드');
    };

    $('openTargetTimeBtn').onclick = () => {
      $('targetDateTimeInput').value = state.targetOpenIso.slice(0, 19);
      openModal('modalTargetTime');
    };
    document.querySelectorAll('[data-preset]').forEach((b) => {
      b.onclick = () => {
        const p = b.dataset.preset;
        if (p === 'darakwon') $('targetDateTimeInput').value = defaultOpenIsoKst(23, 9, 0);
        else if (p === 'changdong') $('targetDateTimeInput').value = defaultOpenIsoKst(16, 10, 0);
        else if (p === 'changgok') $('targetDateTimeInput').value = defaultOpenIsoKst(16, 16, 0);
        else if (p === 'test30s') {
          const d = new Date(Date.now() + 30000 + 9 * 3600000);
          $('targetDateTimeInput').value = `${d.getUTCFullYear()}-${pad2(d.getUTCMonth() + 1)}-${pad2(d.getUTCDate())}T${pad2(d.getUTCHours())}:${pad2(d.getUTCMinutes())}:${pad2(d.getUTCSeconds())}`;
        }
      };
    });
    $('saveTargetTimeBtn').onclick = () => {
      const v = $('targetDateTimeInput').value;
      if (!v) return;
      state.targetOpenIso = v.length === 16 ? `${v}:00` : v;
      saveState();
      closeModal('modalTargetTime');
      renderExec();
    };

    $('armToggleBtn').onclick = toggleArmSchedule;
    $('openExecOptsBtn').onclick = () => {
      $('optAgentCount').value = String(state.swarm.agentCount);
      $('optStaggerMs').value = String(state.swarm.staggerMs);
      $('optRetryCount').value = String(state.retryCount);
      $('optRetryInterval').value = String(state.swarm.retryIntervalMs);
      $('optScoutSwitch').checked = !!state.swarm.enableScout;
      $('optDiscountSwitch').checked = !!state.swarm.useDiscount;
      openModal('modalExecOpts');
    };
    $('saveExecOptsBtn').onclick = () => {
      state.swarm = {
        agentCount: Math.max(1, Math.min(4, parseInt($('optAgentCount').value, 10) || 1)),
        staggerMs: Math.max(0, Math.min(250, parseInt($('optStaggerMs').value, 10) || 0)),
        enableScout: $('optScoutSwitch').checked,
        retryIntervalMs: Math.max(150, Math.min(3000, parseInt($('optRetryInterval').value, 10) || 450)),
        watchIntervalSec: 20,
        useDiscount: $('optDiscountSwitch').checked
      };
      state.retryCount = Math.max(1, Math.min(20, parseInt($('optRetryCount').value, 10) || 6));
      if (bridge && bridge.setAgentSwarmConfigNative) bridge.setAgentSwarmConfigNative(JSON.stringify(state.swarm));
      saveState();
      closeModal('modalExecOpts');
      renderExec();
      showToast('실행 세부 설정 저장됨');
    };

    $('runDryNowBtn').onclick = () => runBatch(state.tasks.filter((t) => t.enabled !== false), true);
    $('runLiveNowBtn').onclick = () => {
      const enabled = state.tasks.filter((t) => t.enabled !== false);
      if (!enabled.length) { showToast('활성 작업이 없습니다.'); return; }
      $('liveConfirmDetails').innerHTML = enabled.map((t) => `<div class="kv-row"><span class="kv-key">${esc(t.date)}</span><span class="kv-val">${esc(t.court)} ${pad2(t.startHour)}~${pad2(t.endHour)}</span></div>`).join('');
      openModal('modalLiveConfirm');
    };
    $('confirmLiveExecBtn').onclick = () => {
      closeModal('modalLiveConfirm');
      runBatch(state.tasks.filter((t) => t.enabled !== false), false);
    };

    // Dash tools
    $('dashRefreshBtn').onclick = () => { renderDash(); showToast('현황 갱신됨'); };
    $('toolPrewarmBtn').onclick = () => {
      if (bridge && bridge.preWarmAllSessionsNative) {
        bridge.preWarmAllSessionsNative(JSON.stringify(state.tasks), JSON.stringify(state.accounts));
        showToast('전체 세션 점검 시작...');
      } else showToast('앱 환경에서 동작합니다.');
    };
    $('toolClockSyncBtn').onclick = () => {
      if (bridge && bridge.pingServerNative) { bridge.pingServerNative(); showToast('서버 시계 측정 중...'); }
      else showToast('앱 환경에서 동작합니다.');
    };
    $('toolQuickSlotsBtn').onclick = () => {
      populateFacilitySelect($('quickSlotFacility'), '05');
      $('quickSlotDate').value = datePlusDays(7);
      $('quickSlotResult').innerHTML = '';
      openModal('modalQuickSlots');
    };
    $('quickSlotFetchBtn').onclick = () => {
      $('quickSlotResult').innerHTML = '<div class="muted">실서버 조회 중...</div>';
      fetchSlotsWithCallback($('quickSlotFacility').value, $('quickSlotDate').value, (avail) => renderSlotMatrix($('quickSlotResult'), avail));
    };
    $('toolOpenMypageBtn').onclick = () => openMypage('/mypage/rlist.php');

    // Sessions
    $('addAccountBtn').onclick = () => {
      $('accNameInput').value = '';
      $('accUserIdInput').value = '';
      $('accUserPwInput').value = '';
      openModal('modalAccount');
    };
    $('saveAccountBtn').onclick = () => {
      const name = $('accNameInput').value.trim();
      const userId = $('accUserIdInput').value.trim();
      const pw = $('accUserPwInput').value;
      if (!userId || !pw) { showToast('아이디와 비밀번호를 모두 입력하세요.'); return; }
      const id = `acc_${Date.now().toString(36)}`;
      state.accounts.push({ id, name: name || userId, userId, sessionState: 'SAVED', hasPassword: true, hasSession: false, activeMonthBookings: 0 });
      saveState();
      closeModal('modalAccount');
      if (bridge && bridge.saveAccountCredentialsNative) {
        bridge.saveAccountCredentialsNative(id, userId, pw);
        bridge.loginNative(id, userId, pw);
        showToast('Keystore 저장 및 SSO 로그인 시도 중...');
      } else showToast('브라우저 미리보기: 계정이 등록되었습니다 (비밀번호 미보관).');
      renderSessions();
      renderExec();
    };
    $('verifyAllSessionsBtn').onclick = () => {
      if (bridge && bridge.preWarmAllSessionsNative) {
        bridge.preWarmAllSessionsNative(JSON.stringify(state.tasks), JSON.stringify(state.accounts));
        showToast('전체 세션 점검 중...');
      } else showToast('앱 환경에서 동작합니다.');
    };
    $('openLoginPageBtn').onclick = () => openMypage('/rent/index.php?c_id=05');
    $('accountsList').onclick = (e) => {
      const btn = e.target.closest('[data-acc-act]');
      if (!btn) return;
      const id = btn.dataset.accId;
      const acc = state.accounts.find((a) => a.id === id);
      if (!acc) return;
      if (btn.dataset.accAct === 'verify') {
        if (bridge && bridge.verifySessionNative) bridge.verifySessionNative(id);
        else showToast('앱 환경에서 동작합니다.');
      } else if (btn.dataset.accAct === 'login') {
        if (bridge && bridge.loginNative) { bridge.loginNative(id, acc.userId, ''); showToast('재로그인 시도 중...'); }
        else showToast('앱 환경에서 동작합니다.');
      } else if (btn.dataset.accAct === 'del') {
        if (bridge && bridge.deleteAccountCredentialsNative) bridge.deleteAccountCredentialsNative(id);
        state.accounts = state.accounts.filter((a) => a.id !== id);
        saveState();
        renderSessions();
        renderExec();
        showToast('계정이 삭제되었습니다.');
      }
    };

    // Tasks
    $('openWizardBtn').onclick = () => openWizard(null);
    $('openAllocatorBtn').onclick = openAllocator;
    $('taskSearchInput').oninput = renderTasks;
    $('taskFilterStrip').onclick = (e) => {
      const chip = e.target.closest('[data-filter]');
      if (!chip) return;
      taskFilter = chip.dataset.filter;
      document.querySelectorAll('#taskFilterStrip .chip').forEach((c) => c.classList.toggle('active', c === chip));
      renderTasks();
    };
    $('tasksList').onchange = (e) => {
      const sw = e.target.closest('[data-task-toggle]');
      if (!sw) return;
      const t = state.tasks.find((x) => x.id === sw.dataset.taskToggle);
      if (t) { t.enabled = sw.checked; saveState(); renderTasks(); renderExec(); }
    };
    $('tasksList').onclick = (e) => {
      const btn = e.target.closest('[data-task-act]');
      if (!btn) return;
      const t = state.tasks.find((x) => x.id === btn.dataset.taskId);
      if (!t) return;
      if (btn.dataset.taskAct === 'dry') runBatch([t], true);
      else if (btn.dataset.taskAct === 'edit') openWizard(t.id);
      else if (btn.dataset.taskAct === 'del') {
        state.tasks = state.tasks.filter((x) => x.id !== t.id);
        saveState();
        renderTasks();
        renderExec();
        showToast('작업 삭제됨');
      }
    };

    // Wizard
    $('wizFacility').onchange = renderWizardCourts;
    $('wizDate').onchange = updateWizardRulePreview;
    $('wizStartHour').onchange = updateWizardRulePreview;
    $('wizEndHour').onchange = updateWizardRulePreview;
    $('wizCourtGrid').onclick = (e) => {
      const c = e.target.closest('[data-wiz-court]');
      if (!c) return;
      wizardSelectedCourt = c.dataset.wizCourt;
      renderWizardCourts();
    };
    $('wizLoadSlotsBtn').onclick = () => {
      const box = $('wizSlotMatrix');
      box.style.display = 'flex';
      box.innerHTML = '<div class="muted">잔여석 조회 중...</div>';
      fetchSlotsWithCallback($('wizFacility').value, $('wizDate').value, (avail) => renderSlotMatrix(box, avail));
    };
    $('wizPrevBtn').onclick = () => { if (wizardStep > 1) { wizardStep--; renderWizardStep(); } };
    $('wizNextBtn').onclick = () => {
      if (wizardStep < 4) { wizardStep++; renderWizardStep(); }
      else saveWizardTask();
    };

    // Allocator
    $('allocFacility').onchange = () => {
      const fac = getFacility($('allocFacility').value);
      allocSelectedCourts = fac.courts.slice(0, 2).map((c) => c.name);
      renderAllocCourts();
    };
    $('allocCourtGrid').onclick = (e) => {
      const c = e.target.closest('[data-alloc-court]');
      if (!c) return;
      const name = c.dataset.allocCourt;
      if (allocSelectedCourts.includes(name)) allocSelectedCourts = allocSelectedCourts.filter((x) => x !== name);
      else allocSelectedCourts.push(name);
      renderAllocCourts();
    };
    $('allocApplyBtn').onclick = () => {
      if (!allocSelectedCourts.length) { showToast('최소 1개 코트를 선택하세요.'); return; }
      const cId = $('allocFacility').value;
      const date = $('allocDate').value;
      const sh = parseInt($('allocStart').value, 10) || 19;
      const eh = parseInt($('allocEnd').value, 10) || 21;
      const accs = state.accounts.length ? state.accounts : [{ id: 'default' }];
      allocSelectedCourts.forEach((court, idx) => {
        const acc = accs[idx % accs.length];
        state.tasks.push({
          id: `alloc_${Date.now().toString(36)}_${idx}`,
          cId, date, court, startHour: sh, endHour: eh,
          fallbackPolicy: 'SAME_TIME_OTHER_COURT',
          accountId: acc.id,
          mode: 'open_snipe',
          priority: (idx + 1) * 10,
          memo: `배정 ${date.slice(5)} ${court} ${pad2(sh)}~${pad2(eh)}`,
          enabled: true
        });
      });
      saveState();
      closeModal('modalAllocator');
      renderTasks();
      renderExec();
      showToast(`${allocSelectedCourts.length}건 자동 배정 완료`);
    };

    // Reservations / Report / Simulator
    $('rsvSeg').onclick = (e) => {
      const b = e.target.closest('[data-sub]');
      if (!b) return;
      activeRsvSub = b.dataset.sub;
      renderReservationsTab();
    };
    $('fetchRsvBtn').onclick = () => {
      const accId = $('rsvAccountSelect').value;
      if (!accId) { showToast('계정을 먼저 등록하세요.'); return; }
      if (bridge && bridge.fetchReservationsNative) {
        bridge.fetchReservationsNative(accId, true);
        showToast('실서버 내역 조회 중...');
      } else showToast('앱 환경에서 동작합니다.');
    };
    $('rsvOpenMypageBtn').onclick = () => openMypage('/mypage/rlist.php');
    $('rsvOpenHistoryBtn').onclick = () => openMypage('/mypage/rhistory.php');

    $('simFacility').onchange = syncSimCourts;
    $('simValidateBtn').onclick = () => {
      const cId = $('simFacility').value;
      const date = $('simDate').value;
      const court = $('simCourt').value;
      const sh = parseInt($('simStart').value, 10) || 19;
      const eh = parseInt($('simEnd').value, 10) || 21;
      const res = validateRuleLocal(cId, date, court, sh, eh);
      const fac = getFacility(cId);
      const cObj = fac.courts.find((c) => c.name === court);
      const tcode = cObj ? cObj.tcode : '';
      const box = $('simOutputCard');
      box.style.display = 'block';
      box.innerHTML = `
        <div class="card-row" style="margin-bottom:8px;">
          <span class="card-title">규칙 검증 결과</span>
          <span class="pill ${res.valid ? 'ok' : 'err'}">${res.valid ? '통과' : '차단'}</span>
        </div>
        <div class="callout ${res.valid ? 'ok' : 'err'}" style="margin-bottom:8px;">
          ${res.valid ? `${res.hours}시간 연속 예약 가능 · 예상 요금 ${res.estWon.toLocaleString()}원` : esc(res.issues.join(' / '))}
        </div>
        <div class="code-box">POST /rent/ajax.reservation_proc_new.php?sales=1
c_id=${esc(cId)}&amp;start_date=${esc(date.replace(/-/g, ''))}&amp;r_place_code=${esc(tcode.slice(0, 3))}&amp;r_event_code=${esc(tcode.slice(3, 6))}&amp;r_play_code=${esc(tcode.slice(6, 8))}&amp;hours=${res.hours}</div>
      `;
    };
    $('simFetchLiveSlotsBtn').onclick = () => {
      const box = $('simOutputCard');
      box.style.display = 'block';
      box.innerHTML = '<div class="muted">실서버 잔여석 조회 중...</div>';
      fetchSlotsWithCallback($('simFacility').value, $('simDate').value, (avail) => renderSlotMatrix(box, avail));
    };

    // Settings
    $('themeSwitch').onchange = (e) => applyTheme(e.target.checked, true);
    $('clockSyncSwitch').onchange = (e) => {
      endpoints.clockSyncEnabled = e.target.checked;
      if (bridge && bridge.setClockSyncEnabledNative) bridge.setClockSyncEnabledNative(e.target.checked);
      showToast(e.target.checked ? '시계 오차 자동 보정 켜짐' : '시계 오차 자동 보정 꺼짐');
    };
    $('defaultModeSelect').onchange = (e) => {
      state.mode = e.target.value;
      saveState();
      renderTopbar();
      renderExec();
    };
    $('reqBatteryBtn').onclick = () => bridge && bridge.requestBatteryOptimizationNative && bridge.requestBatteryOptimizationNative();
    $('reqExactAlarmBtn').onclick = () => bridge && bridge.requestExactAlarmPermissionNative && bridge.requestExactAlarmPermissionNative();
    $('reqNotifBtn').onclick = () => bridge && bridge.requestNotificationPermissionNative && bridge.requestNotificationPermissionNative();
    $('refreshPolicyBtn').onclick = () => { renderSettings(); showToast('권한 상태 재점검됨'); };

    $('saveWebhookBtn').onclick = () => {
      const url = $('webhookInput').value.trim();
      if (bridge && bridge.setDiscordWebhookNative) {
        const ok = bridge.setDiscordWebhookNative(url);
        showToast(ok ? '웹훅 저장 완료' : '허용된 Discord HTTPS 웹훅 URL이 아닙니다.');
      } else showToast('앱 환경에서 저장됩니다.');
    };
    $('testWebhookBtn').onclick = () => {
      const url = $('webhookInput').value.trim();
      if (bridge && bridge.testDiscordWebhookNative) bridge.testDiscordWebhookNative(url);
      else showToast('앱 환경에서 테스트 전송됩니다.');
    };

    $('exportBackupBtn').onclick = () => {
      const payload = JSON.stringify({
        exportedAt: new Date().toISOString(),
        app: 'dobong-teco',
        version: 1,
        tasks: state.tasks,
        swarm: state.swarm,
        retryCount: state.retryCount,
        targetOpenIso: state.targetOpenIso,
        accountsMeta: state.accounts.map((a) => ({ id: a.id, name: a.name, userId: a.userId }))
      }, null, 2);
      if (bridge && bridge.saveFileNative) bridge.saveFileNative(`dobong_teco_backup_${datePlusDays(0)}.json`, payload, 'application/json');
      else showToast('백업 JSON 준비 완료 (자격 증명 제외)');
    };
    $('importBackupInput').onchange = (e) => {
      const file = e.target.files && e.target.files[0];
      if (!file) return;
      const reader = new FileReader();
      reader.onload = () => {
        try {
          const data = JSON.parse(String(reader.result || '{}'));
          if (Array.isArray(data.tasks)) state.tasks = data.tasks;
          if (data.swarm) state.swarm = Object.assign(state.swarm, data.swarm);
          if (typeof data.retryCount === 'number') state.retryCount = data.retryCount;
          if (data.targetOpenIso) state.targetOpenIso = data.targetOpenIso;
          saveState();
          renderTasks();
          renderExec();
          showToast('백업 복원 완료');
        } catch (_err) {
          showToast('유효하지 않은 백업 파일입니다.');
        }
      };
      reader.readAsText(file);
    };
  }

  function startCountdownLoop() {
    setInterval(() => {
      const targetMs = scheduler.isScheduled ? scheduler.targetTimestamp : parseKstIsoMs(state.targetOpenIso);
      const remain = targetMs - (Date.now() + (endpoints.clockSyncEnabled ? (endpoints.clockSkewMs || 0) : 0));
      const el = $('countdownDisplay');
      if (el) el.textContent = formatCountdown(remain);
    }, 100);
  }

  function init() {
    if (bridge && bridge.getAppInfoNative) {
      try {
        const info = JSON.parse(bridge.getAppInfoNative());
        if (Array.isArray(info.facilities) && info.facilities.length) facilities = info.facilities;
        if (typeof info.darkTheme === 'boolean') state.darkTheme = info.darkTheme;
        $('appVersionText').textContent = `${info.appName || '도봉 테코'} v${info.versionName || '1.0.0'}`;
      } catch (_e) {}
    }
    if (bridge && bridge.getServerEndpointsNative) {
      try { endpoints = JSON.parse(bridge.getServerEndpointsNative()); } catch (_e) {}
    }
    if (bridge && bridge.getSchedulerStatusNative) {
      try { scheduler = JSON.parse(bridge.getSchedulerStatusNative()); } catch (_e) {}
    }
    if (bridge && bridge.getNetworkStateNative) {
      try { network = JSON.parse(bridge.getNetworkStateNative()); } catch (_e) {}
    }
    if (bridge && bridge.getAgentSwarmConfigNative) {
      try { state.swarm = Object.assign(state.swarm, JSON.parse(bridge.getAgentSwarmConfigNative())); } catch (_e) {}
    }
    refreshAccountStatusesFromVault();
    applyTheme(state.darkTheme, false);
    bindEvents();
    renderTopbar();
    renderExec();
    startCountdownLoop();

    // Support URL hash tab selection for quick QA previews (?tab=dash&theme=light)
    try {
      const params = new URLSearchParams(window.location.search);
      if (params.get('theme') === 'light') applyTheme(false, false);
      if (params.get('theme') === 'dark') applyTheme(true, false);
      const startTab = params.get('tab');
      if (startTab && $(`tab-${startTab}`)) switchTab(startTab);
      if (params.get('sub') && startTab === 'rsv') {
        activeRsvSub = params.get('sub');
        renderReservationsTab();
      }
      if (params.get('modal')) openModal(params.get('modal'));
    } catch (_e) {}

    setTimeout(() => {
      const sp = $('splash');
      if (sp) sp.classList.add('hidden');
    }, 340);
  }

  document.addEventListener('DOMContentLoaded', init);
})();

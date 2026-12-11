/* PackSmart v4 — Interactive Advisor & Materials Studio */
(() => {
  const $ = id => document.getElementById(id);

  function el(tag, cls, text) {
    const node = document.createElement(tag);
    if (cls) node.className = cls;
    if (text != null) node.textContent = text;
    return node;
  }

  function svgEl(tag, attrs = {}) {
    const node = document.createElementNS('http://www.w3.org/2000/svg', tag);
    for (const [k, v] of Object.entries(attrs)) node.setAttribute(k, v);
    return node;
  }

  /* ---- Theme Toggle ---- */
  function initTheme() {
    const root = document.documentElement;
    const saved = localStorage.getItem('packsmart_theme');
    const prefersDark = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches;
    const theme = saved || (prefersDark ? 'dark' : 'light');
    applyTheme(theme);

    const btn = $('themeToggle');
    if (btn) {
      btn.addEventListener('click', () => {
        const next = root.getAttribute('data-theme') === 'dark' ? 'light' : 'dark';
        localStorage.setItem('packsmart_theme', next);
        applyTheme(next);
      });
    }
  }

  function applyTheme(theme) {
    document.documentElement.setAttribute('data-theme', theme);
    const sun = $('iconSun');
    const moon = $('iconMoon');
    if (sun && moon) {
      sun.classList.toggle('hidden', theme !== 'dark');
      moon.classList.toggle('hidden', theme === 'dark');
    }
  }

  /* ---- AI Status ---- */
  let llmEnabled = false;
  async function loadStatus() {
    try {
      const res = await fetch('/api/status');
      const data = await res.json();
      llmEnabled = !!data.llmEnabled;
      const pill = $('aiStatusPill');
      const label = $('aiStatusLabel');
      const hint = $('aiInputHint');
      if (pill && label) {
        pill.classList.toggle('on', llmEnabled);
        label.textContent = llmEnabled ? 'AI Helper Online' : 'Rule-Based Mode';
      }
      if (hint) {
        hint.textContent = llmEnabled
          ? 'Type any dish or full sentence (e.g. "20 idlis for 1 day, eco-friendly").'
          : 'AI is off — search from the 66 catalogued foods (typos & plurals supported).';
      }
    } catch {
      // keep default offline state
    }
  }

  /* ---- Shared Materials Library State ---- */
  let allMaterials = [];
  let materialsLoaded = false;
  let activeFilter = 'all';

  async function ensureMaterialsLoaded() {
    if (materialsLoaded) return allMaterials;
    const res = await fetch('/api/materials');
    allMaterials = await res.json();
    materialsLoaded = true;
    const countBadge = $('materialsCountBadge');
    if (countBadge) countBadge.textContent = String(allMaterials.length);
    populateCategoryFilter();
    renderMaterials();
    return allMaterials;
  }

  function populateCategoryFilter() {
    const sel = $('matCategoryFilter');
    if (!sel) return;
    const cats = new Set();
    allMaterials.forEach(m => (m.suitableCategories || []).forEach(c => cats.add(c)));
    [...cats].sort().forEach(c => {
      const opt = el('option', null, c);
      opt.value = c;
      sel.append(opt);
    });
  }

  function initMaterialsExplorer() {
    const search = $('matSearch');
    const catSel = $('matCategoryFilter');
    const filterRow = $('matFilterChips');
    if (!search || !filterRow) return;

    const filters = [
      { id: 'all', label: 'All materials' },
      { id: 'microwave', label: 'Microwave-safe' },
      { id: 'freezer', label: 'Freezer-safe' },
      { id: 'liquid', label: 'Liquid-safe' },
      { id: 'transparent', label: 'See-through' },
      { id: 'eco', label: 'High Eco (7+)' },
      { id: 'cheap', label: 'Low Cost (7+)' }
    ];

    filterRow.replaceChildren();
    filters.forEach(f => {
      const btn = el('button', 'chip' + (f.id === activeFilter ? ' selected' : ''), f.label);
      btn.type = 'button';
      btn.addEventListener('click', () => {
        activeFilter = f.id;
        filterRow.querySelectorAll('.chip').forEach(c => c.classList.remove('selected'));
        btn.classList.add('selected');
        renderMaterials();
      });
      filterRow.append(btn);
    });

    search.addEventListener('input', renderMaterials);
    if (catSel) catSel.addEventListener('change', renderMaterials);

    const modalBackdrop = $('materialModal');
    const modalClose = $('modalCloseBtn');
    if (modalBackdrop && modalClose) {
      modalClose.addEventListener('click', () => modalBackdrop.classList.remove('open'));
      modalBackdrop.addEventListener('click', e => {
        if (e.target === modalBackdrop) modalBackdrop.classList.remove('open');
      });
      document.addEventListener('keydown', e => {
        if (e.key === 'Escape') modalBackdrop.classList.remove('open');
      });
    }
  }

  function renderMaterials() {
    const grid = $('materialsGrid');
    if (!grid) return;
    const q = ($('matSearch')?.value || '').trim().toLowerCase();
    const cat = $('matCategoryFilter')?.value || '';

    const filtered = allMaterials.filter(m => {
      if (q) {
        const hay = `${m.name} ${m.example} ${m.notes} ${(m.suitableCategories || []).join(' ')}`.toLowerCase();
        if (!hay.includes(q)) return false;
      }
      if (cat && !(m.suitableCategories || []).includes(cat)) return false;
      if (activeFilter === 'microwave' && !m.microwaveSafe) return false;
      if (activeFilter === 'freezer' && !m.freezerSafe) return false;
      if (activeFilter === 'liquid' && !m.liquidSafe) return false;
      if (activeFilter === 'transparent' && m.transparency < 6) return false;
      if (activeFilter === 'eco' && m.sustainability < 7) return false;
      if (activeFilter === 'cheap' && m.cost < 7) return false;
      return true;
    });

    const summary = $('matResultCount');
    if (summary) summary.textContent = `Showing ${filtered.length} of ${allMaterials.length} materials`;

    grid.replaceChildren();
    if (!filtered.length) {
      grid.append(el('div', 'card', 'No materials match those filters. Try clearing your search or category filter.'));
      return;
    }

    filtered.forEach(m => {
      const card = el('article', 'mat-card');
      card.tabIndex = 0;
      card.setAttribute('role', 'button');
      card.addEventListener('click', () => openMaterialModal(m));
      card.addEventListener('keydown', e => {
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          openMaterialModal(m);
        }
      });

      const head = el('div', 'mat-card-head');
      const img = el('img', 'mat-card-img');
      img.src = m.image;
      img.alt = m.name;
      const titleBox = el('div');
      titleBox.append(el('h3', null, m.name));
      titleBox.append(el('div', 'ex', m.example));
      head.append(img, titleBox);

      const badges = el('div', 'pill-row');
      if (m.microwaveSafe) badges.append(el('span', 'pill accent', 'Microwave'));
      if (m.freezerSafe) badges.append(el('span', 'pill indigo', 'Freezer'));
      if (m.liquidSafe) badges.append(el('span', 'pill', 'Liquid-safe'));
      if (m.transparency >= 6) badges.append(el('span', 'pill', 'See-through'));
      badges.append(el('span', 'pill', `Max ${Math.round(m.maxTempC)}°C`));

      const stats = el('div', 'mat-stats');
      stats.append(
        miniBar('Moisture', m.moistureBarrier),
        miniBar('Oxygen', m.oxygenBarrier),
        miniBar('Eco score', m.sustainability),
        miniBar('Cost score', m.cost)
      );

      card.append(head, badges, stats);
      grid.append(card);
    });
  }

  function miniBar(label, val) {
    const wrap = el('div', 'mat-stat-row');
    const top = el('div');
    top.append(el('span', null, label), el('b', null, `${val}/10`));
    const meter = el('div', 'meter');
    const fill = el('i');
    fill.style.width = `${Math.min(100, Math.max(0, val * 10))}%`;
    meter.append(fill);
    wrap.append(top, meter);
    return wrap;
  }

  function openMaterialModal(m) {
    const modal = $('materialModal');
    const body = $('modalBody');
    if (!modal || !body) return;
    body.replaceChildren();

    const head = el('div', 'mat-card-head');
    const img = el('img', 'mat-card-img');
    img.src = m.image;
    img.alt = m.name;
    img.style.width = '88px';
    img.style.height = '88px';
    const info = el('div');
    info.append(el('h2', 'food-name', m.name));
    info.append(el('div', 'winner-ex', `Everyday example: ${m.example}`));
    head.append(img, info);

    const note = el('p', 'explanation-box', m.notes);

    const flags = el('div', 'pill-row');
    flags.style.margin = '14px 0';
    flags.append(
      el('span', m.microwaveSafe ? 'pill accent' : 'pill', m.microwaveSafe ? 'Microwave-safe' : 'Not microwave-safe'),
      el('span', m.freezerSafe ? 'pill indigo' : 'pill', m.freezerSafe ? 'Freezer-safe' : 'Not freezer-safe'),
      el('span', m.liquidSafe ? 'pill accent' : 'pill', m.liquidSafe ? 'Liquid-safe' : 'Not liquid-safe'),
      el('span', m.solidSafe ? 'pill' : 'pill', m.solidSafe ? 'Solid-safe' : 'Liquid-only'),
      el('span', 'pill amber', `Max temp ${Math.round(m.maxTempC)}°C`)
    );

    const grid = el('div', 'sens-grid');
    [
      ['Oxygen barrier', m.oxygenBarrier],
      ['Moisture barrier', m.moistureBarrier],
      ['Light barrier', m.lightBarrier],
      ['Breathability', m.breathability],
      ['Strength', m.strength],
      ['Transparency', m.transparency],
      ['Cost score (10=cheapest)', m.cost],
      ['Sustainability', m.sustainability]
    ].forEach(([lbl, val]) => grid.append(sensitivityMeter(lbl, val, false)));

    const catsWrap = el('div');
    catsWrap.style.marginTop = '16px';
    catsWrap.append(el('div', 'section-label', 'Suitable Food Categories'));
    const catPills = el('div', 'pill-row');
    (m.suitableCategories || []).forEach(c => catPills.append(el('span', 'pill', c)));
    catsWrap.append(catPills);

    body.append(head, note, flags, grid, catsWrap);
    modal.classList.add('open');
  }

  /* ---- Advisor Workspace ---- */
  function initAdvisor() {
    const foodInput = $('foodInput');
    if (!foodInput) return;

    const acBox = $('autocompleteList');
    const clearBtn = $('clearFoodBtn');
    const costSlider = $('costSlider');
    const ecoSlider = $('ecoSlider');
    const costVal = $('costSliderVal');
    const ecoVal = $('ecoSliderVal');
    const clearCheck = $('requireClear');
    const microCheck = $('requireMicro');

    let allFoods = [];
    let selectedShelfDays = null;
    let acIndex = -1;
    let currentRanked = [];
    let selectedCompareIds = new Set();
    let rankedViewMode = 'list'; // 'list' | 'compare'

    // Quick chips
    const quickFoods = [
      'Idli', 'Dosa', 'Momos', 'Pani puri', 'Pizza', 'Vada pav',
      'Biryani', 'Chai', 'Instant noodles', 'Basmati rice', 'Pickle', 'Curd', 'Mithai', 'Kombucha'
    ];
    const chipsBox = $('quickChips');
    quickFoods.forEach(f => {
      const b = el('button', 'chip', f);
      b.type = 'button';
      b.addEventListener('click', () => {
        foodInput.value = f;
        syncClearBtn();
        closeAutocomplete();
        runRecommend();
      });
      chipsBox.append(b);
    });

    // Fetch autocomplete terms
    fetch('/api/foods')
      .then(r => r.json())
      .then(list => { allFoods = list || []; })
      .catch(() => {});

    // Shelf life pills
    const shelfOptions = [
      { days: null, label: 'Auto' },
      { days: 1, label: 'Same day' },
      { days: 3, label: '2–3 days' },
      { days: 7, label: '1 week' },
      { days: 14, label: '2 weeks' },
      { days: 30, label: '1 month' },
      { days: 90, label: '3 months' },
      { days: 180, label: '6 months' },
      { days: 365, label: '1+ year' }
    ];
    const lifeGrid = $('lifeGrid');
    const lifeBadge = $('lifeBadge');
    shelfOptions.forEach(opt => {
      const btn = el('button', 'life-pill' + (opt.days === null ? ' active' : ''), opt.label);
      btn.type = 'button';
      btn.addEventListener('click', () => {
        selectedShelfDays = opt.days;
        lifeGrid.querySelectorAll('.life-pill').forEach(p => p.classList.remove('active'));
        btn.classList.add('active');
        if (lifeBadge) lifeBadge.textContent = opt.label;
      });
      lifeGrid.append(btn);
    });

    // Priority presets + sliders
    const presets = {
      cheap: [0.9, 0.2],
      balanced: [0.5, 0.5],
      eco: [0.2, 0.9]
    };

    function syncSliders() {
      costVal.textContent = `${Math.round(parseFloat(costSlider.value) * 100)}%`;
      ecoVal.textContent = `${Math.round(parseFloat(ecoSlider.value) * 100)}%`;
    }

    document.querySelectorAll('[data-preset]').forEach(btn => {
      btn.addEventListener('click', () => {
        document.querySelectorAll('[data-preset]').forEach(b => b.classList.remove('active'));
        btn.classList.add('active');
        const [c, e] = presets[btn.dataset.preset];
        costSlider.value = String(c);
        ecoSlider.value = String(e);
        syncSliders();
      });
    });

    [costSlider, ecoSlider].forEach(sl => {
      sl.addEventListener('input', () => {
        document.querySelectorAll('[data-preset]').forEach(b => b.classList.remove('active'));
        syncSliders();
      });
    });
    syncSliders();

    // Toggle cards visual state
    [clearCheck, microCheck].forEach(cb => {
      const card = cb.closest('.toggle-card');
      const sync = () => card.classList.toggle('checked', cb.checked);
      cb.addEventListener('change', sync);
      sync();
    });

    // Autocomplete
    function syncClearBtn() {
      clearBtn.classList.toggle('visible', foodInput.value.trim().length > 0);
    }

    function closeAutocomplete() {
      acBox.classList.remove('open');
      acIndex = -1;
    }

    function showAutocomplete(query) {
      const q = query.trim().toLowerCase();
      if (!q || !allFoods.length) {
        closeAutocomplete();
        return;
      }
      const starts = allFoods.filter(f => f.toLowerCase().startsWith(q));
      const contains = allFoods.filter(f => !f.toLowerCase().startsWith(q) && f.toLowerCase().includes(q));
      const matches = [...starts, ...contains].slice(0, 8);
      if (!matches.length) {
        closeAutocomplete();
        return;
      }
      acBox.replaceChildren();
      acIndex = -1;
      matches.forEach(item => {
        const btn = el('button', 'ac-item');
        btn.type = 'button';
        btn.append(el('span', null, item));
        btn.append(el('span', 'val-badge', 'Catalog'));
        btn.addEventListener('mousedown', e => {
          e.preventDefault();
          foodInput.value = item;
          syncClearBtn();
          closeAutocomplete();
          runRecommend();
        });
        acBox.append(btn);
      });
      acBox.classList.add('open');
    }

    foodInput.addEventListener('input', () => {
      syncClearBtn();
      showAutocomplete(foodInput.value);
    });

    foodInput.addEventListener('keydown', e => {
      const items = acBox.querySelectorAll('.ac-item');
      if (e.key === 'ArrowDown' && acBox.classList.contains('open')) {
        e.preventDefault();
        acIndex = Math.min(items.length - 1, acIndex + 1);
        items.forEach((it, idx) => it.classList.toggle('active', idx === acIndex));
      } else if (e.key === 'ArrowUp' && acBox.classList.contains('open')) {
        e.preventDefault();
        acIndex = Math.max(0, acIndex - 1);
        items.forEach((it, idx) => it.classList.toggle('active', idx === acIndex));
      } else if (e.key === 'Enter') {
        if (acBox.classList.contains('open') && acIndex >= 0 && items[acIndex]) {
          e.preventDefault();
          foodInput.value = items[acIndex].firstChild.textContent;
          syncClearBtn();
          closeAutocomplete();
        }
        runRecommend();
      } else if (e.key === 'Escape') {
        closeAutocomplete();
      }
    });

    foodInput.addEventListener('blur', () => setTimeout(closeAutocomplete, 150));

    clearBtn.addEventListener('click', () => {
      foodInput.value = '';
      syncClearBtn();
      closeAutocomplete();
      foodInput.focus();
    });

    $('recommendBtn').addEventListener('click', runRecommend);

    // Starter scenario cards on welcome state
    document.querySelectorAll('[data-scenario]').forEach(btn => {
      btn.addEventListener('click', () => {
        const cfg = JSON.parse(btn.dataset.scenario);
        foodInput.value = cfg.food;
        syncClearBtn();
        if (cfg.days !== undefined) {
          selectedShelfDays = cfg.days;
          lifeGrid.querySelectorAll('.life-pill').forEach((p, idx) => {
            p.classList.toggle('active', shelfOptions[idx].days === cfg.days);
          });
          if (lifeBadge) {
            const match = shelfOptions.find(o => o.days === cfg.days);
            lifeBadge.textContent = match ? match.label : `${cfg.days}d`;
          }
        }
        if (cfg.cost != null && cfg.eco != null) {
          costSlider.value = String(cfg.cost);
          ecoSlider.value = String(cfg.eco);
          document.querySelectorAll('[data-preset]').forEach(b => b.classList.remove('active'));
          syncSliders();
        }
        runRecommend();
      });
    });

    /* ---- Execute Recommendation ---- */
    async function runRecommend() {
      const stage = $('resultsStage');
      const query = foodInput.value.trim();
      if (!query) {
        stage.replaceChildren(el('div', 'card err-card fade-in', 'Please enter a food or dish you want to pack.'));
        foodInput.focus();
        return;
      }

      const btn = $('recommendBtn');
      btn.disabled = true;
      btn.querySelector('span').textContent = 'Analyzing packaging fit…';

      stage.replaceChildren(
        el('div', 'skeleton fade-in'),
        el('div', 'skeleton fade-in')
      );

      const reqBody = {
        query,
        costWeight: parseFloat(costSlider.value),
        sustainabilityWeight: parseFloat(ecoSlider.value),
        shelfLifeDays: selectedShelfDays,
        requireTransparent: clearCheck.checked,
        microwaveSafe: microCheck.checked
      };

      try {
        const res = await fetch('/api/recommend', {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(reqBody)
        });
        const data = await res.json();
        if (!res.ok) {
          stage.replaceChildren(el('div', 'card err-card fade-in', data.error || 'Could not evaluate that request.'));
          return;
        }
        renderResults(data, reqBody);
      } catch {
        stage.replaceChildren(el('div', 'card err-card fade-in', 'Network error contacting PackSmart server. Please try again.'));
      } finally {
        btn.disabled = false;
        btn.querySelector('span').textContent = 'Find Best Packaging';
      }
    }

    function renderResults(data, reqBody) {
      const stage = $('resultsStage');
      stage.replaceChildren();

      const days = data.shelfLifeDays;
      const lifeText = days <= 1 ? 'Same day (~24h)' : `${days} days`;

      if (!data.ranked || !data.ranked.length) {
        const empty = el('div', 'card fade-in');
        empty.append(el('h3', 'food-name', `No material matches every constraint for ${data.commodity.name}`));
        empty.append(el('p', 'explanation-box', 'Try turning off "See-through" or "Microwave-safe" constraints to expand viable materials.'));
        (data.warnings || []).forEach(w => empty.append(el('div', 'callout warn', w)));
        stage.append(empty);
        if (data.rejected?.length) stage.append(buildRejectedCard(data.rejected));
        return;
      }

      currentRanked = data.ranked;
      selectedCompareIds = new Set(currentRanked.slice(0, Math.min(3, currentRanked.length)).map(r => r.material.id));

      // 1. Top Recommendation Hero Card
      stage.append(buildWinnerCard(data, lifeText));

      // 2. Ranked Alternatives & Side-by-Side Comparison
      if (currentRanked.length > 1) {
        stage.append(buildRankedAndCompareCard());
      }

      // 3. AI Second Opinion Card
      stage.append(buildSecondOpinionCard(data, reqBody));

      // 4. Rejected Options
      if (data.rejected?.length) {
        stage.append(buildRejectedCard(data.rejected));
      }
    }

    function buildWinnerCard(data, lifeText) {
      const top = data.ranked[0];
      const m = top.material;
      const confLabel = data.confidence >= 0.8 ? 'Clear winner' : data.confidence >= 0.65 ? 'Good match' : 'Close call';

      const card = el('section', 'card winner-card fade-in');
      const header = el('div', 'winner-header');

      const frame = el('div', 'mat-frame');
      const img = el('img');
      img.src = m.image;
      img.alt = m.name;
      frame.append(img);

      const mid = el('div');
      const badgeRow = el('div', 'pill-row');
      badgeRow.append(el('span', 'pill accent', `#1 Top Recommendation · ${confLabel}`));
      badgeRow.append(el('span', 'pill', `For ${data.commodity.name}`));
      badgeRow.append(el('span', 'pill', `Keeps ~${lifeText}`));
      if (data.commodity.aiInferred) badgeRow.append(el('span', 'pill amber', 'AI-estimated food'));
      if (data.llmUsed) badgeRow.append(el('span', 'pill indigo', 'AI-assisted explanation'));
      mid.append(badgeRow);
      mid.append(el('h2', 'winner-title', m.name));
      mid.append(el('div', 'winner-ex', `Everyday example: ${m.example}`));

      const quickTags = el('div', 'pill-row');
      if (m.microwaveSafe) quickTags.append(el('span', 'pill', 'Microwave-safe'));
      if (m.freezerSafe) quickTags.append(el('span', 'pill', 'Freezer-safe'));
      if (m.transparency >= 6) quickTags.append(el('span', 'pill', 'See-through'));
      quickTags.append(el('span', 'pill', `Max ${Math.round(m.maxTempC)}°C`));
      mid.append(quickTags);

      const ring = buildScoreRing(top.score);

      header.append(frame, mid, ring);
      card.append(header);

      // Score contributions breakdown
      if (top.contributions && Object.keys(top.contributions).length) {
        const contrib = el('div', 'contrib-panel');
        const cTitle = el('div', 'contrib-title');
        cTitle.append(el('span', null, 'Score Breakdown (MCDA Points)'), el('span', null, `Total: ${top.score} / 100`));
        const bars = el('div', 'contrib-bars');

        const entries = Object.entries(top.contributions).sort((a, b) => b[1] - a[1]);
        const maxVal = Math.max(1, ...entries.map(([, v]) => v));
        entries.forEach(([k, v]) => {
          const row = el('div', 'contrib-row');
          const meta = el('div', 'contrib-meta');
          meta.append(el('span', null, k), el('span', null, `+${v} pts`));
          const meter = el('div', 'meter');
          const fill = el('i');
          fill.style.width = `${Math.round((v / maxVal) * 100)}%`;
          meter.append(fill);
          row.append(meta, meter);
          bars.append(row);
        });
        contrib.append(cTitle, bars);
        card.append(contrib);
      }

      // Explanation
      card.append(el('p', 'explanation-box', data.explanation || m.notes));

      // Tip & Warnings
      if (data.commodity.tip) {
        const tip = el('div', 'callout tip');
        tip.append(el('strong', null, 'Packing tip:'), el('span', null, data.commodity.tip));
        card.append(tip);
      }
      (data.warnings || []).forEach(w => {
        const warn = el('div', 'callout warn');
        warn.append(el('strong', null, 'Note:'), el('span', null, w));
        card.append(warn);
      });

      return card;
    }

    function buildScoreRing(score) {
      const r = 38;
      const circ = 2 * Math.PI * r;
      const offset = circ * (1 - Math.min(100, Math.max(0, score)) / 100);
      const wrap = el('div', 'score-ring');
      const svg = svgEl('svg', { viewBox: '0 0 96 96' });
      const bg = svgEl('circle', { class: 'ring-bg', cx: '48', cy: '48', r: String(r) });
      const fg = svgEl('circle', {
        class: 'ring-fg',
        cx: '48',
        cy: '48',
        r: String(r),
        'stroke-dasharray': circ.toFixed(1),
        'stroke-dashoffset': circ.toFixed(1)
      });
      svg.append(bg, fg);
      requestAnimationFrame(() => { fg.setAttribute('stroke-dashoffset', offset.toFixed(1)); });

      const val = el('div', 'score-ring-val');
      val.append(el('strong', null, String(Math.round(score))), el('span', null, '/ 100'));
      wrap.append(svg, val);
      return wrap;
    }

    function buildRankedAndCompareCard() {
      const card = el('section', 'card fade-in');
      const head = el('div', 'section-head-row');
      head.append(el('h3', null, 'Top Ranked Alternatives & Comparison'));

      const pills = el('div', 'view-pills');
      const btnList = el('button', 'view-pill' + (rankedViewMode === 'list' ? ' active' : ''), 'Ranked List');
      const btnCmp = el('button', 'view-pill' + (rankedViewMode === 'compare' ? ' active' : ''), 'Side-by-Side Matrix');
      btnList.type = 'button';
      btnCmp.type = 'button';
      pills.append(btnList, btnCmp);
      head.append(pills);

      const content = el('div');

      function drawBody() {
        btnList.classList.toggle('active', rankedViewMode === 'list');
        btnCmp.classList.toggle('active', rankedViewMode === 'compare');
        content.replaceChildren();
        if (rankedViewMode === 'list') {
          content.append(renderRankedList(drawBody));
        } else {
          content.append(renderCompareMatrix());
        }
      }

      btnList.addEventListener('click', () => { rankedViewMode = 'list'; drawBody(); });
      btnCmp.addEventListener('click', () => { rankedViewMode = 'compare'; drawBody(); });

      drawBody();
      card.append(head, content);
      return card;
    }

    function renderRankedList(onToggleCompare) {
      const list = el('div', 'ranked-list');
      currentRanked.forEach((r, idx) => {
        const m = r.material;
        const row = el('div', 'rank-item');
        row.append(el('div', 'rank-num', `#${idx + 1}`));

        const img = el('img', 'rank-thumb');
        img.src = m.image;
        img.alt = m.name;
        row.append(img);

        const mid = el('div');
        mid.append(el('div', 'rank-name', m.name));
        mid.append(el('div', 'rank-ex', m.example));
        const meter = el('div', 'meter');
        const fill = el('i');
        fill.style.width = `${r.score}%`;
        meter.append(fill);
        mid.append(meter);

        const right = el('div', 'rank-right');
        right.append(el('div', 'rank-score', `${r.score} / 100`));

        const cmpLbl = el('label', 'compare-check');
        const cb = el('input');
        cb.type = 'checkbox';
        cb.checked = selectedCompareIds.has(m.id);
        cb.addEventListener('change', () => {
          if (cb.checked) {
            if (selectedCompareIds.size >= 4) {
              const first = selectedCompareIds.values().next().value;
              selectedCompareIds.delete(first);
            }
            selectedCompareIds.add(m.id);
          } else if (selectedCompareIds.size > 2) {
            selectedCompareIds.delete(m.id);
          } else {
            cb.checked = true;
          }
          if (rankedViewMode === 'compare') onToggleCompare();
        });
        cmpLbl.append(cb, el('span', null, 'Compare'));
        right.append(cmpLbl);

        row.append(mid, right);
        list.append(row);
      });
      return list;
    }

    function renderCompareMatrix() {
      const chosen = currentRanked.filter(r => selectedCompareIds.has(r.material.id));
      const cols = chosen.length ? chosen : currentRanked.slice(0, 3);

      const wrap = el('div', 'compare-wrap');
      const table = el('table', 'compare-table');
      const thead = el('thead');
      const headRow = el('tr');
      headRow.append(el('th', null, 'Criterion'));
      cols.forEach(r => {
        const th = el('th');
        const box = el('div', 'compare-mat-head');
        const img = el('img');
        img.src = r.material.image;
        img.alt = r.material.name;
        box.append(img, el('span', null, r.material.name));
        th.append(box);
        headRow.append(th);
      });
      thead.append(headRow);

      const tbody = el('tbody');
      const rows = [
        ['Overall Score', r => `${r.score} / 100`],
        ['Everyday Example', r => r.material.example],
        ['Oxygen Barrier', r => `${r.material.oxygenBarrier} / 10`],
        ['Moisture Barrier', r => `${r.material.moistureBarrier} / 10`],
        ['Light Barrier', r => `${r.material.lightBarrier} / 10`],
        ['Sustainability', r => `${r.material.sustainability} / 10`],
        ['Cost (10=cheapest)', r => `${r.material.cost} / 10`],
        ['Max Temp', r => `${Math.round(r.material.maxTempC)}°C`],
        ['Microwave-safe', r => r.material.microwaveSafe ? 'Yes' : 'No'],
        ['Freezer-safe', r => r.material.freezerSafe ? 'Yes' : 'No'],
        ['See-through', r => r.material.transparency >= 6 ? 'Yes' : 'No']
      ];

      rows.forEach(([label, getter]) => {
        const tr = el('tr');
        tr.append(el('td', null, label));
        cols.forEach(r => tr.append(el('td', null, getter(r))));
        tbody.append(tr);
      });

      table.append(thead, tbody);
      wrap.append(table);
      return wrap;
    }

    function buildSecondOpinionCard(data, reqBody) {
      const card = el('section', 'card ai-card fade-in');
      const head = el('div', 'section-head-row');
      const titleBox = el('div');
      titleBox.append(el('h3', null, 'AI Second Opinion'));
      titleBox.append(el('div', 'rank-ex', 'Independent ideas from the AI, including alternatives outside the 33-material catalogue.'));
      head.append(titleBox);

      if (!llmEnabled) {
        card.append(head);
        card.append(el('div', 'callout warn', 'AI helper is currently offline. Add a GEMINI_API_KEY and restart to enable second opinions.'));
        return card;
      }

      const btn = el('button', 'btn-secondary', 'Get AI Second Opinion');
      btn.type = 'button';
      head.append(btn);
      card.append(head);

      const box = el('div');
      card.append(box);

      btn.addEventListener('click', async () => {
        btn.disabled = true;
        btn.textContent = 'Asking AI…';
        box.replaceChildren(el('div', 'skeleton'));
        try {
          const res = await fetch('/api/second-opinion', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
              commodity: data.commodity.name,
              shelfLifeDays: data.shelfLifeDays,
              costWeight: reqBody.costWeight,
              sustainabilityWeight: reqBody.sustainabilityWeight,
              requireTransparent: reqBody.requireTransparent,
              microwaveSafe: reqBody.microwaveSafe
            })
          });
          const so = await res.json();
          box.replaceChildren();
          if (!res.ok) {
            box.append(el('div', 'callout warn', so.error || 'AI could not respond right now.'));
            return;
          }
          const grid = el('div', 'sug-grid');
          (so.suggestions || []).forEach(s => {
            const item = el('div', 'sug-item');
            item.append(el('strong', null, s.material));
            const tagCls = s.matchesTopChoice ? 'pill accent' : s.inCatalogue ? 'pill indigo' : 'pill amber';
            const tagTxt = s.matchesTopChoice ? "Matches engine's #1" : s.inCatalogue ? 'In catalogue' : 'External (unverified)';
            item.append(el('span', tagCls, tagTxt));
            if (s.why) item.append(el('p', null, s.why));
            if (s.caution) item.append(el('div', 'callout warn', `Caution: ${s.caution}`));
            grid.append(item);
          });
          box.append(grid);
          if (so.disclaimer) box.append(el('div', 'callout warn', so.disclaimer));
          btn.textContent = 'Refresh AI Opinion';
        } catch {
          box.replaceChildren(el('div', 'callout warn', 'Could not reach the AI helper. Please try again.'));
        } finally {
          btn.disabled = false;
        }
      });

      return card;
    }

    function buildRejectedCard(rejected) {
      const det = el('details', 'card fade-in');
      const sum = el('summary');
      sum.append(
        el('span', null, `Why were ${rejected.length} other materials ruled out?`),
        el('span', 'val-badge', 'Show details')
      );
      det.addEventListener('toggle', () => {
        sum.lastChild.textContent = det.open ? 'Hide details' : 'Show details';
      });
      const grid = el('div', 'rejected-grid');
      rejected.forEach(r => {
        const item = el('div', 'rejected-item');
        item.append(el('strong', null, r.material), el('span', null, r.reason));
        grid.append(item);
      });
      det.append(sum, grid);
      return det;
    }
  }

  function sensitivityMeter(label, value, warnHigh) {
    const item = el('div', 'sens-item');
    const top = el('div', 'sens-top');
    top.append(el('span', null, label), el('b', null, `${value}/10`));
    const meter = el('div', 'meter' + (warnHigh && value >= 7 ? ' high' : ''));
    const fill = el('i');
    fill.style.width = `${Math.min(100, Math.max(0, value * 10))}%`;
    meter.append(fill);
    item.append(top, meter);
    return item;
  }

  /* ---- Unified Tab Switching (on index.html) ---- */
  function initTabs() {
    const tabAdvisor = $('tabAdvisor');
    const tabMaterials = $('tabMaterials');
    const viewAdvisor = $('viewAdvisor');
    const viewMaterials = $('viewMaterials');
    if (!tabAdvisor || !tabMaterials || !viewAdvisor || !viewMaterials) return;

    function switchTo(view) {
      const isMat = view === 'materials';
      tabAdvisor.classList.toggle('active', !isMat);
      tabMaterials.classList.toggle('active', isMat);
      viewAdvisor.classList.toggle('hidden', isMat);
      viewMaterials.classList.toggle('hidden', !isMat);
      if (isMat) ensureMaterialsLoaded();
    }

    tabAdvisor.addEventListener('click', () => switchTo('advisor'));
    tabMaterials.addEventListener('click', () => switchTo('materials'));

    if (window.location.hash === '#materials') switchTo('materials');
  }

  /* ---- Boot ---- */
  document.addEventListener('DOMContentLoaded', () => {
    initTheme();
    loadStatus();
    initMaterialsExplorer();
    initAdvisor();
    initTabs();

    // If running on standalone /materials.html, load materials right away
    if (!$('viewAdvisor') && $('materialsGrid')) {
      ensureMaterialsLoaded();
    } else {
      // Pre-populate badge count silently
      fetch('/api/materials')
        .then(r => r.json())
        .then(list => {
          allMaterials = list;
          materialsLoaded = true;
          const b = $('materialsCountBadge');
          if (b) b.textContent = String(list.length);
          populateCategoryFilter();
          renderMaterials();
        })
        .catch(() => {});
    }
  });
})();

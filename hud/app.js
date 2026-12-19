// ============================================================================
// CCG QUINQUE: DOUJIMA 1/2 — Sade & Rehberli Türkçe Taktiksel HUD İstemcisi
// ============================================================================

(() => {
  "use strict";

  const ASSET_CDN_BASE = "";

  const MODE_NAMES = [
    "LUB-DUB KALP ATIŞI",
    "KAGUNE NEFESİ",
    "KARARSIZ RC",
    "SABİT IŞIK",
    "GİZLİ SAVAŞ"
  ];

  const PRESET_NAMES = {
    stage: "SAHNE ŞOVU",
    photo: "FOTOĞRAF / VİDEO",
    duel: "DÜELLO",
    eco: "EKO MODU"
  };

  const CHOREO_ACTIONS = [
    "Karanlık Bekle",
    "Yumuşak Uyanış",
    "Lub-Dub Kalp Atışı",
    "Kagune Nefesi",
    "Kararsız RC",
    "Sabit Poz Işığı",
    "Darbe Flaş",
    "Aşırı Güç (Overdrive)",
    "Yavaş Kapanış"
  ];

  const CHOREO_TEMPLATES = {
    deploy: [
      { action: 0, durationMs: 2000, brightness: 100 },
      { action: 1, durationMs: 2000, brightness: 90 },
      { action: 6, durationMs: 1200, brightness: 100 },
      { action: 2, durationMs: 4000, brightness: 95 },
      { action: 7, durationMs: 2800, brightness: 100 }
    ],
    duel: [
      { action: 3, durationMs: 3000, brightness: 75 },
      { action: 4, durationMs: 4000, brightness: 95 },
      { action: 6, durationMs: 1500, brightness: 100 },
      { action: 2, durationMs: 5000, brightness: 95 },
      { action: 7, durationMs: 3500, brightness: 100 },
      { action: 8, durationMs: 3000, brightness: 85 }
    ],
    photo5: [
      { action: 0, durationMs: 5000, brightness: 100 },
      { action: 6, durationMs: 1000, brightness: 100 },
      { action: 5, durationMs: 5000, brightness: 100 }
    ]
  };

  const DEFAULT_PROFILES = [
    { id: 0, label: "13-bit 9000Hz", bits: 13, freqHz: 9000, maxDuty: 8191, dz110: 115, dz220: 180 },
    { id: 1, label: "14-bit 3600Hz", bits: 14, freqHz: 3600, maxDuty: 16383, dz110: 92, dz220: 145 },
    { id: 2, label: "13-bit 7200Hz", bits: 13, freqHz: 7200, maxDuty: 8191, dz110: 92, dz220: 145 },
    { id: 3, label: "13-bit 5000Hz", bits: 13, freqHz: 5000, maxDuty: 8191, dz110: 80, dz220: 95 },
    { id: 4, label: "12-bit 3000Hz", bits: 12, freqHz: 3000, maxDuty: 4095, dz110: 20, dz220: 35 }
  ];

  const state = {
    ws: null,
    connected: false,
    reconnectDelay: 800,
    profiles: DEFAULT_PROFILES,
    slots: [
      { used: false, name: "Özel 1", mode: 0, maxBri: 85, bpm: 65 },
      { used: false, name: "Özel 2", mode: 1, maxBri: 85, bpm: 65 },
      { used: false, name: "Özel 3", mode: 2, maxBri: 85, bpm: 65 }
    ],
    choreoSteps: CHOREO_TEMPLATES.deploy.map((s) => ({ ...s })),
    cfg: {
      powerOn: true,
      mode: 0,
      fullOffAtZero: false,
      maxBrightnessPct: 85,
      emberFloorPct: 2.5,
      heartBpm: 65,
      breathPeriodSec: 3.8,
      flickerIntensity: 0.55,
      ignitionRampMs: 900,
      rageEnabled: false,
      rageMaxBpm: 145,
      rageCoolSec: 14,
      stanceEnabled: false,
      stanceAngleDeg: 48,
      pwmProfile: 0,
      gateResistor: 0,
      deadzoneRaw: 115,
      gammaExponent: 2.4,
      imuEnabled: true,
      swingThreshold: 130,
      swingBoostGain: 0.8,
      clashThreshold: 2.6,
      clashPeakPct: 100,
      clashDecayMs: 420,
      clashCooldownMs: 280,
      vibSwitchEnabled: false,
      touchMode: 0,
      touchLocked: false,
      autoSleepMinutes: 0,
      battCalMultiplier: 1.0,
      battCapacityMah: 2600,
      battEcoEnabled: true,
      battShowUi: true,
      bleEnabled: false,
      bleTarget: "",
      bleRssiFar: -88,
      bleRssiNear: -52,
      apSsid: "doujima1/2",
      apPass: "doujima1234",
      staSsid: "",
      staPass: ""
    },
    telem: {
      bri: 0, pct: 0, raw: 0, maxD: 8191, freq: 9000, bits: 13,
      dzT: false, rmpT: false, od: false, clsh: false,
      rage: 0, tilt: 0, stCmb: true, chRun: false, chIdx: 0, chCnt: 0, chRem: 0,
      sw: 0, imp: 0, mpu: false, cal: false, tLck: false
    },
    waveHistory: new Array(110).fill(0),
    swingHistory: new Array(90).fill(0),
    impactHistory: new Array(90).fill(0),
    draggingControl: null,
    pendingDialogAction: null,
    selectedOtaFile: null
  };

  const $ = (id) => document.getElementById(id);

  function assetUrl(filename) {
    const clean = filename.replace(/^\/+/, "");
    return ASSET_CDN_BASE ? `${ASSET_CDN_BASE.replace(/\/+$/, "")}/assets/${clean}` : `/assets/${clean}`;
  }

  function initOfflineAssets() {
    document.querySelectorAll("img[data-asset]").forEach((img, idx) => {
      const target = assetUrl(img.dataset.asset);
      const retryLoad = () => {
        if (img.dataset.retried) {
          img.style.display = "none";
          const parent = img.closest(".avatar-frame, .art-banner");
          if (parent) parent.classList.add("img-failed");
          return;
        }
        img.dataset.retried = "1";
        setTimeout(() => {
          img.src = `${target}?r=${Date.now()}`;
        }, 350 + idx * 180);
      };
      img.addEventListener("error", retryLoad);
      img.addEventListener("load", () => {
        img.style.display = "";
        const parent = img.closest(".avatar-frame, .art-banner");
        if (parent) parent.classList.remove("img-failed");
        if (img.id === "avatar-img") drawMissionReportCard();
      });
      if (img.complete && img.naturalWidth === 0) {
        retryLoad();
      } else if (img.getAttribute("src") !== target) {
        img.src = target;
      }
    });
    const coreArt = $("core-art-img");
    if (coreArt) coreArt.setAttribute("href", assetUrl("doujima_core.webp"));
  }

  function showToast(msg, level = "info") {
    const host = $("toast-host");
    if (!host) return;
    const el = document.createElement("div");
    el.className = `toast ${level}`;
    el.textContent = msg;
    host.appendChild(el);
    setTimeout(() => {
      el.style.opacity = "0";
      el.style.transition = "opacity 220ms";
      setTimeout(() => el.remove(), 240);
    }, 3200);
  }

  function sendCmd(obj) {
    if (state.ws && state.ws.readyState === WebSocket.OPEN) {
      state.ws.send(JSON.stringify(obj));
    }
  }

  let patchBuffer = {};
  let patchTimer = null;
  function queuePatch(partial, immediate = false) {
    Object.assign(state.cfg, partial);
    Object.assign(patchBuffer, partial);
    if (immediate) {
      clearTimeout(patchTimer);
      patchTimer = null;
      const payload = patchBuffer;
      patchBuffer = {};
      sendCmd({ cmd: "set_config", patch: payload });
      return;
    }
    if (!patchTimer) {
      patchTimer = setTimeout(() => {
        patchTimer = null;
        const payload = patchBuffer;
        patchBuffer = {};
        sendCmd({ cmd: "set_config", patch: payload });
      }, 45);
    }
  }

  function syncSliderVisual(el, formattedText) {
    if (!el) return;
    el.style.setProperty("--attr-min", el.min || 0);
    el.style.setProperty("--attr-max", el.max || 100);
    el.style.setProperty("--control-value", el.value);
    if (formattedText) el.setAttribute("aria-valuetext", formattedText);
  }

  function getActiveProfile() {
    return state.profiles[state.cfg.pwmProfile] || DEFAULT_PROFILES[0];
  }

  function getProfileDefaultDz(profId, gateRes) {
    const p = state.profiles[profId] || DEFAULT_PROFILES[0];
    return gateRes === 1 ? p.dz220 : p.dz110;
  }

  function renderSlots() {
    for (let i = 0; i < 3; i++) {
      const s = state.slots[i];
      if (!s) continue;
      const inp = $(`slot-name-${i}`);
      if (inp && document.activeElement !== inp) {
        inp.value = s.name || `Özel ${i + 1}`;
      }
      const meta = $(`slot-meta-${i}`);
      if (meta) {
        meta.textContent = s.used
          ? `${MODE_NAMES[s.mode] || "Mod"} • %${Math.round(s.maxBri)}`
          : "Henüz boş";
      }
    }
  }

  function renderChoreoEditor() {
    const host = $("choreo-steps-editor");
    if (!host) return;
    host.innerHTML = "";
    let totalMs = 0;

    state.choreoSteps.forEach((st, idx) => {
      totalMs += st.durationMs;
      const row = document.createElement("div");
      row.className = "choreo-step-row";

      const num = document.createElement("span");
      num.className = "mono muted";
      num.textContent = `${idx + 1}.`;

      const sel = document.createElement("select");
      CHOREO_ACTIONS.forEach((lbl, aIdx) => {
        const opt = document.createElement("option");
        opt.value = String(aIdx);
        opt.textContent = lbl;
        if (aIdx === st.action) opt.selected = true;
        sel.appendChild(opt);
      });
      sel.addEventListener("change", () => {
        state.choreoSteps[idx].action = Number(sel.value);
      });

      const durInp = document.createElement("input");
      durInp.type = "number";
      durInp.min = "0.5";
      durInp.max = "30";
      durInp.step = "0.5";
      durInp.value = (st.durationMs / 1000).toFixed(1);
      durInp.title = "Süre (saniye)";
      durInp.addEventListener("change", () => {
        const sec = Math.max(0.5, Math.min(30, Number(durInp.value) || 2));
        state.choreoSteps[idx].durationMs = Math.round(sec * 1000);
        updateChoreoTotal();
      });

      const briInp = document.createElement("input");
      briInp.type = "number";
      briInp.min = "10";
      briInp.max = "100";
      briInp.step = "5";
      briInp.value = String(st.brightness);
      briInp.title = "Parlaklık (%)";
      briInp.addEventListener("change", () => {
        state.choreoSteps[idx].brightness = Math.max(10, Math.min(100, Number(briInp.value) || 90));
      });

      row.append(num, sel, durInp, briInp);
      host.appendChild(row);
    });

    $("choreo-total-sec").textContent = `Toplam ${(totalMs / 1000).toFixed(1)} sn (${state.choreoSteps.length} adım)`;
  }

  function updateChoreoTotal() {
    const totalMs = state.choreoSteps.reduce((acc, s) => acc + s.durationMs, 0);
    $("choreo-total-sec").textContent = `Toplam ${(totalMs / 1000).toFixed(1)} sn (${state.choreoSteps.length} adım)`;
  }

  function renderConfig() {
    const c = state.cfg;

    const btnPwr = $("btn-power");
    btnPwr.classList.toggle("active", !!c.powerOn);
    $("btn-power-title").textContent = c.powerOn ? "IŞIK AÇIK (UYANDIRILDI)" : "IŞIK KAPALI (UYKUDA)";
    $("btn-power-sub").textContent = c.powerOn ? "Yumuşakça kapatmak için dokun" : "Doujima1/2'yi uyandırmak için dokun";

    document.querySelectorAll(".mode-card").forEach((btn) => {
      btn.classList.toggle("active", Number(btn.dataset.mode) === c.mode);
    });
    $("mode-badge").textContent = MODE_NAMES[c.mode] || "KALP ATIŞI";

    // Sadece seçili modun hız kaydırıcısını göster — karmaşayı azalt!
    $("group-bpm").hidden = (c.mode !== 0);
    $("group-breath").hidden = (c.mode !== 1);
    $("group-flicker").hidden = (c.mode !== 2);
    $("group-ember").classList.toggle("dimmed", !!c.fullOffAtZero);
    $("lock-badge").hidden = !c.touchLocked;

    $("cfg-fullOffAtZero").checked = !!c.fullOffAtZero;
    $("cfg-touchLocked").checked = !!c.touchLocked;
    $("cfg-rageEnabled").checked = !!c.rageEnabled;
    $("cfg-stanceEnabled").checked = !!c.stanceEnabled;
    $("cfg-imuEnabled").checked = !!c.imuEnabled;
    $("cfg-vibSwitchEnabled").checked = !!c.vibSwitchEnabled;
    $("cfg-bleEnabled").checked = !!c.bleEnabled;
    $("cfg-battEcoEnabled").checked = !!c.battEcoEnabled;
    $("cfg-battShowUi").checked = !!c.battShowUi;

    document.querySelectorAll("[data-res]").forEach((b) => {
      b.classList.toggle("active", Number(b.dataset.res) === c.gateResistor);
    });
    document.querySelectorAll("[data-prof]").forEach((b) => {
      b.classList.toggle("active", Number(b.dataset.prof) === c.pwmProfile);
    });
    document.querySelectorAll("[data-touch]").forEach((b) => {
      b.classList.toggle("active", Number(b.dataset.touch) === c.touchMode);
    });

    const prof = getActiveProfile();
    const dzSlider = $("cfg-deadzoneRaw");
    dzSlider.max = String(Math.max(250, Math.min(Math.floor(prof.maxDuty * 0.12), 600)));

    const sliderBindings = [
      ["cfg-maxBrightnessPct", c.maxBrightnessPct, (v) => `%${Math.round(v)}`],
      ["cfg-emberFloorPct", c.emberFloorPct, (v) => `%${Number(v).toFixed(1)}`],
      ["cfg-heartBpm", c.heartBpm, (v) => `${Math.round(v)} BPM`],
      ["cfg-breathPeriodSec", c.breathPeriodSec, (v) => `${Number(v).toFixed(1)} sn`],
      ["cfg-flickerIntensity", c.flickerIntensity, (v) => `%${Math.round(v * 100)}`],
      ["cfg-ignitionRampMs", c.ignitionRampMs, (v) => `${Math.round(v)} ms`],
      ["cfg-rageMaxBpm", c.rageMaxBpm, (v) => `${Math.round(v)} BPM`],
      ["cfg-rageCoolSec", c.rageCoolSec, (v) => `${Math.round(v)} sn`],
      ["cfg-stanceAngleDeg", c.stanceAngleDeg, (v) => `${Math.round(v)}°`],
      ["cfg-swingThreshold", c.swingThreshold, (v) => `${Math.round(v)} °/s`],
      ["cfg-swingBoostGain", c.swingBoostGain, (v) => `${Number(v).toFixed(2)}×`],
      ["cfg-clashThreshold", c.clashThreshold, (v) => `${Number(v).toFixed(2)} G`],
      ["cfg-clashPeakPct", c.clashPeakPct, (v) => `%${Math.round(v)}`],
      ["cfg-clashDecayMs", c.clashDecayMs, (v) => `${Math.round(v)} ms`],
      ["cfg-clashCooldownMs", c.clashCooldownMs, (v) => `${Math.round(v)} ms`],
      ["cfg-bleRssiFar", c.bleRssiFar, (v) => `${Math.round(v)} dBm`],
      ["cfg-bleRssiNear", c.bleRssiNear, (v) => `${Math.round(v)} dBm`],
      ["cfg-deadzoneRaw", c.deadzoneRaw, (v) => `${Math.round(v)} tick`],
      ["cfg-gammaExponent", c.gammaExponent, (v) => Number(v).toFixed(2)],
      ["cfg-battCalMultiplier", c.battCalMultiplier, (v) => `${Number(v).toFixed(3)}×`],
      ["cfg-battCapacityMah", c.battCapacityMah, (v) => `${Math.round(v)} mAh`],
      ["cfg-autoSleepMinutes", c.autoSleepMinutes, (v) => (Number(v) === 0 ? "KAPALI" : `${Math.round(v)} dk`)]
    ];

    for (const [id, val, fmt] of sliderBindings) {
      const el = $(id);
      if (!el) continue;
      if (state.draggingControl !== id) el.value = String(val);
      const txt = fmt(Number(el.value));
      const readout = $(id.replace("cfg-", "val-"));
      if (readout) readout.textContent = txt;
      syncSliderVisual(el, txt);
    }

    const textFields = [
      ["cfg-bleTarget", c.bleTarget],
      ["cfg-apSsid", c.apSsid],
      ["cfg-apPass", c.apPass],
      ["cfg-staSsid", c.staSsid],
      ["cfg-staPass", c.staPass]
    ];
    for (const [id, val] of textFields) {
      const el = $(id);
      if (el && document.activeElement !== el) el.value = val || "";
    }

    $("meter-sw-thr").textContent = Math.round(c.swingThreshold);
    $("marker-swing").style.left = `${Math.min(99, (c.swingThreshold / 600) * 100)}%`;
    $("meter-imp-thr").textContent = Number(c.clashThreshold).toFixed(1);
    $("marker-impact").style.left = `${Math.min(99, (c.clashThreshold / 8.0) * 100)}%`;
    $("meter-tilt-thr").textContent = Math.round(c.stanceAngleDeg);
    $("marker-tilt").style.left = `${Math.min(99, (c.stanceAngleDeg / 90) * 100)}%`;

    renderSlots();
    updateDeadzoneReadouts();
    drawGammaCurve();
  }

  function updateDeadzoneReadouts() {
    const prof = getActiveProfile();
    const dz = Number(state.cfg.deadzoneRaw) || 0;
    const maxD = prof.maxDuty || 8191;
    const freq = prof.freqHz || 9000;
    const pulseUs = (dz / (maxD + 1)) * (1e6 / freq);
    const pct = (dz / (maxD + 1)) * 100;

    $("dz-raw-readout").textContent = `${dz} / ${maxD}`;
    $("dz-us-readout").textContent = `${pulseUs.toFixed(2)} µs`;
    $("dz-pct-readout").textContent = `%${pct.toFixed(2)}`;
  }

  function renderTelemetry(t) {
    state.telem = t;
    const pct = Number(t.pct) || 0;
    const normGlow = Math.max(0, Math.min(1, pct / 100));
    const ragePct = Math.round((Number(t.rage) || 0) * 100);
    const tilt = Number(t.tilt) || 0;

    document.documentElement.style.setProperty("--glow-level", normGlow.toFixed(3));
    const coreLayer = $("core-glow-layer");
    if (coreLayer) coreLayer.setAttribute("opacity", (0.08 + normGlow * 0.92).toFixed(3));

    $("hud-pct").textContent = pct.toFixed(1);
    $("hud-raw").textContent = t.raw;
    $("hud-maxd").textContent = t.maxD;
    $("hud-freq").textContent = t.freq;
    $("hud-rage").textContent = `%${ragePct}`;
    $("hud-tilt").textContent = `${tilt.toFixed(0)}°`;
    $("lab-live-duty").textContent = `${t.raw} / ${t.maxD}`;

    const stBadge = $("state-badge");
    if (t.bcn) {
      stBadge.textContent = "KULİS FENERİ";
      stBadge.className = "tac-badge badge-alert mono";
    } else if (t.mus) {
      stBadge.textContent = "MÜZİK EŞLİK";
      stBadge.className = "tac-badge badge-pine mono";
    } else if (t.chRun) {
      stBadge.textContent = "SAHNE AKIŞI";
      stBadge.className = "tac-badge badge-alert mono";
    } else if (t.dzT) {
      stBadge.textContent = "ÖLÜ BÖLGE";
      stBadge.className = "tac-badge badge-alert mono";
    } else if (t.rmpT) {
      stBadge.textContent = "ALT-UÇ TEST";
      stBadge.className = "tac-badge badge-pine mono";
    } else if (t.pwr) {
      stBadge.textContent = "AÇIK";
      stBadge.className = "tac-badge badge-crimson mono";
    } else {
      stBadge.textContent = "UYKUDA";
      stBadge.className = "tac-badge mono";
    }

    const bcnSw = $("btn-beacon-toggle");
    if (bcnSw) bcnSw.checked = !!t.bcn;

    const evBadge = $("event-badge");
    if (t.clsh) {
      evBadge.textContent = "DARBE";
      evBadge.hidden = false;
    } else if (t.od) {
      evBadge.textContent = "AŞIRI GÜÇ";
      evBadge.hidden = false;
    } else if (t.batEco) {
      evBadge.textContent = "EKO KORUMA";
      evBadge.hidden = false;
    } else {
      evBadge.hidden = true;
    }

    // Koreografi Canlı Şeridi
    const chBanner = $("choreo-live-banner");
    chBanner.hidden = !t.chRun;
    if (t.chRun) {
      $("choreo-live-text").textContent = `SAHNE AKIŞI: ADIM ${Number(t.chIdx) + 1}/${t.chCnt} • KALAN ${Number(t.chRem).toFixed(1)} sn`;
    }
    const chBadge = $("choreo-badge");
    chBadge.textContent = t.chRun ? `ADIM ${Number(t.chIdx) + 1}/${t.chCnt}` : "HAZIR";
    chBadge.className = `tac-badge mono ${t.chRun ? "badge-alert" : ""}`;

    // RC Öfke & Savaş Duruşu
    $("meter-rage-val").textContent = `%${ragePct}`;
    $("bar-rage").style.width = `${ragePct}%`;
    const rBadge = $("rage-badge");
    rBadge.textContent = ragePct >= 75 ? `ÖFKELİ %${ragePct}` : (ragePct > 5 ? `ISINIYOR %${ragePct}` : "SAKİN %0");
    rBadge.className = `tac-badge mono ${ragePct >= 75 ? "badge-alert" : (ragePct > 5 ? "badge-crimson" : "")}`;

    $("meter-tilt-val").textContent = `${tilt.toFixed(1)}°`;
    $("bar-tilt").style.width = `${Math.min(100, (tilt / 90) * 100)}%`;
    const stanceBadge = $("stance-badge");
    if (!state.cfg.stanceEnabled) {
      stanceBadge.textContent = "KAPALI";
      stanceBadge.className = "tac-badge mono";
    } else if (!t.mpu) {
      stanceBadge.textContent = "SENSÖR YOK";
      stanceBadge.className = "tac-badge mono";
    } else {
      stanceBadge.textContent = t.stCmb ? "SAVAŞ DURUŞU" : "DİNLENME";
      stanceBadge.className = `tac-badge mono ${t.stCmb ? "badge-crimson" : "badge-pine"}`;
    }

    // Ölü Bölge Test Butonu
    const holdBtn = $("btn-dz-hold");
    holdBtn.classList.toggle("active", !!t.dzT);
    $("btn-dz-hold-lbl").textContent = t.dzT ? "ÖLÜ BÖLGE TESTİNİ DURDUR" : "ÖLÜ BÖLGEYİ SABİT TUT";
    $("dz-test-badge").textContent = t.dzT ? "SABİT ÖLÜ BÖLGE" : (t.rmpT ? "RAMPA AKTİF" : "NORMAL");
    $("dz-test-badge").className = `tac-badge mono ${t.dzT ? "badge-alert" : (t.rmpT ? "badge-pine" : "")}`;

    // MPU6050
    const sw = Number(t.sw) || 0;
    const imp = Number(t.imp) || 0;
    $("meter-sw-val").textContent = sw.toFixed(1);
    $("meter-imp-val").textContent = imp.toFixed(2);
    $("bar-swing").style.width = `${Math.min(100, (sw / 600) * 100)}%`;
    $("bar-impact").style.width = `${Math.min(100, (imp / 8.0) * 100)}%`;

    const mpuBadge = $("mpu-status-badge");
    if (t.cal) {
      mpuBadge.textContent = "KALİBRE EDİLİYOR";
      mpuBadge.className = "tac-badge badge-alert mono";
    } else if (t.mpu) {
      mpuBadge.textContent = "SENSÖR BAĞLI";
      mpuBadge.className = "tac-badge badge-pine mono";
    } else {
      mpuBadge.textContent = "BAĞLI DEĞİL";
      mpuBadge.className = "tac-badge mono";
    }

    $("touch-state-badge").textContent = t.tLck ? "KİLİTLİ" : (t.tch ? "DOKUNULDU" : "BOŞTA");
    $("touch-state-badge").className = `tac-badge mono ${t.tLck ? "badge-amber" : (t.tch ? "badge-crimson" : "")}`;

    // 4S Batarya
    const battPill = $("batt-pill");
    if (t.batDet) {
      battPill.hidden = false;
      $("batt-pill-text").textContent = `${Number(t.batV).toFixed(1)}V • %${t.batP}`;
      battPill.classList.toggle("low", !!t.batLow && !t.batEco);
      battPill.classList.toggle("eco", !!t.batEco);
      $("batt-fill-svg").setAttribute("width", String(Math.max(1, Math.round((t.batP / 100) * 15))));
      $("sys-bat-v").textContent = `${Number(t.batV).toFixed(2)} V`;
      $("sys-bat-p").textContent = `%${t.batP}`;
      $("batt-state-badge").textContent = t.batEco ? "EKO (<12.4V)" : (t.batLow ? "DÜŞÜK (<12.8V)" : "4S NORMAL");
      $("batt-state-badge").className = `tac-badge mono ${t.batEco ? "badge-alert" : (t.batLow ? "badge-crimson" : "badge-pine")}`;
    } else {
      battPill.hidden = !state.cfg.battShowUi;
      $("batt-pill-text").textContent = "USB / YOK";
      battPill.classList.remove("low", "eco");
      $("batt-fill-svg").setAttribute("width", "15");
      $("sys-bat-v").textContent = "Algılanmadı";
      $("sys-bat-p").textContent = "--";
      $("batt-state-badge").textContent = "BÖLÜCÜ YOK";
      $("batt-state-badge").className = "tac-badge mono";
    }
    $("sys-adc-v").textContent = `${Number(t.adcV || 0).toFixed(3)} V`;
    const remM = Number(t.remM) || 0;
    const remTxt = remM > 0
      ? `~${Math.floor(remM / 60)} sa ${remM % 60} dk`
      : "--";
    $("sys-bat-rem").textContent = t.batDet ? remTxt : `${remTxt} (Tam Pil Tahmini)`;
    $("sys-bat-w").textContent = `${Number(t.pwrW || 0).toFixed(2)} W`;
    $("diag-swc").textContent = String(t.swC || 0);
    $("diag-clc").textContent = String(t.clC || 0);

    // BLE
    const bleBadge = $("ble-status-badge");
    if (t.bleAct) {
      bleBadge.textContent = t.bleSeen ? "HEDEF YAKINDA" : "TARANIYOR";
      $("ble-rssi-val").textContent = t.bleSeen ? `${t.bleRssi} dBm` : "Menzil dışı";
      const facPct = Math.round((Number(t.bleFac) || 0) * 100);
      $("ble-fac-val").textContent = `%${facPct}`;
      $("bar-ble").style.width = `${facPct}%`;
    } else {
      bleBadge.textContent = "KAPALI";
      $("ble-rssi-val").textContent = "-- dBm";
      $("ble-fac-val").textContent = "%100 (Kapalı)";
      $("bar-ble").style.width = "0%";
    }

    // Tanılama & Oturum Zirveleri
    $("diag-part").textContent = t.part || "app0";
    $("diag-heap").textContent = `${((Number(t.heap) || 0) / 1024).toFixed(1)} KB`;
    $("diag-up").textContent = formatUptime(Number(t.up) || 0);
    $("diag-rssi").textContent = t.staCon ? `${t.rssi} dBm` : "Bağlı Değil";
    $("diag-apip").textContent = t.apIp || "192.168.4.1";
    $("diag-staip").textContent = t.staCon && t.staIp ? t.staIp : "Bağlı Değil";
    $("diag-pkrg").textContent = `%${Number(t.pkRg) || 0}`;
    $("diag-pkw").textContent = `${(Number(t.pkW) || 0).toFixed(2)} W`;

    const staBadge = $("wifi-sta-badge");
    staBadge.textContent = t.staCon ? `STA: ${t.staIp}` : "YALNIZCA AP";
    staBadge.className = `tac-badge mono ${t.staCon ? "badge-pine" : ""}`;

    state.waveHistory.push(normGlow);
    if (state.waveHistory.length > 110) state.waveHistory.shift();
    state.swingHistory.push(Math.min(1, sw / 600));
    if (state.swingHistory.length > 90) state.swingHistory.shift();
    state.impactHistory.push(Math.min(1, imp / 8.0));
    if (state.impactHistory.length > 90) state.impactHistory.shift();

    drawWaveform();
    if (!$("panel-sensors").hidden) {
      drawSparkline("spark-swing", state.swingHistory, state.cfg.swingThreshold / 600, "#52B788");
      drawSparkline("spark-impact", state.impactHistory, state.cfg.clashThreshold / 8.0, "#FF1E38");
    }
  }

  function formatUptime(sec) {
    const h = Math.floor(sec / 3600);
    const m = Math.floor((sec % 3600) / 60);
    const s = Math.floor(sec % 60);
    return [h, m, s].map((n) => String(n).padStart(2, "0")).join(":");
  }

  function drawWaveform() {
    const canvas = $("wave-canvas");
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    const w = canvas.width;
    const h = canvas.height;
    ctx.clearRect(0, 0, w, h);

    ctx.strokeStyle = "rgba(255, 86, 114, 0.14)";
    ctx.lineWidth = 1;
    for (let y = 12; y < h; y += 14) {
      ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(w, y); ctx.stroke();
    }

    const pts = state.waveHistory;
    const step = w / (pts.length - 1);
    const grad = ctx.createLinearGradient(0, 0, 0, h);
    grad.addColorStop(0, "rgba(255, 34, 72, 0.58)");
    grad.addColorStop(0.55, "rgba(229, 9, 20, 0.22)");
    grad.addColorStop(1, "rgba(229, 9, 20, 0.02)");

    ctx.save();
    ctx.beginPath();
    pts.forEach((v, i) => {
      const x = i * step;
      const y = h - 4 - v * (h - 10);
      if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
    });
    ctx.shadowColor = "rgba(255, 24, 62, 0.92)";
    ctx.shadowBlur = 12;
    ctx.strokeStyle = "#FF2A50";
    ctx.lineWidth = 2.6;
    ctx.stroke();

    ctx.shadowBlur = 0;
    ctx.strokeStyle = "rgba(255, 214, 224, 0.72)";
    ctx.lineWidth = 0.9;
    ctx.stroke();
    ctx.restore();

    ctx.beginPath();
    pts.forEach((v, i) => {
      const x = i * step;
      const y = h - 4 - v * (h - 10);
      if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
    });
    ctx.lineTo(w, h); ctx.lineTo(0, h); ctx.closePath();
    ctx.fillStyle = grad;
    ctx.fill();
  }

  function drawSparkline(canvasId, data, thrNorm, color) {
    const canvas = $(canvasId);
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    const w = canvas.width;
    const h = canvas.height;
    ctx.clearRect(0, 0, w, h);

    const thrY = h - 3 - Math.max(0, Math.min(1, thrNorm)) * (h - 6);
    ctx.save();
    ctx.setLineDash([4, 4]);
    ctx.strokeStyle = "rgba(255,255,255,0.45)";
    ctx.beginPath(); ctx.moveTo(0, thrY); ctx.lineTo(w, thrY); ctx.stroke();
    ctx.restore();

    const step = w / (data.length - 1);
    ctx.beginPath();
    data.forEach((v, i) => {
      const x = i * step;
      const y = h - 3 - v * (h - 6);
      if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
    });
    ctx.strokeStyle = color;
    ctx.lineWidth = 1.8;
    ctx.stroke();
  }

  function drawGammaCurve() {
    const canvas = $("gamma-canvas");
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    const w = canvas.width;
    const h = canvas.height;
    ctx.clearRect(0, 0, w, h);

    const prof = getActiveProfile();
    const maxD = prof.maxDuty || 8191;
    const dz = Math.min(maxD, Number(state.cfg.deadzoneRaw) || 0);
    const gamma = Number(state.cfg.gammaExponent) || 2.4;
    const maxPct = (Number(state.cfg.maxBrightnessPct) || 85) / 100;
    const dzNorm = dz / maxD;
    const ceilNorm = dzNorm + maxPct * (1 - dzNorm);

    const dzY = h - 8 - dzNorm * (h - 16);
    ctx.fillStyle = "rgba(245,158,11,0.16)";
    ctx.fillRect(0, dzY, w, h - dzY);

    ctx.beginPath();
    for (let i = 0; i <= 80; i++) {
      const xNorm = i / 80;
      const yNorm = (i === 0 && state.cfg.fullOffAtZero) ? 0 : (dzNorm + Math.pow(xNorm, gamma) * (ceilNorm - dzNorm));
      const x = xNorm * w;
      const y = h - 8 - yNorm * (h - 16);
      if (i === 0) ctx.moveTo(x, y); else ctx.lineTo(x, y);
    }
    ctx.strokeStyle = "#FF1E38";
    ctx.lineWidth = 2.4;
    ctx.stroke();

    ctx.fillStyle = "#8D96A5";
    ctx.font = "11px monospace";
    ctx.fillText(`γ=${gamma.toFixed(2)} | ÖB=${dz} | TAVAN=%${Math.round(maxPct * 100)}`, 8, 16);
  }

  function setLinkStatus(online, label) {
    state.connected = online;
    const pill = $("ws-pill");
    pill.classList.toggle("offline", !online);
    $("ws-pill-text").textContent = label || (online ? "BAĞLI" : "KOPUK");
  }

  function connectWebSocket() {
    if (location.protocol === "file:") {
      setLinkStatus(false, "ÖNİZLEME");
      return;
    }
    const proto = location.protocol === "https:" ? "wss:" : "ws:";
    const url = `${proto}//${location.host}/ws`;
    let ws;
    try { ws = new WebSocket(url); } catch { scheduleReconnect(); return; }
    state.ws = ws;

    ws.onopen = () => { state.reconnectDelay = 800; setLinkStatus(true, "BAĞLI"); };
    ws.onmessage = (ev) => {
      let msg;
      try { msg = JSON.parse(ev.data); } catch { return; }
      if (msg.type === "config") {
        if (Array.isArray(msg.profiles) && msg.profiles.length) state.profiles = msg.profiles;
        if (Array.isArray(msg.slots) && msg.slots.length) state.slots = msg.slots;
        if (msg.version) $("diag-ver").textContent = `v${msg.version}`;
        if (msg.cfg) {
          Object.assign(state.cfg, msg.cfg);
          renderConfig();
        }
      } else if (msg.type === "telemetry") {
        renderTelemetry(msg);
      } else if (msg.type === "toast" && msg.msg) {
        showToast(msg.msg, msg.level || "info");
      }
    };
    ws.onclose = () => { setLinkStatus(false, "YENİDEN..."); scheduleReconnect(); };
    ws.onerror = () => ws.close();
  }

  function scheduleReconnect() {
    setTimeout(() => {
      state.reconnectDelay = Math.min(5000, state.reconnectDelay * 1.4);
      connectWebSocket();
    }, state.reconnectDelay);
  }

  function setupTabs() {
    const tabs = Array.from(document.querySelectorAll(".tab-btn"));
    tabs.forEach((btn) => {
      btn.addEventListener("click", () => {
        const target = btn.dataset.tab;
        tabs.forEach((t) => {
          const active = t.dataset.tab === target;
          t.classList.toggle("active", active);
          t.setAttribute("aria-selected", active ? "true" : "false");
          const panel = $(`panel-${t.dataset.tab}`);
          if (panel) panel.hidden = !active;
        });
        if (target === "pwm") drawGammaCurve();
        if (target === "system") drawMissionReportCard();
      });
    });
  }

  function setupDialog() {
    const dlg = $("confirm-dialog");
    if (!dlg) return;
    if (!("closedBy" in HTMLDialogElement.prototype)) {
      const outside = (e) => {
        const r = dlg.getBoundingClientRect();
        return e.clientX < r.left || e.clientX > r.right || e.clientY < r.top || e.clientY > r.bottom;
      };
      let pressedOutside = false;
      dlg.addEventListener("pointerdown", (e) => { pressedOutside = outside(e); });
      dlg.addEventListener("pointerup", (e) => { if (pressedOutside && outside(e)) dlg.close(); });
    }
    dlg.addEventListener("close", () => {
      const result = dlg.returnValue;
      dlg.returnValue = "";
      const fn = state.pendingDialogAction;
      state.pendingDialogAction = null;
      if (result === "confirm" && typeof fn === "function") fn();
    });
  }

  function askConfirm(title, body, okLabel, onConfirm) {
    $("confirm-title").textContent = title;
    $("confirm-body").textContent = body;
    $("confirm-ok-btn").textContent = okLabel || "Devam Et";
    state.pendingDialogAction = onConfirm;
    $("confirm-dialog").showModal();
  }

  function setupControls() {
    $("btn-power").addEventListener("click", () => { queuePatch({ powerOn: !state.cfg.powerOn }, true); renderConfig(); });
    $("btn-clash").addEventListener("click", () => sendCmd({ cmd: "test_clash" }));
    $("btn-clash-2").addEventListener("click", () => sendCmd({ cmd: "test_clash" }));
    $("btn-overdrive").addEventListener("click", () => sendCmd({ cmd: "overdrive" }));
    $("btn-cal-imu").addEventListener("click", () => sendCmd({ cmd: "calibrate_imu" }));
    $("btn-capture-rest").addEventListener("click", () => sendCmd({ cmd: "capture_rest_stance" }));
    $("btn-beacon-toggle").addEventListener("change", (e) => {
      sendCmd({ cmd: "beacon", active: e.target.checked });
    });
    $("btn-reset-stats").addEventListener("click", () => sendCmd({ cmd: "reset_stats" }));

    document.querySelectorAll("[data-preset]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const key = btn.dataset.preset;
        sendCmd({ cmd: "preset", name: key });
        showToast(`${PRESET_NAMES[key] || key} profili yüklendi.`);
      });
    });

    // 3 Kişisel Slot
    document.querySelectorAll("[data-slot-save]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const idx = Number(btn.dataset.slotSave);
        const name = ($(`slot-name-${idx}`).value || "").trim() || `Özel ${idx + 1}`;
        sendCmd({ cmd: "slot_save", index: idx, name });
      });
    });
    document.querySelectorAll("[data-slot-load]").forEach((btn) => {
      btn.addEventListener("click", () => {
        sendCmd({ cmd: "slot_load", index: Number(btn.dataset.slotLoad) });
      });
    });

    // Sahne Koreografi Şablonları ve Başlat/Durdur
    document.querySelectorAll("[data-choreo-tpl]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const tpl = CHOREO_TEMPLATES[btn.dataset.choreoTpl];
        if (!tpl) return;
        state.choreoSteps = tpl.map((s) => ({ ...s }));
        renderChoreoEditor();
        showToast("Hazır sahne senaryosu yüklendi — Başlat'a dokunabilirsin.");
      });
    });
    $("btn-choreo-start").addEventListener("click", () => {
      sendCmd({
        cmd: "choreo_start",
        loop: $("choreo-loop").checked,
        steps: state.choreoSteps
      });
    });
    $("btn-choreo-stop").addEventListener("click", () => sendCmd({ cmd: "choreo_stop" }));
    $("btn-choreo-stop-top").addEventListener("click", () => sendCmd({ cmd: "choreo_stop" }));

    document.querySelectorAll(".mode-card").forEach((btn) => {
      btn.addEventListener("click", () => { queuePatch({ mode: Number(btn.dataset.mode) }, true); renderConfig(); });
    });

    document.querySelectorAll("[data-res]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const res = Number(btn.dataset.res);
        state.cfg.deadzoneRaw = getProfileDefaultDz(state.cfg.pwmProfile, res);
        queuePatch({ gateResistor: res }, true);
        renderConfig();
        showToast(`Gate direnci ${res === 0 ? "110Ω" : "220Ω"} seçildi — ölü bölge (${state.cfg.deadzoneRaw}) güncellendi.`);
      });
    });

    document.querySelectorAll("[data-prof]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const prof = Number(btn.dataset.prof);
        state.cfg.deadzoneRaw = getProfileDefaultDz(prof, state.cfg.gateResistor);
        queuePatch({ pwmProfile: prof }, true);
        renderConfig();
      });
    });

    document.querySelectorAll("[data-dz-delta]").forEach((btn) => {
      btn.addEventListener("click", () => {
        const delta = Number(btn.dataset.dzDelta);
        const maxD = Number($("cfg-deadzoneRaw").max) || 500;
        const next = Math.max(0, Math.min(maxD, (Number(state.cfg.deadzoneRaw) || 0) + delta));
        queuePatch({ deadzoneRaw: next }, true);
        renderConfig();
      });
    });

    $("btn-dz-default").addEventListener("click", () => {
      const defDz = getProfileDefaultDz(state.cfg.pwmProfile, state.cfg.gateResistor);
      queuePatch({ deadzoneRaw: defDz }, true);
      renderConfig();
      showToast(`Ölü bölge varsayılana sıfırlandı (${defDz}).`);
    });

    $("btn-dz-hold").addEventListener("click", () => {
      const next = !state.telem.dzT;
      sendCmd({ cmd: "deadzone_test", active: next });
    });

    $("btn-ramp-test").addEventListener("click", () => sendCmd({ cmd: "low_end_ramp" }));

    document.querySelectorAll("[data-touch]").forEach((btn) => {
      btn.addEventListener("click", () => { queuePatch({ touchMode: Number(btn.dataset.touch) }, true); renderConfig(); });
    });

    const switchKeys = [
      "fullOffAtZero", "touchLocked", "rageEnabled", "stanceEnabled",
      "imuEnabled", "vibSwitchEnabled", "bleEnabled", "battEcoEnabled", "battShowUi"
    ];
    for (const key of switchKeys) {
      const el = $(`cfg-${key}`);
      if (!el) continue;
      el.addEventListener("change", () => { queuePatch({ [key]: el.checked }, true); renderConfig(); });
    }

    const sliderKeys = [
      "maxBrightnessPct", "emberFloorPct", "heartBpm", "breathPeriodSec",
      "flickerIntensity", "ignitionRampMs", "rageMaxBpm", "rageCoolSec",
      "stanceAngleDeg", "swingThreshold", "swingBoostGain", "clashThreshold",
      "clashPeakPct", "clashDecayMs", "clashCooldownMs", "bleRssiFar",
      "bleRssiNear", "deadzoneRaw", "gammaExponent", "battCalMultiplier", "battCapacityMah", "autoSleepMinutes"
    ];
    for (const key of sliderKeys) {
      const id = `cfg-${key}`;
      const el = $(id);
      if (!el) continue;
      el.addEventListener("pointerdown", () => { state.draggingControl = id; });
      el.addEventListener("pointerup", () => { state.draggingControl = null; });
      el.addEventListener("blur", () => { state.draggingControl = null; });
      el.addEventListener("input", () => { queuePatch({ [key]: Number(el.value) }, false); renderConfig(); });
      el.addEventListener("change", () => { state.draggingControl = null; queuePatch({ [key]: Number(el.value) }, true); renderConfig(); });
    }

    $("btn-save-ble").addEventListener("click", () => {
      const val = $("cfg-bleTarget").value.trim();
      queuePatch({ bleTarget: val }, true);
      showToast(val ? `BLE hedefi kaydedildi: ${val}` : "BLE hedefi temizlendi.");
    });

    $("wifi-form").addEventListener("submit", (e) => {
      e.preventDefault();
      const apSsid = $("cfg-apSsid").value.trim();
      const apPass = $("cfg-apPass").value;
      const staSsid = $("cfg-staSsid").value.trim();
      const staPass = $("cfg-staPass").value;
      if (!apSsid) { showToast("AP ağ adı boş bırakılamaz.", "err"); return; }
      if (apPass.length > 0 && apPass.length < 8) { showToast("AP şifresi boş veya en az 8 karakter olmalı.", "err"); return; }
      queuePatch({ apSsid, apPass, staSsid, staPass }, true);
    });

    $("btn-reboot").addEventListener("click", () => {
      askConfirm("Yeniden Başlatılsın mı?", "Mevcut ayarlar kaydedilir ve ESP32 temiz yeniden başlatılır.", "Yeniden Başlat", () => sendCmd({ cmd: "reboot" }));
    });
    $("btn-factory-reset").addEventListener("click", () => {
      askConfirm("Fabrika Ayarlarına Dönülsün mü?", "Tüm kişisel slotlar, kalibrasyonlar ve Wi-Fi ayarları sıfırlanır.", "Sıfırla", () => sendCmd({ cmd: "restore_defaults" }));
    });
  }

  function setupOtaUploader() {
    const drop = $("ota-dropzone");
    const fileInput = $("ota-file");
    const flashBtn = $("btn-ota-flash");

    function acceptFile(file) {
      if (!file) return;
      if (!file.name.toLowerCase().endsWith(".bin")) {
        showToast("Lütfen .bin uzantılı ESP32 yazılım dosyası seç.", "err");
        return;
      }
      state.selectedOtaFile = file;
      $("ota-file-label").textContent = file.name;
      $("ota-file-meta").textContent = `${(file.size / 1024).toFixed(1)} KB • Yüklemeye hazır`;
      flashBtn.disabled = false;
    }

    drop.addEventListener("click", () => fileInput.click());
    drop.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") { e.preventDefault(); fileInput.click(); } });
    fileInput.addEventListener("change", () => acceptFile(fileInput.files[0]));
    drop.addEventListener("dragover", (e) => { e.preventDefault(); drop.classList.add("dragover"); });
    drop.addEventListener("dragleave", () => drop.classList.remove("dragover"));
    drop.addEventListener("drop", (e) => {
      e.preventDefault();
      drop.classList.remove("dragover");
      if (e.dataTransfer && e.dataTransfer.files.length) acceptFile(e.dataTransfer.files[0]);
    });

    flashBtn.addEventListener("click", () => {
      const file = state.selectedOtaFile;
      if (!file) return;
      const wrap = $("ota-progress-wrap");
      const bar = $("ota-bar");
      const statusTxt = $("ota-status-text");
      const pctTxt = $("ota-pct-text");

      wrap.hidden = false;
      flashBtn.disabled = true;
      bar.style.width = "0%";
      pctTxt.textContent = "0%";
      statusTxt.textContent = "OTA slotuna yazılıyor...";

      const formData = new FormData();
      formData.append("firmware", file, file.name);

      const xhr = new XMLHttpRequest();
      xhr.open("POST", "/update", true);
      xhr.upload.onprogress = (ev) => {
        if (ev.lengthComputable) {
          const pct = Math.min(99, Math.round((ev.loaded / ev.total) * 100));
          bar.style.width = `${pct}%`;
          pctTxt.textContent = `${pct}%`;
        }
      };
      xhr.onload = () => {
        let resp = {};
        try { resp = JSON.parse(xhr.responseText); } catch {}
        if (xhr.status === 200 && resp.ok) {
          bar.style.width = "100%";
          pctTxt.textContent = "100%";
          statusTxt.textContent = resp.message || "Doğrulandı — yeniden başlatılıyor...";
          showToast("Yazılım yüklendi! Doujima1/2 yeniden başlatılıyor...", "info");
          setTimeout(() => location.reload(), 4500);
        } else {
          statusTxt.textContent = `Hata: ${resp.error || xhr.statusText || "Yükleme başarısız"}`;
          showToast(statusTxt.textContent, "err");
          flashBtn.disabled = false;
        }
      };
      xhr.onerror = () => {
        statusTxt.textContent = "Aktarım sırasında ağ hatası oluştu.";
        showToast("OTA kesildi — ESP32 normal moda döndü.", "err");
        flashBtn.disabled = false;
      };
      xhr.send(formData);
    });
  }

  function computeCcgRank(t) {
    const sw = Number(t && t.swC) || 0;
    const cl = Number(t && t.clC) || 0;
    const pkRg = Number(t && t.pkRg) || 0;
    const upMin = Math.floor((Number(t && t.up) || 0) / 60);
    const score = sw * 2 + cl * 10 + pkRg + upMin * 1.5;
    if (score >= 160) return { code: "SS-RATE", title: "ÖZEL SINIF // SS-RATE" };
    if (score >= 85) return { code: "S-RATE", title: "SINIF-1 KOUKAKU USTASI" };
    if (score >= 30) return { code: "A-RATE", title: "CCG SAHA SORUŞTURMACISI" };
    return { code: "CCG-20", title: "DOUJIMA1/2 UYANIŞI" };
  }

  function roundRectPath(ctx, x, y, w, h, r) {
    ctx.beginPath();
    ctx.moveTo(x + r, y);
    ctx.lineTo(x + w - r, y);
    ctx.quadraticCurveTo(x + w, y, x + w, y + r);
    ctx.lineTo(x + w, y + h - r);
    ctx.quadraticCurveTo(x + w, y + h, x + w - r, y + h);
    ctx.lineTo(x + r, y + h);
    ctx.quadraticCurveTo(x, y + h, x, y + h - r);
    ctx.lineTo(x, y + r);
    ctx.quadraticCurveTo(x, y, x + r, y);
    ctx.closePath();
  }

  function drawMissionReportCard() {
    const canvas = $("ccg-report-canvas");
    if (!canvas) return;
    const ctx = canvas.getContext("2d");
    const W = canvas.width;
    const H = canvas.height;
    const t = state.telem || {};
    const rank = computeCcgRank(t);

    const rankBadge = $("report-rank-badge");
    if (rankBadge) rankBadge.textContent = `${rank.code} DOSYA`;

    const missionName = (($("report-mission-name") && $("report-mission-name").value) || "20. BÖLGE // FUAR OPERASYONU").trim().toUpperCase();
    const agentName = (($("report-agent-name") && $("report-agent-name").value) || "K. AMON").trim().toUpperCase();
    const nowStr = new Date().toLocaleString("tr-TR", {
      year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit"
    });

    // 1. Deep Obsidian + Neon Crimson Plasma Backdrop
    const bgGrad = ctx.createLinearGradient(0, 0, W, H);
    bgGrad.addColorStop(0, "#12040B");
    bgGrad.addColorStop(0.48, "#07030A");
    bgGrad.addColorStop(1, "#18050E");
    ctx.fillStyle = bgGrad;
    ctx.fillRect(0, 0, W, H);

    const orb1 = ctx.createRadialGradient(220, 210, 20, 220, 210, 480);
    orb1.addColorStop(0, "rgba(255, 22, 58, 0.42)");
    orb1.addColorStop(0.55, "rgba(185, 6, 30, 0.14)");
    orb1.addColorStop(1, "rgba(0, 0, 0, 0)");
    ctx.fillStyle = orb1;
    ctx.fillRect(0, 0, W, H);

    const orb2 = ctx.createRadialGradient(860, 1080, 20, 860, 1080, 520);
    orb2.addColorStop(0, "rgba(255, 34, 72, 0.34)");
    orb2.addColorStop(0.6, "rgba(27, 94, 68, 0.12)");
    orb2.addColorStop(1, "rgba(0, 0, 0, 0)");
    ctx.fillStyle = orb2;
    ctx.fillRect(0, 0, W, H);

    // Tactical subtle grid
    ctx.strokeStyle = "rgba(255, 76, 108, 0.075)";
    ctx.lineWidth = 1;
    for (let x = 0; x <= W; x += 48) {
      ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, H); ctx.stroke();
    }
    for (let y = 0; y <= H; y += 48) {
      ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(W, y); ctx.stroke();
    }

    // 2. Frosted Glass Main Frame with Neon Rim
    ctx.save();
    roundRectPath(ctx, 42, 42, W - 84, H - 84, 34);
    ctx.fillStyle = "rgba(18, 9, 18, 0.72)";
    ctx.fill();
    ctx.shadowColor = "rgba(255, 24, 62, 0.65)";
    ctx.shadowBlur = 28;
    ctx.strokeStyle = "rgba(255, 66, 98, 0.72)";
    ctx.lineWidth = 3;
    ctx.stroke();
    ctx.restore();

    // Inner specular top line
    ctx.strokeStyle = "rgba(255, 224, 232, 0.20)";
    ctx.lineWidth = 1.5;
    roundRectPath(ctx, 56, 56, W - 112, H - 112, 26);
    ctx.stroke();

    // Corner Neon Brackets
    ctx.strokeStyle = "#FF2A50";
    ctx.lineWidth = 5;
    const br = 44;
    [[74, 74, 1, 1], [W - 74, 74, -1, 1], [74, H - 74, 1, -1], [W - 74, H - 74, -1, -1]].forEach(([cx, cy, dx, dy]) => {
      ctx.beginPath();
      ctx.moveTo(cx + dx * br, cy); ctx.lineTo(cx, cy); ctx.lineTo(cx, cy + dy * br);
      ctx.stroke();
    });

    // 3. Header: Amon Portrait + CCG Title + Stamp
    const avX = 96;
    const avY = 112;
    const avSize = 200;
    ctx.save();
    roundRectPath(ctx, avX, avY, avSize, avSize, 24);
    ctx.clip();
    const avImg = $("avatar-img");
    if (avImg && avImg.complete && avImg.naturalWidth > 0) {
      const s = Math.min(avImg.naturalWidth, avImg.naturalHeight);
      const sx = (avImg.naturalWidth - s) / 2;
      const sy = (avImg.naturalHeight - s) / 2;
      ctx.drawImage(avImg, sx, sy, s, s, avX, avY, avSize, avSize);
    } else {
      ctx.fillStyle = "#1E0B14";
      ctx.fillRect(avX, avY, avSize, avSize);
      ctx.fillStyle = "#FF385C";
      ctx.font = "bold 72px monospace";
      ctx.textAlign = "center";
      ctx.fillText("CCG", avX + avSize / 2, avY + 124);
      ctx.textAlign = "left";
    }
    ctx.restore();

    ctx.save();
    roundRectPath(ctx, avX, avY, avSize, avSize, 24);
    ctx.shadowColor = "rgba(255, 24, 62, 0.85)";
    ctx.shadowBlur = 22;
    ctx.strokeStyle = "#FF385C";
    ctx.lineWidth = 4;
    ctx.stroke();
    ctx.restore();

    // Header text next to portrait
    const tx = 330;
    ctx.fillStyle = "#FF8DA1";
    ctx.font = "bold 24px monospace";
    ctx.fillText("† COMMISSION OF COUNTER GHOUL", tx, 152);

    ctx.save();
    ctx.shadowColor = "rgba(255, 24, 62, 0.88)";
    ctx.shadowBlur = 24;
    ctx.fillStyle = "#FFFFFF";
    ctx.font = "900 72px system-ui, -apple-system, sans-serif";
    ctx.fillText("DOUJIMA1/2", tx, 232);
    ctx.restore();

    ctx.fillStyle = "#E6D4EA";
    ctx.font = "bold 26px monospace";
    ctx.fillText(`SORUŞTURMACI: ${agentName}`, tx, 278);

    ctx.fillStyle = "#5CE0A4";
    ctx.font = "bold 22px monospace";
    ctx.fillText(`QUINQUE TİPİ: KOUKAKU // ${rank.code}`, tx, 314);

    // Mission Banner Strip
    roundRectPath(ctx, 96, 352, W - 192, 86, 18);
    ctx.fillStyle = "rgba(255, 20, 56, 0.16)";
    ctx.fill();
    ctx.strokeStyle = "rgba(255, 72, 104, 0.55)";
    ctx.lineWidth = 2;
    ctx.stroke();

    ctx.fillStyle = "#FF94A8";
    ctx.font = "bold 20px monospace";
    ctx.fillText("OPERASYON DOSYASI", 124, 384);
    ctx.fillStyle = "#FFFFFF";
    ctx.font = "800 30px system-ui, -apple-system, sans-serif";
    ctx.fillText(missionName.slice(0, 34), 124, 422);

    // 4. Stylized Glowing Doujima1/2 Quinque Core Bar
    const rigY = 480;
    ctx.save();
    const coreGlow = ctx.createRadialGradient(340, rigY + 52, 10, 340, rigY + 52, 260);
    coreGlow.addColorStop(0, "rgba(255, 24, 62, 0.65)");
    coreGlow.addColorStop(1, "rgba(255, 24, 62, 0)");
    ctx.fillStyle = coreGlow;
    ctx.fillRect(96, rigY - 30, W - 192, 165);

    // Core cylinder
    roundRectPath(ctx, 130, rigY + 14, 380, 76, 22);
    const coreGrad = ctx.createLinearGradient(130, rigY + 14, 510, rigY + 90);
    coreGrad.addColorStop(0, "#7C0414");
    coreGrad.addColorStop(0.5, "#FF1E42");
    coreGrad.addColorStop(1, "#9E051A");
    ctx.fillStyle = coreGrad;
    ctx.shadowColor = "#FF1E42";
    ctx.shadowBlur = 32;
    ctx.fill();
    ctx.strokeStyle = "#FFB4C2";
    ctx.lineWidth = 3;
    ctx.stroke();
    ctx.restore();

    // Quinque shaft with red/silver tactical wrap
    ctx.fillStyle = "#DCE2EC";
    ctx.fillRect(512, rigY + 42, 430, 20);
    ctx.fillStyle = "#E50914";
    for (let sx = 540; sx < 915; sx += 58) {
      ctx.beginPath();
      ctx.moveTo(sx, rigY + 42);
      ctx.lineTo(sx + 24, rigY + 42);
      ctx.lineTo(sx + 10, rigY + 62);
      ctx.lineTo(sx - 14, rigY + 62);
      ctx.closePath();
      ctx.fill();
    }

    // 5. Six Glassy Telemetry Stat Cards (2 columns × 3 rows)
    const upStr = formatUptime(Number(t.up) || 0);
    const swC = Number(t.swC) || 0;
    const clC = Number(t.clC) || 0;
    const pkRg = Number(t.pkRg) || 0;
    const pkW = (Number(t.pkW) || Number(t.pwrW) || 0).toFixed(2);
    const freq = Number(t.freq) || 3600;
    const modeIdx = Number(state.cfg.mode) || 0;
    const modeName = MODE_NAMES[modeIdx] || "KALP ATIŞI";

    const metrics = [
      { k: "OPERASYON SÜRESİ", v: upStr, sub: "AKTİF GÖREV KAYDI", accent: "#FF385C" },
      { k: "SAHA RÜTBESİ", v: rank.code, sub: rank.title, accent: "#5CE0A4" },
      { k: "TOPLAM SAVURMA", v: String(swC), sub: "MPU6050 HAREKET SENSÖRÜ", accent: "#FF385C" },
      { k: "TOPLAM ÇARPIŞMA", v: String(clC), sub: "KOUKAKU DARBE FLAŞI", accent: "#FF6B84" },
      { k: "ZİRVE RC ÖFKESİ", v: `%${pkRg}`, sub: "MAKSİMUM ISINMA SEZONU", accent: "#FFB020" },
      { k: "ZİRVE GÜÇ / PWM", v: `${pkW} W`, sub: `${freq} Hz • ${t.bits || 14}-BİT LEDC`, accent: "#5CE0A4" }
    ];

    const startY = 612;
    const cardW = 428;
    const cardH = 166;
    const gapX = 32;
    const gapY = 26;

    metrics.forEach((m, idx) => {
      const col = idx % 2;
      const row = Math.floor(idx / 2);
      const x = 96 + col * (cardW + gapX);
      const y = startY + row * (cardH + gapY);

      ctx.save();
      roundRectPath(ctx, x, y, cardW, cardH, 22);
      ctx.fillStyle = "rgba(28, 12, 24, 0.78)";
      ctx.fill();
      ctx.strokeStyle = "rgba(255, 86, 114, 0.38)";
      ctx.lineWidth = 2;
      ctx.stroke();

      // Left neon bar
      roundRectPath(ctx, x, y + 18, 7, cardH - 36, 4);
      ctx.fillStyle = m.accent;
      ctx.shadowColor = m.accent;
      ctx.shadowBlur = 14;
      ctx.fill();
      ctx.restore();

      ctx.fillStyle = "#C9B4CE";
      ctx.font = "bold 20px monospace";
      ctx.fillText(m.k, x + 28, y + 46);

      ctx.fillStyle = "#FFFFFF";
      ctx.font = "900 52px ui-monospace, monospace";
      ctx.fillText(m.v, x + 28, y + 108);

      ctx.fillStyle = "#FF94A8";
      ctx.font = "600 18px monospace";
      ctx.fillText(m.sub.slice(0, 26), x + 28, y + 144);
    });

    // 6. Angled Official "CCG ONAYLI" Rubber Stamp (Top-Right Tactical Corner — Zero Overlap)
    ctx.save();
    ctx.translate(W - 208, 178);
    ctx.rotate(-0.14);
    roundRectPath(ctx, -112, -38, 224, 76, 12);
    ctx.fillStyle = "rgba(229, 9, 20, 0.16)";
    ctx.fill();
    ctx.strokeStyle = "rgba(255, 42, 78, 0.92)";
    ctx.lineWidth = 4;
    ctx.stroke();
    ctx.fillStyle = "#FF4D6D";
    ctx.font = "900 25px monospace";
    ctx.textAlign = "center";
    ctx.fillText("CCG ONAYLI", 0, -2);
    ctx.font = "bold 16px monospace";
    ctx.fillStyle = "#FFC2CE";
    ctx.fillText("DOUJIMA1/2", 0, 23);
    ctx.restore();

    // 7. Bottom Dossier Footer
    const batStr = t.batDet ? `4S PİL %${t.batP} (${Number(t.batV || 0).toFixed(2)}V)` : "4S PİL: USB / ADAPTÖR";
    ctx.strokeStyle = "rgba(255, 86, 114, 0.30)";
    ctx.lineWidth = 2;
    ctx.beginPath();
    ctx.moveTo(96, H - 156);
    ctx.lineTo(W - 96, H - 156);
    ctx.stroke();

    ctx.fillStyle = "#E8D8EC";
    ctx.font = "bold 22px monospace";
    ctx.fillText(`AKTİF MOD: ${modeName.toUpperCase()}`, 96, H - 114);
    ctx.fillStyle = "#C7B2CC";
    ctx.font = "600 20px monospace";
    ctx.fillText(`${batStr}  •  ${nowStr}`, 96, H - 78);

    ctx.textAlign = "right";
    ctx.fillStyle = "#FF6B84";
    ctx.font = "bold 20px monospace";
    ctx.fillText("DOUJIMA1/2 HUD v2.2", W - 96, H - 78);
    ctx.textAlign = "left";
  }

  function exportMissionReport(mode) {
    drawMissionReportCard();
    const canvas = $("ccg-report-canvas");
    if (!canvas) return;
    const stamp = new Date().toISOString().replace(/[-:T]/g, "").slice(0, 14);
    const filename = `CCG_Doujima1_2_Rapor_${stamp}.png`;
    const dataUrl = canvas.toDataURL("image/png");

    if (window.DoujimaAndroid) {
      try {
        if (mode === "share" && typeof window.DoujimaAndroid.shareReportPng === "function") {
          window.DoujimaAndroid.shareReportPng(dataUrl, filename);
          return;
        }
        if (typeof window.DoujimaAndroid.saveReportPng === "function") {
          window.DoujimaAndroid.saveReportPng(dataUrl, filename);
          return;
        }
      } catch (e) {
        showToast("Android galeri aktarımı başarısız, tarayıcı indirmesi deneniyor.", "warn");
      }
    }

    if (mode === "share" && navigator.share && canvas.toBlob) {
      canvas.toBlob((blob) => {
        if (!blob) return;
        const f = new File([blob], filename, { type: "image/png" });
        navigator.share({ title: "CCG Doujima1/2 Görev Raporu", files: [f] }).catch(() => {});
      }, "image/png");
      return;
    }

    const a = document.createElement("a");
    a.href = dataUrl;
    a.download = filename;
    document.body.appendChild(a);
    a.click();
    a.remove();
    showToast("CCG Görev Raporu PNG olarak indirildi!", "info");
  }

  function setupMissionReportControls() {
    const inpMission = $("report-mission-name");
    const inpAgent = $("report-agent-name");
    if (inpMission) inpMission.addEventListener("input", drawMissionReportCard);
    if (inpAgent) inpAgent.addEventListener("input", drawMissionReportCard);
    if ($("btn-report-refresh")) {
      $("btn-report-refresh").addEventListener("click", () => {
        drawMissionReportCard();
        showToast("Görev raporu canlı telemetriyle güncellendi.", "info");
      });
    }
    if ($("btn-report-save")) {
      $("btn-report-save").addEventListener("click", () => exportMissionReport("save"));
    }
    if ($("btn-report-share")) {
      $("btn-report-share").addEventListener("click", () => exportMissionReport("share"));
    }
  }

  document.addEventListener("DOMContentLoaded", () => {
    initOfflineAssets();
    setupTabs();
    setupDialog();
    renderChoreoEditor();
    setupControls();
    setupMissionReportControls();
    setupOtaUploader();
    renderConfig();
    connectWebSocket();
    setTimeout(drawMissionReportCard, 900);
  });
})();

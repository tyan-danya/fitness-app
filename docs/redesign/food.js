// Local, synthetic nutrition diary. The prototype never requests microphone access.
(function (U) {
  "use strict";
  const TODAY = "2026-12-07";
  const TYPES = ["Завтрак", "Обед", "Ужин", "Перекус"];
  const TYPE_ICONS = ["sunrise", "sun", "moon", "apple"];
  const SAMPLE = "На обед курица с гречкой, овощной салат и чай.";
  const DEMO_MP3 =
    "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qqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xPQYqVHIAHsGcKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqkxBTUUzLjEwMKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq//M4xKAAAANIAAAAAKqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq";
  const metricNames = {
    kcal: "Энергия, ккал",
    protein: "Белки, г",
    fat: "Жиры, г",
    carbs: "Углеводы, г",
  };
  const keys = Object.keys(metricNames);
  const css = `<style>
  .fd-food{display:grid;gap:15px}.fd-food h3,.fd-food p{margin:0}.fd-food button{cursor:pointer}
  .fd-datenav,.fd-file,.fd-play,.fd-livehead,.fd-audiotools{display:flex;align-items:center;gap:9px}
  .fd-datenav{justify-content:space-between}.fd-datenav button{background:transparent;color:inherit;border:1px solid #59665255;border-radius:12px;min-height:40px;padding:6px 12px;font:inherit}.fd-datebtn{border:0!important;font-weight:650!important;display:flex;align-items:center;gap:7px}
  .fd-calbar{height:7px;background:#69715e25;border-radius:10px;overflow:hidden}.fd-calbar i{height:100%;display:block;background:var(--green,#386c4e);border-radius:inherit}
  .fd-food small,.fd-note{font-size:.8rem;line-height:1.45}.fd-large{font-size:clamp(1.8rem,6vw,2.7rem);line-height:1.03;letter-spacing:-.05em;font-weight:650}
  .fd-voice{background:#192c2a;color:#f1fbef;border-radius:20px;padding:17px;display:grid;gap:12px}.fd-voice .fd-note{color:#c1d2c9}.fd-livehead{justify-content:space-between;font-weight:650}.fd-time{font-variant-numeric:tabular-nums;font-size:1.1rem}.fd-waves{display:flex;align-items:center;justify-content:space-between;gap:2px;height:50px;overflow:hidden}
  .fd-waves i{display:block;width:4px;max-width:4px;flex:1 1 2px;min-width:1px;border-radius:4px;background:#b4f58d}.fd-waves.live i{animation:fd-bounce .67s ease-in-out infinite alternate;transform-origin:center}
  @keyframes fd-bounce{from{transform:scaleY(.28)}to{transform:scaleY(1)}}.fd-dot{display:inline-block;width:9px;height:9px;border-radius:50%;background:#ffa18d;margin-right:8px}
  .fd-voice .fd-recordstop{width:100%;background:#f6b0a1;color:#311b15;border:0;border-radius:12px;padding:12px 8px;font:inherit;font-weight:650;display:flex;align-items:center;justify-content:center;gap:8px}
  .fd-play{background:transparent;color:inherit;border:1px solid #c6d8cd77;border-radius:12px;font:inherit;font-weight:600;padding:10px 12px;justify-content:center}
  .fd-audiotools{align-items:stretch;flex-wrap:wrap}.fd-audiotools>*{flex:1 1 auto;min-width:0}.fd-voice small{color:#c1d2c9}.fd-busybar{height:5px;background:#a1bcaf38;border-radius:8px;overflow:hidden}.fd-busybar i{display:block;width:37%;height:100%;background:#b4f58d;animation:fd-scan 1.5s linear infinite}
  @keyframes fd-scan{from{transform:translateX(-100%)}to{transform:translateX(280%)}}.fd-steps{display:flex;align-items:center;gap:6px;flex-wrap:wrap;font-size:.8rem}.fd-step{font-weight:650;color:#b4f58d}
  .fd-food label{display:grid;gap:6px;font-size:.88rem;font-weight:620}.fd-food input,.fd-food textarea,.fd-food select,.fd-datefield{width:100%;min-width:0;box-sizing:border-box;border:1px solid #77817066;background:var(--paper,#fff);color:var(--ink,#18291e);border-radius:12px;font:inherit;padding:10px 11px}.fd-food textarea{resize:vertical;line-height:1.4;min-height:75px}
  .fd-file{justify-content:space-between}.fd-photo-preview{width:100%;max-height:220px;object-fit:contain;border-radius:14px;background:#77817018}
  .fd-status{border-left:3px solid #6e9b4c;padding:3px 0 3px 10px;font-size:.9rem}.fd-status p{margin-top:3px}
  .fd-bad{border-left-color:#dd8169}.fd-subbtn{border:0;color:inherit;background:transparent;padding:9px 4px;font:inherit;font-size:.87rem;text-decoration:underline;text-underline-offset:3px}
  .fd-entry{display:grid;grid-template-columns:38px 1fr auto;align-items:center;gap:10px;padding:13px 0;border:0;border-bottom:1px solid #7b87632a;background:none;color:inherit;text-align:left;font:inherit;width:100%}
  .fd-entry:last-child{border-bottom:0}.fd-entry strong{display:block;font-size:.99rem;line-height:1.35}.fd-entry small{display:block;margin-top:2px}.fd-entry-icon{display:grid;place-items:center;width:36px;height:36px;border-radius:12px;background:#8aaf761b}.fd-types{display:flex;gap:5px;flex-wrap:wrap}.fd-types button{padding:7px 9px}
  .fd-macrogrid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:10px}.fd-macroline{display:flex;flex-wrap:wrap;gap:10px}.fd-macroline span{white-space:nowrap;font-size:.82rem}
  @media(prefers-reduced-motion:reduce){.fd-waves.live i,.fd-busybar i{animation:none}}
  </style>`;
  const e = (s) => U.esc(String(s == null ? "" : s));
  const icon = (s) => U.icon(s);
  const btn = (...args) => U.btn(...args);
  const view = (html) => css + '<div class="fd-food">' + html + "</div>";
  const button = (label, action, value, cls, aria = "") =>
    `<button type="button" class="${cls}" data-action="${e(action)}" data-value="${e(value)}" ${aria}>${label}</button>`;
  function chip(label, action, value, selected) {
    return button(
      e(label),
      action,
      value,
      "chip" + (selected ? " selected" : ""),
      'aria-pressed="' + !!selected + '"',
    );
  }
  const dayAt = (d) => new Date(d + "T12:00:00Z");
  function dateStep(d, n) {
    const date = dayAt(d);
    date.setUTCDate(date.getUTCDate() + n);
    return date.toISOString().slice(0, 10);
  }
  function dateName(d) {
    return dayAt(d).toLocaleDateString("ru-RU", {
      day: "numeric",
      month: "long",
      timeZone: "UTC",
    });
  }
  function timecode(ms) {
    const s = Math.max(0, Math.floor(ms / 1000));
    return (
      String(Math.floor(s / 60)).padStart(2, "0") +
      ":" +
      String(s % 60).padStart(2, "0")
    );
  }
  function owner() {
    return String(U.state.profile || "Я");
  }
  function book() {
    const books =
      U.state.fdNutrition || (U.state.fdNutrition = Object.create(null));
    if (!books[owner()]) {
      const meals =
        owner() === "Я"
          ? [
              {
                id: "demo-oats",
                day: TODAY,
                type: "Завтрак",
                time: "08:15",
                text: "Овсянка с бананом",
                kcal: 370,
                protein: 12,
                fat: 10,
                carbs: 58,
              },
              {
                id: "demo-chicken",
                day: TODAY,
                type: "Обед",
                time: "13:10",
                text: "Курица с гречкой",
                kcal: null,
              },
              {
                id: "demo-toast",
                day: "2026-12-06",
                type: "Завтрак",
                time: "09:05",
                text: "Омлет и тост",
                kcal: 320,
                protein: 18,
                fat: 19,
                carbs: 21,
              },
            ]
          : [];
      books[owner()] = {
        day: TODAY,
        meals,
        drafts: {},
        key: "",
        goals: { kcal: 2200, protein: 130, fat: 70, carbs: 260 },
        pendingEstimate: null,
      };
    }
    return books[owner()];
  }
  U.foodEntries = (date) =>
    book()
      .meals.filter((m) => m.day === date)
      .slice()
      .sort((a, b) => a.time.localeCompare(b.time));
  let nextId = 0;
  let recorder = null,
    recTick = 0,
    playback = null,
    transcription = null;
  let handlersInstalled = false;
  function bind() {
    if (handlersInstalled || !U.root) return;
    handlersInstalled = true;
    U.root.addEventListener("input", (event) => {
      const el = event.target,
        field = el.getAttribute && el.getAttribute("data-fd-field");
      if (field && U.current() === "meal") {
        const d = draft();
        d[field] = el.value;
        d.dirty = true;
        if (field === "text") d.error = "";
      }
    });
    U.root.addEventListener("change", (event) => {
      const el = event.target;
      if (
        !el.hasAttribute ||
        !el.hasAttribute("data-fd-photo") ||
        U.current() !== "meal"
      )
        return;
      const file = el.files && el.files[0];
      if (!file) return;
      if (
        !["image/jpeg", "image/png", "image/webp"].includes(file.type) ||
        file.size > 5 * 1024 * 1024
      ) {
        U.notify("Выберите JPG, PNG или WebP до 5 МБ");
        return;
      }
      const d = draft(),
        person = owner(),
        reader = new FileReader();
      reader.onload = () => {
        d.photo = String(reader.result);
        d.dirty = true;
        if (stillHere(d, person)) {
          U.closeSheet();
          U.paint();
        }
      };
      reader.onerror = () => U.notify("Не удалось открыть фото");
      reader.readAsDataURL(file);
    });
  }
  function blank(day, saved) {
    const original = saved || {};
    const d = {
      id: original.id || "",
      day,
      time: original.time || "18:30",
      type: original.type || "Ужин",
      text: original.text || "",
      hasAudio: !!original.audio,
      length: original.length || 0,
      photo: original.photo || "",
      method: "offline",
      phase: "ready",
      transcript: "",
      error: "",
      dirty: false,
      manual: original.kcal != null,
      basis: "portion",
      serving: "",
      ...Object.fromEntries(keys.map((k) => [k, original[k] ?? ""])),
    };
    return d;
  }
  function draft() {
    bind();
    const b = book();
    if (!b.key) b.key = "new-" + b.day;
    if (!b.drafts[b.key])
      b.drafts[b.key] = blank(
        b.day,
        b.meals.find((m) => m.id === b.key),
      );
    return b.drafts[b.key];
  }
  function stillHere(d, person) {
    return (
      owner() === person &&
      U.current() === "meal" &&
      book().drafts[book().key] === d
    );
  }
  function activeDraft(d) {
    return stillHere(d, owner());
  }
  function afford(text, action, value, iconName) {
    return btn(text, action, value, "secondary", iconName);
  }
  function finishRecording() {
    if (!recorder) return;
    const { d, start } = recorder;
    d.length = Math.max(1000, Date.now() - start);
    d.hasAudio = true;
    d.dirty = true;
    d.phase = "ready";
    clearInterval(recTick);
    recTick = 0;
    recorder = null;
  }
  function stopListen(refresh = false) {
    if (!playback) return;
    const current = playback;
    playback = null;
    current.audio.onended = null;
    current.audio.onerror = null;
    current.audio.pause();
    clearInterval(current.tick);
    if (refresh && stillHere(current.d, current.person))
      refreshVoice(current.d);
  }
  function cancelTranscription() {
    if (!transcription) return;
    clearTimeout(transcription.stage);
    clearTimeout(transcription.end);
    if (transcription.d.phase === "busy") transcription.d.phase = "ready";
    transcription = null;
  }
  function keepDetachedSafe() {
    if (recorder && !stillHere(recorder.d, recorder.person)) finishRecording();
    if (playback && !stillHere(playback.d, playback.person)) stopListen(false);
  }
  const heights = [
    16, 24, 38, 22, 47, 31, 11, 26, 35, 20, 30, 46, 25, 12, 23, 37, 47, 30, 19,
    29, 14, 36, 44, 23, 12, 34, 42, 27, 16, 30, 13, 21, 35, 17, 28, 12, 19, 8,
    17, 11,
  ];
  function wave(live) {
    return `<div class="fd-waves ${live ? "live" : ""}" aria-hidden="true">${heights.map((h, i) => '<i style="height:' + h + "px;animation-delay:-" + ((i * 17) % 53) / 100 + 's"></i>').join("")}</div>`;
  }
  function refreshVoice(d) {
    if (!activeDraft(d)) return;
    const slot = U.root.querySelector("[data-fd-voice]");
    if (slot) slot.innerHTML = voicePanel(d);
  }
  function voicePanel(d) {
    if (d.phase === "recording")
      return `<div class="fd-voice">
      <div class="fd-livehead"><span><i class="fd-dot"></i>Идёт запись</span><span data-fd-seconds class="fd-time">${timecode(recorder ? Date.now() - recorder.start : 0)}</span></div>
      ${wave(true)}${button(icon("square") + "Остановить запись", "food-stop", "", "fd-recordstop")}
      <small>Демозапись · микрофон телефона выключен</small></div>`;
    if (!d.hasAudio)
      return `<div class="fd-voice"><div class="fd-livehead"><span>Голосовая заметка</span>${icon("audio-lines")}</div>
      ${button(icon("mic") + "Записать голосом", "food-record", "", "fd-play")}<small>Деморежим · воспроизводится пример голоса</small></div>`;
    if (d.phase === "busy")
      return `<div class="fd-voice" role="status" aria-live="polite"><div class="fd-livehead">${d.method === "online" ? "Онлайн-расшифровка" : "Расшифровка на устройстве"} ${icon("audio-lines")}</div>
      <div class="fd-busybar" role="progressbar" aria-label="Идёт расшифровка"><i></i></div>
      <p class="fd-note" data-fd-stage>${e(d.stage)}</p>${button("Отменить расшифровку", "food-cancel-transcript", "", "fd-play")}<small>Голос сохранится в черновике</small></div>`;
    const playing = playback && playback.d === d;
    const player = `<div class="fd-voice"><div class="fd-livehead"><span>Голос прикреплён</span><span class="fd-time">${timecode(d.length)}</span></div>
      ${playing ? wave(true) : ""}${button(icon(playing ? "pause" : "play") + (playing ? "Остановить пример" : "Послушать пример"), "food-play", "", "fd-play")}
      <small data-fd-playing>${playing ? "Воспроизводится демоголос" : "Демозвук · обед в столовой"}</small></div>`;
    let result = "";
    if (d.phase === "error")
      result = `<div class="fd-status fd-bad" role="alert"><strong>Расшифровка прервана</strong><p>${e(d.error)}</p></div>`;
    if (d.transcript)
      result = `<div class="fd-status" role="status"><strong>Расшифровка готова</strong><p>«${e(d.transcript)}»</p>${button("Добавить в описание", "food-use-transcript", "", "fd-subbtn")}</div>`;
    if (d.phase === "used")
      result =
        '<div class="fd-status">Текст добавлен в описание. Его можно исправить.</div>';
    return `<div class="stack">${player}${result}<div class="fd-audiotools">${afford(d.phase === "error" ? "Попробовать ещё" : "Расшифровать", "food-transcribe", "", "audio-lines")}${button(d.method === "online" ? "Способ · онлайн" : "Способ · офлайн", "food-method", "", "fd-subbtn")}</div>
      ${button("Удалить аудио", "food-remove-audio", "", "fd-subbtn")}</div>`;
  }
  function dateHeader(d) {
    const title = (d === TODAY ? "Сегодня, " : "") + dateName(d);
    return `<div class="fd-datenav">${button("‹", "food-step", "-1", "", 'aria-label="Предыдущий день"')}
      ${button(icon("calendar-days") + e(title), "food-date", "", "fd-datebtn")}
      ${button("›", "food-step", "1", "", 'aria-label="Следующий день"')}</div>`;
  }
  function mealRow(m) {
    const title = m.text || (m.audio ? "Голосовая заметка" : "Фото еды");
    return button(
      `<span class="fd-entry-icon">${icon(TYPE_ICONS[TYPES.indexOf(m.type)] || "utensils")}</span>
      <span><small class="muted">${e(m.time)} · ${e(m.type)}</small><strong>${e(title)}</strong>
      <small class="muted">${m.kcal != null ? e(m.kcal) + " ккал" : "Без оценки"}${m.audio ? " · голос" : ""}${m.photo ? " · фото" : ""}</small></span>${icon("chevron-right")}`,
      "food-edit",
      m.id,
      "fd-entry",
    );
  }
  U.views.food = () => {
    bind();
    keepDetachedSafe();
    const b = book(),
      rows = U.foodEntries(b.day),
      calories = rows.reduce((n, r) => n + (Number(r.kcal) || 0), 0);
    const measured = rows.filter((r) => r.kcal != null).length;
    const unfinished = Object.values(b.drafts).filter(
      (d) => d.dirty && d.day === b.day,
    );
    return view(
      U.heading("Дневник", "Питание") +
        dateHeader(b.day) +
        `<section class="panel stack"><div class="between row"><strong>Энергия за день</strong>${icon("flame")}</div>
      <div><span class="fd-large">${calories.toLocaleString("ru-RU")}</span> <span class="muted">/ ${b.goals.kcal.toLocaleString("ru-RU")} ккал</span></div>
      <div class="fd-calbar"><i style="width:${Math.min(100, (100 * calories) / b.goals.kcal)}%"></i></div>
      <small class="muted">${measured === rows.length ? (rows.length ? "По всем записям дня" : "Пока нет записей") : "Учтено записей: " + measured + " из " + rows.length}</small></section>` +
        btn("Записать приём пищи", "food-new", "text", "primary", "plus") +
        `<div class="grid2">${afford("Голосом", "food-new", "voice", "mic")}${afford("С фото", "food-new", "photo", "camera")}</div>` +
        unfinished
          .map((d) =>
            button(
              icon("file-pen-line") + " Вернуться к черновику · " + e(d.type),
              "food-resume",
              d.id || "new-" + d.day,
              "secondary",
            ),
          )
          .join("") +
        `<section class="panel"><h3>Приёмы пищи</h3>${rows.length ? rows.map(mealRow).join("") : '<p class="muted">Пока пусто. Первый приём пищи появится здесь.</p>'}</section>` +
        U.link(
          "Цели питания",
          "nutrition-goals",
          "target",
          "Энергия и КБЖУ на день",
        ) +
        U.link(
          "Оценка записей",
          "nutrition-estimate",
          "notebook-pen",
          "Посмотреть и применить результат",
        ),
    );
  };
  function manualBox(d) {
    if (!d.manual) return "";
    return `<section class="panel stack"><div class="fd-types">${chip("За порцию", "food-basis", "portion", d.basis === "portion")}${chip("На 100 г", "food-basis", "100", d.basis === "100")}</div>
      <label>Вес порции, г<input type="number" min="0.1" step="0.1" data-fd-field="serving" value="${e(d.serving)}" placeholder="${d.basis === "100" ? "Введите вес для пересчёта" : "По желанию"}"></label>
      <div class="fd-macrogrid">${keys.map((k) => `<label>${metricNames[k]}<input type="number" min="0" step="0.1" data-fd-field="${k}" value="${e(d[k])}" placeholder="—"></label>`).join("")}</div></section>`;
  }
  function photoBox(d) {
    const real = d.photo && d.photo !== "sample";
    return d.photo
      ? `<div class="panel stack"><div class="fd-file"><strong>${icon("image")} ${real ? "Фото блюда" : "Демофото прикреплено"}</strong>
      ${button("Удалить", "food-del-photo", "", "fd-subbtn")}</div>${real ? '<img class="fd-photo-preview" alt="Выбранное фото блюда" src="' + e(d.photo) + '">' : '<small class="muted">Образец вложения · обед в столовой</small>'}</div>`
      : afford("Добавить фото", "food-photo", "", "camera");
  }
  U.views.meal = () => {
    bind();
    const d = draft();
    keepDetachedSafe();
    return view(
      U.heading(
        dateName(d.day),
        d.id ? "Изменить приём пищи" : "Записать еду",
      ) +
        `<div class="fd-types">${TYPES.map((t) => chip(t, "food-type", t, t === d.type)).join("")}</div>
      <div data-fd-voice>${voicePanel(d)}</div><label>Что съели?<textarea data-fd-field="text" placeholder="Расскажите своими словами">${e(d.text)}</textarea></label>
      ${photoBox(d)}<div class="fd-file"><span class="muted minor">Вес и КБЖУ по желанию</span>${button(d.manual ? "Свернуть" : "Указать", "food-manual", "", "fd-subbtn")}</div>
      ${manualBox(d)}<button class="primary" type="button" data-action="food-save">${icon("check")} Сохранить приём пищи</button>
      ${d.id ? button("Удалить запись", "food-delete", "", "fd-subbtn") : ""}`,
    );
  };
  U.views["nutrition-goals"] = () => {
    bind();
    const g = book().goals;
    return view(
      U.heading("Питание", "Цели на день") +
        `<div class="panel stack"><div class="fd-macrogrid">${keys.map((k) => `<label>${metricNames[k]}<input data-fd-goal="${k}" type="number" min="1" step="1" value="${g[k]}"></label>`).join("")}</div></div>` +
        btn("Сохранить цели", "food-goals-save", "", "primary", "check"),
    );
  };
  U.views["nutrition-estimate"] = () => {
    bind();
    const b = book(),
      est =
        b.pendingEstimate && b.pendingEstimate.day === b.day
          ? b.pendingEstimate
          : null;
    const rows = U.foodEntries(b.day).filter((r) => r.kcal == null);
    return view(
      U.heading("Питание · " + dateName(b.day), "Оценка записей") +
        `<div class="panel stack"><strong>${est ? "Деморазбор готов" : "Записи без оценки"}</strong>
      ${est ? est.items.map((it) => `<div class="fd-status"><strong>${e(it.text)}</strong><p>Пример оценки · ≈ ${it.kcal} ккал</p>${b.meals.some((r) => r.id === it.id && (r.rev || 0) === it.rev && r.kcal == null) ? "" : "<small>Запись изменилась или удалена · будет пропущена</small>"}</div>`).join("") : rows.length ? rows.map(mealRow).join("") : '<p class="muted">Все записи этого дня уже оценены.</p>'}
      ${est ? btn("Применить оценку", "food-apply-estimate", "", "primary", "check") : rows.length ? afford("Посмотреть пример разбора", "food-estimate", "", "notebook-pen") : ""}
      <small class="muted">Демонстрационные значения. В приложении здесь появится ответ после разбора дневника.</small></div>`,
    );
  };
  const a = U.actions;
  a["food-open-day"] = (value) => {
    if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return;
    book().day = value;
    if (U.current() === "food") U.paint();
    else U.go("food");
  };
  a["food-step"] = (value) => {
    book().day = dateStep(book().day, Number(value) < 0 ? -1 : 1);
    U.paint();
  };
  a["food-date"] = () =>
    U.sheet(
      "Выбрать день",
      `<label>Дата<input type="date" class="fd-datefield" data-fd-date value="${book().day}"></label><div class="stack">${btn("Открыть день", "food-date-apply")}${afford("Сегодня", "food-today", "", "calendar-days")}</div>`,
    );
  a["food-date-apply"] = () => {
    const v = U.root.querySelector("[data-fd-date]")?.value;
    if (!v) return;
    U.closeSheet();
    a["food-open-day"](v);
  };
  a["food-today"] = () => {
    U.closeSheet();
    a["food-open-day"](TODAY);
  };
  a["food-new"] = (mode) => {
    const b = book();
    b.key = "new-" + b.day;
    U.go("meal");
    if (mode === "voice" && !draft().hasAudio && draft().phase !== "recording")
      a["food-record"]();
    if (mode === "photo") a["food-photo"]();
  };
  a["food-edit"] = (id) => {
    const b = book(),
      meal = b.meals.find((r) => r.id === String(id));
    if (!meal) return;
    b.day = meal.day;
    b.key = meal.id;
    U.go("meal");
  };
  a["food-resume"] = (key) => {
    if (!book().drafts[key]) return;
    book().key = key;
    U.go("meal");
  };
  a["food-type"] = (v) => {
    if (TYPES.includes(v)) {
      draft().type = v;
      draft().dirty = true;
      U.paint();
    }
  };
  a["food-manual"] = () => {
    const d = draft();
    d.manual = !d.manual;
    U.paint();
  };
  a["food-basis"] = (v) => {
    draft().basis = v === "100" ? "100" : "portion";
    draft().dirty = true;
    U.paint();
  };
  a["food-record"] = () => {
    const d = draft();
    if (recorder) finishRecording();
    stopListen();
    cancelTranscription();
    d.phase = "recording";
    d.error = "";
    d.transcript = "";
    d.dirty = true;
    recorder = { d, person: owner(), start: Date.now() };
    recTick = setInterval(() => {
      keepDetachedSafe();
      if (!recorder) return;
      const time = U.root.querySelector("[data-fd-seconds]");
      if (time) time.textContent = timecode(Date.now() - recorder.start);
    }, 200);
    refreshVoice(d);
  };
  a["food-stop"] = () => {
    const d = draft();
    finishRecording();
    refreshVoice(d);
  };
  a["food-play"] = () => {
    const d = draft();
    if (playback) {
      stopListen(true);
      return;
    }
    const audio = new Audio("data:audio/mpeg;base64," + DEMO_MP3);
    const person = owner();
    playback = {
      d,
      person,
      audio,
      tick: setInterval(() => {
        keepDetachedSafe();
        if (!playback) return;
        const node = U.root.querySelector("[data-fd-playing]");
        if (node)
          node.textContent =
            "Воспроизведение · " + timecode(audio.currentTime * 1000);
      }, 220),
    };
    audio.onended = () => stopListen(true);
    audio.onerror = () => {
      stopListen(true);
      U.notify("Не удалось воспроизвести демоголос");
    };
    refreshVoice(d);
    audio.play().catch(() => {
      if (playback && playback.audio === audio) {
        stopListen(true);
        U.notify("Воспроизведение недоступно в этом просмотре");
      }
    });
  };
  a["food-remove-audio"] = () =>
    U.sheet(
      "Удалить голос из черновика?",
      `<div class="stack">${btn("Удалить аудио", "food-drop-audio", "", "danger")}${afford("Оставить", "food-close", "", "undo-2")}</div>`,
    );
  a["food-drop-audio"] = () => {
    const d = draft();
    stopListen();
    cancelTranscription();
    d.hasAudio = false;
    d.length = 0;
    d.phase = "ready";
    d.transcript = "";
    d.dirty = true;
    U.closeSheet();
    U.paint();
  };
  a["food-method"] = () =>
    U.sheet(
      "Способ расшифровки",
      `<div class="stack">${afford("Офлайн · на устройстве", "food-set-method", "offline", "smartphone")}${afford("Онлайн · на сервере", "food-set-method", "online", "cloud")}<small class="muted">В макете оба способа работают с демоголосом.</small></div>`,
    );
  a["food-set-method"] = (v) => {
    const d = draft();
    d.method = v === "online" ? "online" : "offline";
    d.error = "";
    if (d.phase === "error") d.phase = "ready";
    U.closeSheet();
    refreshVoice(d);
  };
  a["food-transcribe"] = () => {
    const d = draft();
    if (!d.hasAudio || d.phase === "busy") return;
    stopListen();
    cancelTranscription();
    const person = owner();
    d.phase = "busy";
    d.error = "";
    d.transcript = "";
    d.stage =
      d.method === "online" ? "Передаём демозапись…" : "Подготавливаем модель…";
    refreshVoice(d);
    const job = { d, stage: 0, end: 0 };
    transcription = job;
    job.stage = setTimeout(() => {
      if (transcription !== job) return;
      d.stage = "Распознаём речь…";
      if (stillHere(d, person)) {
        const el = U.root.querySelector("[data-fd-stage]");
        if (el) el.textContent = d.stage;
      }
    }, 750);
    job.end = setTimeout(() => {
      if (transcription !== job) return;
      transcription = null;
      if (
        d.method === "online" &&
        U.state.network &&
        U.state.network !== "online"
      ) {
        d.phase = "error";
        d.error =
          "Сервер сейчас недоступен. Выберите офлайн или сохраните голосовую заметку.";
      } else {
        d.phase = "done";
        d.transcript = SAMPLE;
      }
      if (stillHere(d, person)) refreshVoice(d);
    }, 2600);
  };
  a["food-cancel-transcript"] = () => {
    const d = draft();
    cancelTranscription();
    refreshVoice(d);
    U.notify("Расшифровка отменена. Голос сохранён");
  };
  a["food-use-transcript"] = () => {
    const d = draft();
    if (!d.transcript) return;
    d.text = (d.text.trim() + " " + d.transcript).trim();
    d.transcript = "";
    d.phase = "used";
    d.dirty = true;
    U.paint();
    const el = U.root.querySelector('[data-fd-field="text"]');
    if (el) {
      el.focus();
      el.setSelectionRange(el.value.length, el.value.length);
    }
  };
  a["food-close"] = () => U.closeSheet();
  a["food-photo"] = () =>
    U.sheet(
      "Добавить фото",
      `<div class="stack">
    <label class="secondary">${icon("image")} Выбрать на устройстве<input type="file" accept="image/jpeg,image/png,image/webp" data-fd-photo style="width:1px;height:1px;opacity:0;position:absolute"></label>
    ${afford("Использовать демовложение", "food-photo-demo", "", "utensils")}<small class="muted">Фото остаётся в этом просмотре.</small></div>`,
    );
  a["food-photo-demo"] = () => {
    const d = draft();
    d.photo = "sample";
    d.dirty = true;
    U.closeSheet();
    U.paint();
  };
  a["food-del-photo"] = () => {
    const d = draft();
    d.photo = "";
    d.dirty = true;
    U.paint();
  };
  a["food-save"] = () => {
    const b = book(),
      d = draft();
    if (d.phase === "recording") finishRecording();
    if (!d.text.trim() && !d.hasAudio && !d.photo) {
      U.notify("Добавьте описание, голос или фото");
      return;
    }
    const nums = {};
    const per100 = d.basis === "100";
    if (per100 && !(Number(d.serving) > 0)) {
      U.notify("Укажите вес порции для пересчёта");
      return;
    }
    for (const key of keys) {
      const n = Number(d[key]);
      if (d.manual && d[key] !== "" && (!Number.isFinite(n) || n < 0)) {
        U.notify("Проверьте значения КБЖУ");
        return;
      }
      nums[key] =
        d[key] !== ""
          ? Math.round(n * (per100 ? Number(d.serving) / 100 : 1) * 10) / 10
          : null;
    }
    stopListen();
    if (transcription && transcription.d === d) cancelTranscription();
    const prior = b.meals.find((m) => m.id === d.id);
    const m = {
      id: d.id || "meal-" + ++nextId,
      text: d.text.trim(),
      type: d.type,
      time: d.time,
      day: d.day,
      audio: d.hasAudio,
      length: d.length,
      photo: d.photo,
      rev: (prior?.rev || 0) + 1,
      ...nums,
    };
    if (prior) b.meals.splice(b.meals.indexOf(prior), 1, m);
    else b.meals.push(m);
    b.day = d.day;
    delete b.drafts[b.key];
    b.key = "";
    U.go("food");
    U.notify("Приём пищи сохранён");
  };
  a["food-delete"] = () =>
    U.sheet(
      "Удалить приём пищи?",
      `<div class="stack"><p>${e(draft().text || draft().type)} · ${dateName(draft().day)}</p>${btn("Удалить запись", "food-delete-yes", "", "danger")}${afford("Оставить", "food-close", "", "undo-2")}</div>`,
    );
  a["food-delete-yes"] = () => {
    const b = book(),
      d = draft();
    stopListen();
    if (transcription?.d === d) cancelTranscription();
    b.meals = b.meals.filter((m) => m.id !== d.id);
    delete b.drafts[b.key];
    b.key = "";
    U.closeSheet();
    U.go("food");
    U.notify("Запись удалена");
  };
  a["food-goals-save"] = () => {
    const result = {};
    for (const k of keys) {
      const n = Number(
        U.root.querySelector('[data-fd-goal="' + k + '"]')?.value,
      );
      if (!(n > 0 && n <= 20000)) {
        U.notify("Проверьте цель в поле «" + metricNames[k] + "»");
        return;
      }
      result[k] = Math.round(n);
    }
    book().goals = result;
    U.go("food");
    U.notify("Цели сохранены");
  };
  a["food-estimate"] = () => {
    const b = book();
    b.pendingEstimate = {
      day: b.day,
      items: U.foodEntries(b.day)
        .filter((r) => r.kcal == null)
        .map((r, i) => ({
          id: r.id,
          rev: r.rev || 0,
          text: r.text || r.type,
          kcal: 480 + i * 20,
        })),
    };
    U.paint();
  };
  a["food-apply-estimate"] = () => {
    const b = book(),
      est = b.pendingEstimate;
    if (!est) return;
    let n = 0;
    est.items.forEach((it) => {
      const r = b.meals.find((m) => m.id === it.id);
      if (r && (r.rev || 0) === it.rev && r.kcal == null) {
        r.kcal = it.kcal;
        r.rev = (r.rev || 0) + 1;
        n++;
      }
    });
    b.pendingEstimate = null;
    U.go("food");
    U.notify(
      n ? "Применено оценок: " + n : "Все записи изменились. Оценка пропущена",
    );
  };
})(window.FitUI);

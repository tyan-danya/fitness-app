/* Local sample diary for the FitDiary design prototype. */
(function (U) {
  "use strict";
  const S = U.state;
  const A = U.actions;
  const V = U.views;
  const E = U.esc;
  const dayMs = 86400000;
  const filters = {
    all: "Все",
    gym: "Зал",
    home: "Дома",
    food: "Еда",
    body: "Тело",
  };
  const activityKinds = {
    push: "Отжимания",
    pull: "Подтягивания",
    plank: "Планка",
    dips: "Обратные отжимания",
  };
  const pushTypes = [
    "Обычные",
    "Узкие",
    "Широкие",
    "Руки ниже груди",
    "Руки выше груди",
  ];
  const zones = ["Талия", "Бёдра", "Грудь", "Плечо", "Бедро"];
  const periods = {
    week: "7 дней",
    month: "Месяц",
    quarter: "3 месяца",
    year: "Год",
    all: "Всё",
  };
  const iconFor = {
    gym: "dumbbell",
    home: "house",
    food: "utensils",
    body: "ruler",
    push: "activity",
    pull: "move-up",
    plank: "timer",
    dips: "activity",
  };
  const weekday = new Intl.DateTimeFormat("ru-RU", {
    weekday: "short",
    timeZone: "UTC",
  });
  function today() {
    return S.todayDate || "2026-12-07";
  }
  function at(day) {
    return new Date(day + "T12:00:00Z");
  }
  function iso(d) {
    return d.toISOString().slice(0, 10);
  }
  function shift(day, n) {
    return iso(new Date(at(day).getTime() + n * dayMs));
  }
  function titleDate(day, opts) {
    return at(day).toLocaleDateString(
      "ru-RU",
      Object.assign({ day: "numeric", month: "long", timeZone: "UTC" }, opts),
    );
  }
  function dd(day) {
    return day.slice(8) + "." + day.slice(5, 7);
  }
  function num(n) {
    return new Intl.NumberFormat("ru-RU", { maximumFractionDigits: 1 }).format(
      n,
    );
  }
  function uid() {
    return "diary-" + Date.now() + "-" + Math.random().toString(36).slice(2, 7);
  }
  function clock() {
    return new Date().toLocaleTimeString("ru-RU", {
      hour: "2-digit",
      minute: "2-digit",
    });
  }
  function mon(day) {
    return shift(day, -((at(day).getUTCDay() + 6) % 7));
  }
  function rangeStart(period, end, earliest) {
    if (period === "all") return earliest || end;
    if (period === "week") return shift(end, -6);
    const d = at(end);
    const dom = d.getUTCDate();
    d.setUTCDate(1);
    d.setUTCMonth(
      d.getUTCMonth() - ({ month: 1, quarter: 3, year: 12 }[period] || 1),
    );
    const last = new Date(
      Date.UTC(d.getUTCFullYear(), d.getUTCMonth() + 1, 0),
    ).getUTCDate();
    d.setUTCDate(Math.min(dom, last));
    return iso(d);
  }
  function store() {
    if (S.diaryDesign) return S.diaryDesign;
    const first = S.profile === "Я" || !S.profile;
    const w = [
      [-142, 82.6],
      [-81, 81.3],
      [-46, 80.5],
      [-30, 79.8],
      [-23, 79.5],
      [-17, 79.7],
      [-11, 79.1],
      [-6, 79.2],
      [-3, 78.9],
      [0, 78.4],
    ];
    const entries = first
      ? [
          [0, "09:10", "push", 12],
          [0, "11:40", "push", 12],
          [0, "10:40", "pull", 2],
          [-3, "12:10", "plank", 35],
        ]
      : [];
    if (first)
      [-1, -2].forEach((n) =>
        ["09:20", "11:15", "14:30", "16:20"].forEach((t) =>
          entries.push([n, t, "push", 10]),
        ),
      );
    S.diaryDesign = {
      day: today(),
      filter: "all",
      month: today().slice(0, 7),
      expanded: false,
      bodyTab: "weight",
      period: "month",
      statsPeriod: "month",
      exercise: "Жим штанги лёжа",
      zone: "Талия",
      goal: 40,
      plankGoal: 45,
      custom: [],
      archived: [],
      reminder: { on: false, day: "Понедельник", time: "08:00" },
      weights: first
        ? w.map(([n, v], i) => ({
            id: "weight-" + i,
            day: shift(today(), n),
            time: "07:15",
            value: v,
          }))
        : [],
      measures: first
        ? [
            {
              id: "waist-1",
              day: shift(today(), -24),
              time: "07:18",
              zone: "Талия",
              value: 92,
            },
            {
              id: "waist-2",
              day: shift(today(), -3),
              time: "07:19",
              zone: "Талия",
              value: 90.5,
            },
          ]
        : [],
      entries: entries.map(([n, time, kind, value], i) => ({
        id: "act-" + i,
        day: shift(today(), n),
        time,
        kind,
        value,
        variant: kind === "push" ? pushTypes[0] : "",
      })),
      timer: { elapsed: 0, started: 0 },
      pushType: pushTypes[0],
      activityDay: today(),
    };
    return S.diaryDesign;
  }
  function asc(a, b) {
    return (a.day + (a.time || "")).localeCompare(b.day + (b.time || ""));
  }
  function ordered(list) {
    return list.slice().sort(asc);
  }
  function desc(list) {
    return ordered(list).reverse();
  }
  function total(day, kind) {
    return store()
      .entries.filter((e) => e.day === day && e.kind === kind)
      .reduce((a, b) => a + b.value, 0);
  }
  function best(kind) {
    return Math.max(
      0,
      ...store()
        .entries.filter((e) => e.kind === kind)
        .map((e) => e.value),
    );
  }
  function streak() {
    const d = store();
    let cursor = today();
    let count = 0;
    if (total(cursor, "push") < d.goal) cursor = shift(cursor, -1);
    while (total(cursor, "push") >= d.goal) {
      count++;
      cursor = shift(cursor, -1);
    }
    return count;
  }
  U.diarySummary = function () {
    const d = store(),
      latest = desc(d.weights)[0];
    return {
      weight: latest?.value ?? null,
      pushups: total(today(), "push"),
      pushGoal: d.goal,
      streak: streak(),
      pullups: total(today(), "pull"),
      plankBest: best("plank"),
      plankGoal: d.plankGoal,
    };
  };
  const style = `<style>
    .fd-d { display:grid; gap:14px; min-width:0 }
    .fd-d .d-over { color:var(--quiet,#626c62); font-size:12px; font-weight:650; letter-spacing:.025em }
    .fd-d .d-balance{display:flex;align-items:baseline;justify-content:space-between;gap:10px;flex-wrap:wrap}
    .fd-d .d-big{font-size:clamp(31px,8vw,46px);line-height:1.1;font-weight:700;letter-spacing:-.045em}
    .fd-d .d-unit{font-size:16px;letter-spacing:0;font-weight:560;margin-left:3px}
    .fd-d .d-days{display:grid;grid-template-columns:repeat(7,minmax(0,1fr));gap:3px;margin:8px 0 1px}
    .fd-d .d-day{appearance:none;background:transparent;border:1px solid transparent;padding:6px 0;min-width:0;min-height:50px;color:inherit;display:grid;justify-items:center;align-content:center;gap:2px;border-radius:10px;font:inherit;cursor:pointer}
    .fd-d .d-day span{font-size:10px;text-transform:uppercase;letter-spacing:.02em}.fd-d .d-day b{font-size:16px}
    .fd-d .d-day.selected,.fd-d .d-day[aria-pressed="true"]{background:var(--dark,#203d31);color:white}
    .fd-d .d-day:disabled{opacity:.33;cursor:default}.fd-d .d-dot{border-radius:100%;width:4px;height:4px;background:currentColor}.fd-d .d-dot.blank{visibility:hidden}
    .fd-d .d-round{display:grid;place-items:center;width:40px;height:40px;flex:0 0 auto;border-radius:50%;background:var(--soft,#f0f3e9);border:1px solid var(--line,#c7cfbf);color:inherit;cursor:pointer}
    .fd-d .d-datebar{display:flex;gap:6px;align-items:center;justify-content:space-between}
    .fd-d .d-tap{border:0;background:none;text-align:left;color:inherit;font:inherit;cursor:pointer}
    .fd-d .d-nav{display:flex;flex-wrap:wrap;gap:6px}
    .fd-d .d-chips{display:flex;flex-wrap:wrap;gap:6px}
    .fd-d .d-chips button{cursor:pointer;background:transparent;color:inherit;border:1px solid var(--line,#c3cba9);border-radius:22px;padding:7px 11px;font:inherit;font-size:13px;min-height:37px}
    .fd-d .d-chips button[aria-pressed="true"]{color:var(--paper,#fff);background:var(--green,#203d31);border-color:var(--green,#203d31)}
    .fd-d .d-numbers{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:9px}
    .fd-d .d-mini{border-radius:14px;background:var(--soft,#f2f4ea);padding:12px 13px;display:grid;gap:3px;border:1px solid var(--line,#d5dbce);min-width:0;color:inherit;text-align:left;font:inherit}
    .fd-d button.d-mini{cursor:pointer}.fd-d .d-mini b{font-size:19px;overflow-wrap:anywhere}
    .fd-d .d-prog{height:7px;overflow:hidden;background:var(--soft,#e1e7d6);border-radius:20px;margin:5px 0}
    .fd-d .d-prog i{display:block;height:100%;background:#428151;border-radius:20px}
    .fd-d .d-line{display:grid;grid-template-columns:36px minmax(0,1fr) auto;align-items:center;gap:10px;padding:10px 0;color:inherit;background:none;border:0;border-bottom:1px solid var(--line,#dbe1d4);text-align:left;font:inherit;width:100%;cursor:pointer}
    .fd-d .d-line:last-child{border-bottom:0}.fd-d .d-icon{width:34px;height:34px;display:grid;place-items:center;border-radius:10px;background:var(--soft,#eaf0de);color:var(--green,#294b39)}
    .fd-d .d-line strong,.fd-d .d-line small{display:block;overflow-wrap:anywhere}.fd-d .d-line small{margin-top:2px;color:var(--quiet,#65705f);font-size:12px}
    .fd-d .d-value{font-size:13px;font-weight:650;text-align:right;max-width:91px;overflow-wrap:anywhere}
    .fd-d .d-graph{width:100%;height:auto;display:block}.fd-d .d-graph text{font-size:10px;fill:currentColor;font-family:inherit}
    .fd-d .d-stopwatch{font-size:clamp(44px, 15vw, 75px);letter-spacing:-.055em;font-variant-numeric:tabular-nums;font-weight:650}
    .fd-d .d-quiet{margin:0;color:var(--quiet,#65705f);font-size:13px;line-height:1.5}
    .fd-d .d-plain{margin:0}.fd-d .d-month-grid{display:grid;grid-template-columns:repeat(7,minmax(0,1fr));gap:2px}
    .fd-d .d-wd{text-align:center;font-size:11px;color:var(--quiet,#65705f);padding:3px 0}
    .fd-d .d-head{font-size:16px;font-weight:690;margin:0}.fd-d .d-split{display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap}
  </style>`;
  function wrap(html) {
    return style + '<div class="fd-d">' + html + "</div>";
  }
  function action(name, value, label, attrs = "") {
    return `<button type="button" data-action="${name}" data-value="${E(String(value))}" ${attrs}>${label}</button>`;
  }
  function chips(items, current, name) {
    return (
      '<div class="d-chips">' +
      Object.entries(items)
        .map(([key, label]) =>
          action(
            name,
            key,
            E(label),
            'aria-pressed="' + (key === current) + '"',
          ),
        )
        .join("") +
      "</div>"
    );
  }
  function line(name, v, icon, title, sub, value) {
    return action(
      name,
      v,
      `<span class="d-icon">${U.icon(icon)}</span><span><strong>${E(title)}</strong><small>${E(sub || "")}</small></span><span class="d-value">${E(value || "›")}</span>`,
      'class="d-line"',
    );
  }
  function navCards() {
    return (
      '<div class="d-numbers">' +
      action(
        "d-route",
        "body",
        '<span class="d-over">Вес и замеры</span><b>Тело</b>',
        'class="d-mini"',
      ) +
      action(
        "d-route",
        "stats",
        '<span class="d-over">Силовые показатели</span><b>Прогресс</b>',
        'class="d-mini"',
      ) +
      "</div>"
    );
  }
  function empty(text) {
    return '<p class="d-quiet">' + E(text) + "</p>";
  }
  function panel(inner) {
    return '<section class="panel stack">' + inner + "</section>";
  }
  function title(t) {
    return '<h3 class="d-head">' + E(t) + "</h3>";
  }
  function meter(value, goal) {
    return `<div class="d-prog" role="progressbar" aria-label="Выполнение цели" aria-valuenow="${Math.min(value, goal)}" aria-valuemin="0" aria-valuemax="${goal}"><i style="width:${Math.max(0, Math.min(100, (value / goal) * 100))}%"></i></div>`;
  }
  function workouts() {
    if (U.workoutReady) U.workoutReady();
    return S.workoutHistory || [];
  }
  function getEvents(day) {
    const d = store(),
      rows = [];
    for (const h of workouts().filter((x) => x.day === day))
      rows.push({
        kind: "gym",
        id: h.id,
        action: "w-history",
        title: h.title || h.name,
        sub: h.mode === "morning" ? "Утреннее занятие" : "Силовая тренировка",
        time: h.time || "",
        value: userSets(h).length + " подх.",
      });
    for (const e of d.entries.filter((x) => x.day === day))
      rows.push({
        kind: "home",
        id: e.id,
        action: "d-change-set",
        title: activityKinds[e.kind] || e.kind,
        sub: e.variant || "Домашний подход",
        time: e.time,
        value: num(e.value) + (e.kind === "plank" ? " с" : " повт."),
      });
    for (const e of U.foodEntries ? U.foodEntries(day) : [])
      rows.push({
        kind: "food",
        id: e.id,
        action: "food-edit",
        title: e.text || "Голосовая запись",
        sub: e.type || "Приём пищи",
        time: e.time || "",
        value: "",
      });
    for (const e of d.weights.filter((x) => x.day === day))
      rows.push({
        kind: "body",
        id: e.id,
        action: "d-weight-form",
        title: "Вес",
        sub: "Взвешивание",
        time: e.time,
        value: num(e.value) + " кг",
      });
    for (const e of d.measures.filter((x) => x.day === day))
      rows.push({
        kind: "body",
        id: e.id,
        action: "d-measure-detail",
        title: e.zone,
        sub: "Замер тела",
        time: e.time,
        value: num(e.value) + " см",
      });
    return rows.sort((a, b) => b.time.localeCompare(a.time));
  }
  function calendarDay(day, verbose = false) {
    const isFuture = day > today(),
      count = isFuture ? 0 : getEvents(day).length;
    return action(
      "d-date",
      day,
      (verbose ? "<span>" + E(weekday.format(at(day))) + "</span>" : "") +
        "<b>" +
        Number(day.slice(8)) +
        '</b><i class="d-dot ' +
        (count ? "" : "blank") +
        '"></i>',
      'class="d-day" aria-pressed="' +
        (day === store().day) +
        '" aria-label="' +
        E(titleDate(day) + ", записей " + count) +
        '" ' +
        (isFuture ? "disabled" : ""),
    );
  }
  function arrow(name, val, label, ic, off = false) {
    return action(
      name,
      val,
      U.icon(ic),
      'class="d-round" aria-label="' + label + '" ' + (off ? "disabled" : ""),
    );
  }
  function calendar() {
    const d = store(),
      days = [];
    if (d.expanded) {
      const base = d.month + "-01",
        first = at(base),
        until = new Date(
          Date.UTC(first.getUTCFullYear(), first.getUTCMonth() + 1, 0),
        ).getUTCDate();
      const pad = (first.getUTCDay() + 6) % 7;
      for (let i = 0; i < pad; i++) days.push("<span></span>");
      for (let i = 0; i < until; i++) days.push(calendarDay(shift(base, i)));
      return panel(
        '<div class="d-datebar">' +
          arrow("d-month", -1, "Предыдущий месяц", "chevron-left") +
          action(
            "d-expand",
            "",
            E(
              titleDate(base, {
                day: undefined,
                month: "long",
                year: "numeric",
              }),
            ) +
              " " +
              U.icon("chevron-up"),
            'class="d-tap"',
          ) +
          arrow(
            "d-month",
            1,
            "Следующий месяц",
            "chevron-right",
            d.month >= today().slice(0, 7),
          ) +
          "</div>" +
          '<div class="d-month-grid">' +
          ["Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"]
            .map((x) => '<b class="d-wd">' + x + "</b>")
            .join("") +
          days.join("") +
          "</div>",
      );
    }
    const start = mon(d.day);
    for (let i = 0; i < 7; i++) days.push(calendarDay(shift(start, i), true));
    return panel(
      '<div class="d-datebar">' +
        arrow("d-week", -1, "Предыдущая неделя", "chevron-left") +
        action(
          "d-expand",
          "",
          E(
            titleDate(d.day, {
              day: undefined,
              month: "long",
              year: "numeric",
            }),
          ) +
            " " +
            U.icon("chevron-down"),
          'class="d-tap" aria-label="Открыть календарь"',
        ) +
        arrow(
          "d-week",
          1,
          "Следующая неделя",
          "chevron-right",
          start >= mon(today()),
        ) +
        '</div><div class="d-days">' +
        days.join("") +
        "</div>",
    );
  }
  V.journal = function () {
    const d = store(),
      all = getEvents(d.day),
      items = d.filter === "all" ? all : all.filter((x) => x.kind === d.filter);
    return wrap(
      U.heading("История", "Дневник", "") +
        calendar() +
        chips(filters, d.filter, "d-filter") +
        panel(
          '<div class="d-split">' +
            title((d.day === today() ? "Сегодня · " : "") + titleDate(d.day)) +
            action("d-add", "", U.icon("plus") + " Запись", 'class="d-tap"') +
            "</div>" +
            (items.length
              ? "<div>" +
                items
                  .map((x) =>
                    line(
                      x.action,
                      x.id,
                      iconFor[x.kind],
                      x.title,
                      [x.time, x.sub].filter(Boolean).join(" · "),
                      x.value,
                    ),
                  )
                  .join("") +
                "</div>"
              : empty("За этот день таких записей пока нет.")),
        ) +
        navCards() +
        panel(
          line(
            "d-j-home",
            "",
            "activity",
            "Домашние подходы",
            "Отжимания, турник и планка",
          ),
        ),
    );
  };
  A["d-route"] = (id) => {
    if (id === "activity") store().activityDay = today();
    U.go(id);
  };
  A["d-j-home"] = () => {
    store().activityDay = store().day;
    U.go("activity");
  };
  A["d-filter"] = (v) => {
    store().filter = v;
    U.paint();
  };
  A["d-date"] = (v) => {
    if (v > today()) return;
    const d = store();
    d.day = v;
    d.month = v.slice(0, 7);
    d.expanded = false;
    U.paint();
  };
  A["d-expand"] = () => {
    const d = store();
    d.expanded = !d.expanded;
    d.month = d.day.slice(0, 7);
    U.paint();
  };
  A["d-week"] = (v) => {
    const d = store(),
      day = shift(d.day, 7 * Number(v));
    d.day = day > today() ? today() : day;
    d.month = d.day.slice(0, 7);
    U.paint();
  };
  A["d-month"] = (v) => {
    const d = store(),
      m = at(d.month + "-01");
    m.setUTCMonth(m.getUTCMonth() + Number(v));
    d.month = iso(m).slice(0, 7);
    U.paint();
  };
  A["d-add"] = () =>
    U.sheet(
      "Добавить · " + titleDate(store().day),
      wrap(
        U.btn("Домашний подход", "d-j-add", "activity", "primary", "plus") +
          U.btn("Приём пищи", "d-j-add", "food", "secondary", "utensils") +
          U.btn("Взвешивание", "d-j-add", "weight", "secondary", "scale") +
          (store().day === today()
            ? U.btn(
                "Начать тренировку",
                "d-j-add",
                "workout",
                "secondary",
                "dumbbell",
              )
            : ""),
      ),
    );
  A["d-j-add"] = (v) => {
    const d = store();
    U.closeSheet();
    if (v === "food") {
      if (A["food-open-day"]) A["food-open-day"](d.day);
      else U.go("food");
      if (A["food-new"]) A["food-new"]("text");
      return;
    }
    if (v === "weight") {
      weightForm(null, d.day);
      return;
    }
    if (v === "workout") {
      if (A.start) A.start("free");
      else U.go("workout");
      return;
    }
    d.activityDay = d.day;
    U.go("activity");
  };

  function dateField(value) {
    return (
      '<label class="field">Дата<input data-d="date" type="date" max="' +
      today() +
      '" value="' +
      E(value) +
      '"></label>'
    );
  }
  function numberField(label, name, value, step, min, max) {
    return (
      '<label class="field">' +
      E(label) +
      '<input inputmode="' +
      (step === 1 ? "numeric" : "decimal") +
      '" type="number" data-d="' +
      name +
      '" step="' +
      step +
      '" min="' +
      min +
      '" max="' +
      max +
      '" value="' +
      E(String(value ?? "")) +
      '" placeholder="' +
      (step === 1 ? "0" : "0,0") +
      '"></label>'
    );
  }
  function choiceField(label, name, items, value) {
    return (
      '<label class="field">' +
      E(label) +
      '<select data-d="' +
      name +
      '">' +
      items
        .map(
          (item) =>
            '<option value="' +
            E(item) +
            '"' +
            (item === value ? " selected" : "") +
            ">" +
            E(item) +
            "</option>",
        )
        .join("") +
      "</select></label>"
    );
  }
  function formVal(name) {
    return U.root.querySelector('[data-d="' + name + '"]')?.value || "";
  }
  function getNum(name, min, max, integer = false) {
    const raw = formVal(name).trim(),
      value = Number(raw.replace(",", "."));
    if (
      !raw ||
      !Number.isFinite(value) ||
      value < min ||
      value > max ||
      (integer && !Number.isInteger(value))
    )
      return null;
    return integer ? value : Math.round(value * 10) / 10;
  }
  function formDay() {
    const value = formVal("date");
    return /^\d{4}-\d{2}-\d{2}$/.test(value) && value <= today() ? value : null;
  }
  function formError(msg) {
    const node = U.root.querySelector("[data-d-error]");
    if (node) {
      node.hidden = false;
      node.textContent = msg;
    } else U.notify(msg);
  }
  function errorArea() {
    return '<p data-d-error hidden role="alert" class="danger"></p>';
  }
  function done(msg) {
    U.closeSheet();
    U.paint();
    U.notify(msg);
  }
  function weightForm(e, day) {
    U.sheet(
      e ? "Изменить взвешивание" : "Записать вес",
      wrap(
        numberField("Вес, кг", "value", e?.value ?? "", 0.1, 1, 700) +
          dateField(e?.day || day || today()) +
          errorArea() +
          U.btn(
            "Сохранить вес",
            "d-weight-save",
            e?.id || "",
            "primary",
            "check",
          ) +
          (e
            ? U.btn(
                "Удалить взвешивание",
                "d-confirm-del",
                "w:" + e.id,
                "ghost",
                "trash-2",
              )
            : ""),
      ),
    );
  }
  A["d-weight-form"] = (id) =>
    weightForm(
      store().weights.find((x) => x.id === id),
      today(),
    );
  A["d-weight-save"] = (id) => {
    const d = store(),
      value = getNum("value", 1, 700),
      day = formDay();
    if (value === null || !day) {
      formError("Введите вес от 1 до 700 кг и дату не позже сегодняшней.");
      return;
    }
    const old = d.weights.find((x) => x.id === id);
    if (old) Object.assign(old, { value, day });
    else d.weights.push({ id: uid(), day, time: clock(), value });
    done("Вес сохранён");
  };
  function listFor(kind) {
    return kind === "w"
      ? store().weights
      : kind === "m"
        ? store().measures
        : store().entries;
  }
  A["d-confirm-del"] = (key) => {
    const [kind, id] = key.split(":"),
      e = listFor(kind).find((x) => x.id === id);
    if (!e) return;
    const name =
        kind === "w"
          ? "Вес"
          : kind === "m"
            ? e.zone
            : activityKinds[e.kind] || e.kind,
      unit =
        kind === "w"
          ? "кг"
          : kind === "m"
            ? "см"
            : e.kind === "plank"
              ? "с"
              : "повт.";
    U.sheet(
      "Удалить запись?",
      wrap(
        panel(
          title(name) +
            "<b>" +
            num(e.value) +
            " " +
            unit +
            "</b>" +
            empty(titleDate(e.day) + " · " + e.time),
        ) +
          U.btn("Удалить запись", "d-remove", key, "danger", "trash-2") +
          U.btn("Оставить запись", "d-cancel", "", "secondary"),
      ),
    );
  };
  A["d-remove"] = (key) => {
    const [k, id] = key.split(":"),
      list = listFor(k),
      i = list.findIndex((x) => x.id === id);
    if (i >= 0) list.splice(i, 1);
    done("Запись удалена");
  };
  A["d-cancel"] = () => U.closeSheet();
  function graph(data, start, end, unit, descText) {
    if (!data.length) return empty("За этот период пока нет значений.");
    const x0 = 42,
      x1 = 286,
      y0 = 18,
      y1 = 103,
      from = at(start).getTime(),
      to = at(end).getTime();
    const rawMin = Math.min(...data.map((x) => x.value)),
      rawMax = Math.max(...data.map((x) => x.value));
    const pad = Math.max((rawMax - rawMin) * 0.15, unit === "кг" ? 0.15 : 0.5);
    const lo = Math.max(0, Math.floor((rawMin - pad) * 10) / 10),
      hi = Math.ceil((rawMax + pad) * 10) / 10;
    const coords = data.map((p) => ({
      x:
        to === from
          ? (x0 + x1) / 2
          : x0 + ((at(p.day).getTime() - from) / (to - from)) * (x1 - x0),
      y: y1 - ((p.value - lo) / (hi - lo)) * (y1 - y0),
      d: p,
    }));
    const ticks = [lo, (lo + hi) / 2, hi]
      .map((v) => {
        const y = y1 - ((v - lo) / (hi - lo)) * (y1 - y0);
        return `<line x1="${x0}" x2="${x1}" y1="${y}" y2="${y}" stroke="var(--line,#c8cfbd)" stroke-dasharray="2 3"/><text x="${x0 - 6}" y="${y + 3}" text-anchor="end">${num(v)}</text>`;
      })
      .join("");
    const path = coords
        .map((c) => c.x.toFixed(2) + "," + c.y.toFixed(2))
        .join(" "),
      last = coords[coords.length - 1];
    const circles = coords
      .map(
        (c) =>
          `<circle cx="${c.x}" cy="${c.y}" r="3.1" fill="var(--green,#477e43)" stroke="white" stroke-width="1"><title>${dd(c.d.day)} · ${num(c.d.value)} ${unit}</title></circle>`,
      )
      .join("");
    return `<svg class="d-graph" viewBox="0 0 304 126" role="img" aria-label="${E(descText + "; " + titleDate(start) + " — " + titleDate(end) + "; последнее значение " + num(last.d.value) + " " + unit)}"><text x="3" y="10">${unit}</text>${ticks}<polyline points="${path}" fill="none" stroke="var(--green,#477e43)" stroke-width="2.5" stroke-linejoin="round"/>${circles}<text x="${x0}" y="122">${dd(start)}</text>${start !== end ? '<text x="' + x1 + '" y="122" text-anchor="end">' + dd(end) + "</text>" : ""}</svg>`;
  }
  function daysOf(list, reducer) {
    const groups = new Map();
    ordered(list).forEach((x) => {
      if (!groups.has(x.day)) groups.set(x.day, []);
      groups.get(x.day).push(x.value);
    });
    return Array.from(groups, ([day, values]) => ({
      day,
      value: reducer(values),
    }));
  }
  function weightData() {
    const d = store(),
      last = desc(d.weights)[0],
      start = rangeStart(d.period, today(), ordered(d.weights)[0]?.day),
      rows = ordered(d.weights).filter(
        (x) => x.day >= start && x.day <= today(),
      );
    const points = daysOf(
      rows,
      (vs) => vs.reduce((a, b) => a + b, 0) / vs.length,
    );
    return { last, start, rows, points };
  }
  V.body = function () {
    const d = store(),
      { last, start, rows, points } = weightData();
    const delta =
      points.length > 1
        ? points[points.length - 1].value - points[0].value
        : null;
    const summary =
      delta === null
        ? points.length === 1
          ? "Одно взвешивание за период"
          : "Нет взвешиваний за период"
        : (delta >= 0 ? "+" : "−") +
          num(Math.abs(delta)) +
          " кг · " +
          dd(points[0].day) +
          " – " +
          dd(points[points.length - 1].day);
    const scales =
      panel(
        '<div class="d-over">Последний вес' +
          (last ? " · " + titleDate(last.day) : "") +
          "</div>" +
          '<div class="d-balance"><span class="d-big">' +
          (last ? num(last.value) : "—") +
          '<span class="d-unit"> кг</span></span>' +
          U.btn("Записать вес", "d-weight-form", "", "primary", "plus") +
          "</div>",
      ) +
      panel(
        title("Динамика веса") +
          chips(periods, d.period, "d-period") +
          graph(points, start, today(), "кг", "Средний вес за день") +
          empty(summary) +
          U.btn(
            "Все взвешивания за период",
            "d-weight-history",
            "",
            "ghost",
            "list",
          ),
      );
    const measures = desc(d.measures),
      byZone = zones
        .map((z) => measures.find((m) => m.zone === z))
        .filter(Boolean);
    const mView =
      panel(
        '<div class="d-split">' +
          title("Последние замеры") +
          U.btn("Записать", "d-measure-form", "", "primary", "plus") +
          "</div>" +
          (byZone.length
            ? byZone
                .map((e) =>
                  line(
                    "d-zone",
                    e.zone,
                    "ruler",
                    e.zone,
                    titleDate(e.day),
                    num(e.value) + " см",
                  ),
                )
                .join("")
            : empty("Добавьте первую окружность тела.")),
      ) +
      panel(
        line(
          "d-reminder",
          "",
          "bell",
          "Напоминание о замерах",
          d.reminder.on
            ? d.reminder.day + " · " + d.reminder.time
            : "Выключено",
          "›",
        ),
      );
    return wrap(
      U.heading("Дневник", "Тело", "") +
        chips({ weight: "Вес", measure: "Замеры" }, d.bodyTab, "d-body-tab") +
        (d.bodyTab === "weight" ? scales : mView),
    );
  };
  A["d-body-tab"] = (v) => {
    store().bodyTab = v;
    U.paint();
  };
  A["d-period"] = (v) => {
    store().period = v;
    U.paint();
  };
  A["d-weight-history"] = () => {
    const d = store(),
      { rows, start } = weightData();
    U.sheet(
      "Взвешивания",
      wrap(
        empty(titleDate(start) + " — " + titleDate(today())) +
          panel(
            rows.length
              ? desc(rows)
                  .map((e) =>
                    line(
                      "d-weight-form",
                      e.id,
                      "scale",
                      num(e.value) + " кг",
                      titleDate(e.day) + " · " + e.time,
                    ),
                  )
                  .join("")
              : empty("Пока пусто. Можно выбрать другой период."),
          ) +
          U.btn("Записать вес", "d-weight-form", "", "primary", "plus"),
      ),
    );
  };
  function measureForm(e) {
    const d = store();
    U.sheet(
      e ? "Изменить замер" : "Записать замер",
      wrap(
        choiceField("Зона", "zone", zones, e?.zone || d.zone) +
          numberField("Окружность, см", "value", e?.value ?? "", 0.1, 1, 350) +
          dateField(e?.day || today()) +
          errorArea() +
          U.btn(
            "Сохранить замер",
            "d-measure-save",
            e?.id || "",
            "primary",
            "check",
          ) +
          (e
            ? U.btn(
                "Удалить замер",
                "d-confirm-del",
                "m:" + e.id,
                "ghost",
                "trash-2",
              )
            : U.btn(
                "Заполнить несколько зон",
                "d-multi-measure",
                "",
                "ghost",
                "ruler",
              )),
      ),
    );
  }
  A["d-measure-form"] = () => measureForm(null);
  A["d-measure-detail"] = (id) => {
    const e = store().measures.find((x) => x.id === id);
    if (e) measureForm(e);
  };
  A["d-measure-save"] = (id) => {
    const d = store(),
      value = getNum("value", 1, 350),
      day = formDay(),
      zone = formVal("zone");
    if (value === null || !day || !zones.includes(zone)) {
      formError("Укажите зону, окружность и дату.");
      return;
    }
    const e = d.measures.find((x) => x.id === id);
    if (e) Object.assign(e, { value, day, zone });
    else d.measures.push({ id: uid(), day, time: clock(), value, zone });
    d.zone = zone;
    done("Замер сохранён");
  };
  A["d-multi-measure"] = () => {
    const chosen = formVal("zone"),
      initial = formVal("value"),
      day = formDay() || today();
    U.sheet(
      "Несколько замеров",
      wrap(
        empty("Заполни только те зоны, которые измерил.") +
          dateField(day) +
          zones
            .map((z, i) =>
              numberField(
                z + ", см",
                "multi" + i,
                chosen === z ? initial : "",
                0.1,
                1,
                350,
              ),
            )
            .join("") +
          errorArea() +
          U.btn("Сохранить замеры", "d-multi-save", "", "primary", "check"),
      ),
    );
  };
  A["d-multi-save"] = () => {
    const d = store(),
      day = formDay(),
      time = clock(),
      values = [];
    for (let i = 0; i < zones.length; i++) {
      if (!formVal("multi" + i).trim()) continue;
      const value = getNum("multi" + i, 1, 350);
      if (value === null) {
        formError(zones[i] + ": укажи окружность от 1 до 350 см.");
        return;
      }
      values.push({ id: uid(), day, time, zone: zones[i], value });
    }
    if (!day || !values.length) {
      formError("Укажи дату и хотя бы один замер.");
      return;
    }
    d.measures.push(...values);
    done("Замеры сохранены · " + values.length);
  };
  A["d-zone"] = (z) => {
    store().zone = z;
    const list = desc(store().measures.filter((x) => x.zone === z));
    U.sheet(
      z + " · история",
      wrap(
        panel(
          list
            .map((e) =>
              line(
                "d-measure-detail",
                e.id,
                "ruler",
                num(e.value) + " см",
                titleDate(e.day) + " · " + e.time,
              ),
            )
            .join(""),
        ) + U.btn("Добавить замер", "d-measure-form", "", "primary", "plus"),
      ),
    );
  };
  A["d-reminder"] = () => {
    const r = store().reminder;
    U.sheet(
      "Напоминание о замерах",
      wrap(
        '<label class="field"><span><input type="checkbox" data-d="on" ' +
          (r.on ? "checked" : "") +
          "> Напоминать каждую неделю</span></label>" +
          choiceField(
            "День недели",
            "weekday",
            [
              "Понедельник",
              "Вторник",
              "Среда",
              "Четверг",
              "Пятница",
              "Суббота",
              "Воскресенье",
            ],
            r.day,
          ) +
          '<label class="field">Время<input type="time" data-d="time" value="' +
          E(r.time) +
          '"></label>' +
          errorArea() +
          U.btn(
            "Сохранить настройку",
            "d-reminder-save",
            "",
            "primary",
            "check",
          ),
      ),
    );
  };
  A["d-reminder-save"] = () => {
    const time = formVal("time");
    if (!time) {
      formError("Выберите время.");
      return;
    }
    store().reminder = {
      on: !!U.root.querySelector('[data-d="on"]')?.checked,
      day: formVal("weekday"),
      time,
    };
    done("Настройка сохранена в макете");
  };

  function duration(ms) {
    const seconds = Math.max(0, Math.floor(ms / 1000));
    return (
      String(Math.floor(seconds / 60)).padStart(2, "0") +
      ":" +
      String(seconds % 60).padStart(2, "0")
    );
  }
  function elapsed(t) {
    return t.elapsed + (t.started ? Math.max(0, Date.now() - t.started) : 0);
  }
  function activityName(key) {
    return activityKinds[key] || key;
  }
  function actLine(e) {
    return line(
      "d-change-set",
      e.id,
      iconFor[e.kind] || "activity",
      activityName(e.kind),
      e.time + (e.variant ? " · " + e.variant : ""),
      num(e.value) + (e.kind === "plank" ? " с" : " повт."),
    );
  }
  function activityForm(kind, existing) {
    const d = store(),
      day = existing?.day || d.activityDay;
    const prev = desc(d.entries.filter((e) => e.kind === kind))[0];
    U.sheet(
      activityName(kind),
      wrap(
        (kind === "push"
          ? choiceField(
              "Положение рук",
              "variant",
              pushTypes,
              existing?.variant || d.pushType,
            )
          : "") +
          numberField(
            kind === "plank" ? "Время, с" : "Повторения",
            "value",
            existing?.value ?? prev?.value ?? (kind === "pull" ? 2 : 10),
            1,
            1,
            kind === "plank" ? 86400 : 9999,
          ) +
          dateField(day) +
          errorArea() +
          U.btn(
            existing ? "Сохранить изменения" : "Записать подход",
            "d-act-save",
            existing?.id || "new:" + kind,
            "primary",
            "check",
          ) +
          (existing
            ? U.btn(
                "Удалить подход",
                "d-confirm-del",
                "a:" + existing.id,
                "ghost",
                "trash-2",
              )
            : ""),
      ),
    );
  }
  V.activity = function () {
    const d = store(),
      day = d.activityDay,
      sets = desc(d.entries.filter((e) => e.day === day)),
      push = total(day, "push"),
      n = streak();
    return wrap(
      U.heading("Дневник", "Домашние подходы", titleDate(day)) +
        panel(
          '<div class="d-split"><span class="d-over">Отжимания за день</span>' +
            action(
              "d-goal",
              "",
              U.icon("settings-2") + " Цель",
              'class="d-tap"',
            ) +
            "</div>" +
            '<div class="d-balance"><span class="d-big">' +
            num(push) +
            '<span class="d-unit"> / ' +
            num(d.goal) +
            '</span></span><span class="tag">' +
            n +
            " " +
            pluralDays(n) +
            " подряд</span></div>" +
            meter(push, d.goal) +
            empty(
              push >= d.goal
                ? "Дневная цель выполнена."
                : "Осталось " + num(d.goal - push) + " повторений до цели.",
            ) +
            U.btn(
              "Записать отжимания",
              "d-act-form",
              "push",
              "primary",
              "plus",
            ),
        ) +
        panel(
          title("Ещё один подход") +
            line(
              "d-act-form",
              "pull",
              "move-up",
              "Турник",
              "Подтягивания за день",
              total(day, "pull") + " повт.",
            ) +
            line(
              "d-plank",
              "",
              "timer",
              "Планка",
              d.timer.started ? "Секундомер работает" : "Секундомер и цель",
              d.plankGoal + " с",
            ) +
            line(
              "d-act-form",
              "dips",
              "activity",
              "Обратные отжимания",
              "На скамье",
              total(day, "dips") + " повт.",
            ) +
            d.custom
              .map((z) =>
                line(
                  "d-act-form",
                  z,
                  "activity",
                  z,
                  "Домашний подход",
                  total(day, z) + " повт.",
                ),
              )
              .join("") +
            U.btn("Мои виды упражнений", "d-manage", "", "ghost", "list"),
        ) +
        panel(
          '<div class="d-split">' +
            title("Подходы за день") +
            action(
              "d-act-date",
              "",
              E(dd(day)) + " " + U.icon("calendar"),
              'class="d-tap"',
            ) +
            "</div>" +
            (sets.length
              ? sets.map(actLine).join("")
              : empty(
                  "Подходов пока нет. Первый появится здесь после сохранения.",
                )),
        ),
    );
  };
  function pluralDays(n) {
    const last = n % 10,
      tens = n % 100;
    return tens >= 11 && tens <= 14
      ? "дней"
      : last === 1
        ? "день"
        : last >= 2 && last <= 4
          ? "дня"
          : "дней";
  }
  A["d-act-form"] = (k) => activityForm(k, null);
  A["d-change-set"] = (id) => {
    const e = store().entries.find((x) => x.id === id);
    if (e) activityForm(e.kind, e);
  };
  function raiseGoal(value) {
    const d = store();
    if (value < d.plankGoal) return;
    d.plankGoal =
      [15, 20, 30, 35, 45, 60, 75, 90, 120, 150, 180, 240, 300].find(
        (g) => g > value,
      ) || Math.ceil((value + 1) / 30) * 30;
  }
  A["d-act-save"] = (key) => {
    const d = store(),
      isNew = key.startsWith("new:"),
      e = isNew ? null : d.entries.find((x) => x.id === key),
      kind = isNew ? key.slice(4) : e?.kind;
    if (!kind) return;
    const day = formDay(),
      value = getNum("value", 1, kind === "plank" ? 86400 : 9999, true),
      variant = kind === "push" ? formVal("variant") : "";
    if (value === null || !day) {
      formError("Введите целое положительное число и дату.");
      return;
    }
    if (kind === "push") d.pushType = variant;
    if (e) Object.assign(e, { value, variant, day });
    else
      d.entries.push({ id: uid(), kind, value, variant, day, time: clock() });
    if (kind === "plank") raiseGoal(value);
    done(isNew ? "Подход записан" : "Подход изменён");
  };
  A["d-act-date"] = () =>
    U.sheet(
      "Подходы за день",
      wrap(
        dateField(store().activityDay) +
          errorArea() +
          U.btn("Показать день", "d-act-day", "", "primary", "calendar"),
      ),
    );
  A["d-act-day"] = () => {
    const v = formDay();
    if (!v) {
      formError("Выберите дату не позже сегодняшней.");
      return;
    }
    store().activityDay = v;
    U.closeSheet();
    U.paint();
  };
  A["d-goal"] = () =>
    U.sheet(
      "Отжимания за день",
      wrap(
        numberField(
          "Дневная цель, повторений",
          "goal",
          store().goal,
          1,
          1,
          9999,
        ) +
          empty(
            "Все варианты отжиманий входят в общий счёт. Серия показывает дни, когда достигнута выбранная цель.",
          ) +
          errorArea() +
          U.btn("Сохранить цель", "d-goal-save", "", "primary", "check"),
      ),
    );
  A["d-goal-save"] = () => {
    const g = getNum("goal", 1, 9999, true);
    if (g === null) {
      formError("Введите целое число от 1 до 9999.");
      return;
    }
    store().goal = g;
    done("Цель обновлена");
  };
  A["d-manage"] = () => {
    const d = store();
    d.archived ||= [];
    U.sheet(
      "Мои виды упражнений",
      wrap(
        U.btn("Добавить упражнение", "d-custom", "", "primary", "plus") +
          panel(
            title("В быстром вводе") +
              (d.custom.length
                ? d.custom
                    .map((n) =>
                      line(
                        "d-archive",
                        n,
                        "activity",
                        n,
                        "Подходы сохранятся в дневнике",
                        "В архив",
                      ),
                    )
                    .join("")
                : empty("Пока есть только базовые упражнения.")),
          ) +
          panel(
            title("Архив") +
              (d.archived.length
                ? d.archived
                    .map((n) =>
                      line(
                        "d-restore",
                        n,
                        "archive",
                        n,
                        "Вернуть в быстрый ввод",
                        "Вернуть",
                      ),
                    )
                    .join("")
                : empty("Архив пуст.")),
          ),
      ),
    );
  };
  A["d-archive"] = (name) => {
    const d = store();
    if (!d.custom.includes(name)) return;
    d.custom = d.custom.filter((n) => n !== name);
    (d.archived ||= []).push(name);
    U.paint();
    A["d-manage"]();
  };
  A["d-restore"] = (name) => {
    const d = store();
    if (!d.archived?.includes(name)) return;
    d.archived = d.archived.filter((n) => n !== name);
    d.custom.push(name);
    U.paint();
    A["d-manage"]();
  };
  A["d-custom"] = () =>
    U.sheet(
      "Новое упражнение",
      wrap(
        '<label class="field">Название<input data-d="custom" maxlength="64" placeholder="Например, выпады"></label>' +
          errorArea() +
          U.btn("Добавить упражнение", "d-custom-save", "", "primary", "plus"),
      ),
    );
  A["d-custom-save"] = () => {
    const name = formVal("custom").trim(),
      d = store();
    if (
      !name ||
      name in activityKinds ||
      name.startsWith("new:") ||
      [
        ...Object.values(activityKinds),
        ...d.custom,
        ...(d.archived || []),
      ].some((x) => x.toLowerCase() === name.toLowerCase())
    ) {
      formError("Введите новое название упражнения.");
      return;
    }
    d.custom.push(name);
    done("Упражнение добавлено");
  };
  let timerHandle = 0;
  function tick() {
    const d = store(),
      node = U.root.querySelector("[data-d-clock]");
    if (!node || U.current() !== "plank" || !d.timer.started) {
      clearInterval(timerHandle);
      timerHandle = 0;
      return;
    }
    const ms = elapsed(d.timer),
      left = Math.max(0, d.plankGoal - Math.floor(ms / 1000));
    node.textContent = duration(ms);
    const remain = U.root.querySelector("[data-d-remain]"),
      progress = U.root.querySelector("[data-d-clock-meter]");
    if (remain)
      remain.textContent = left ? "До цели " + left + " с" : "Цель достигнута";
    if (progress)
      progress.style.width =
        Math.min(100, (ms / (d.plankGoal * 1000)) * 100) + "%";
  }
  A["d-plank"] = () => U.go("plank");
  V.plank = function () {
    const d = store(),
      t = d.timer,
      ms = elapsed(t),
      left = Math.max(0, d.plankGoal - Math.floor(ms / 1000)),
      log = desc(d.entries.filter((e) => e.kind === "plank"));
    if (t.started && !timerHandle) timerHandle = setInterval(tick, 200);
    return wrap(
      U.heading("Домашние подходы", "Планка", titleDate(d.activityDay)) +
        panel(
          '<div class="d-split"><span class="d-over">' +
            (t.started
              ? "Секундомер идёт"
              : ms
                ? "Секундомер остановлен"
                : "Секундомер") +
            "</span>" +
            action(
              "d-plank-goal",
              "",
              d.plankGoal + " с · цель " + U.icon("pencil"),
              'class="d-tap"',
            ) +
            "</div>" +
            '<div class="d-stopwatch" data-d-clock>' +
            duration(ms) +
            '</div><div class="d-prog"><i data-d-clock-meter style="width:' +
            Math.min(100, (ms / (d.plankGoal * 1000)) * 100) +
            '%"></i></div>' +
            '<p class="d-quiet" data-d-remain>' +
            (left ? "До цели " + left + " с" : "Цель достигнута") +
            "</p>" +
            U.btn(
              t.started ? "Остановить" : ms ? "Продолжить" : "Начать отсчёт",
              "d-timer-toggle",
              "",
              "primary",
              t.started ? "square" : "play",
            ) +
            (!t.started && ms
              ? U.btn(
                  "Сохранить результат",
                  "d-timer-save",
                  "",
                  "secondary",
                  "check",
                ) +
                U.btn(
                  "Начать заново",
                  "d-timer-reset",
                  "",
                  "ghost",
                  "rotate-ccw",
                )
              : "") +
            (!t.started && !ms
              ? U.btn(
                  "Ввести время вручную",
                  "d-act-form",
                  "plank",
                  "ghost",
                  "pencil",
                )
              : ""),
        ) +
        panel(
          title("Попытки") +
            (log.length
              ? log
                  .slice(0, 8)
                  .map((e) =>
                    line(
                      "d-change-set",
                      e.id,
                      "timer",
                      num(e.value) + " с",
                      titleDate(e.day) + " · " + e.time,
                    ),
                  )
                  .join("")
              : empty("Первая сохранённая попытка появится здесь.")),
        ),
    );
  };
  A["d-timer-toggle"] = () => {
    const t = store().timer;
    if (t.started) {
      t.elapsed = elapsed(t);
      t.started = 0;
      clearInterval(timerHandle);
      timerHandle = 0;
    } else t.started = Date.now();
    U.paint();
  };
  A["d-timer-reset"] = () =>
    U.sheet(
      "Начать отсчёт заново?",
      wrap(
        empty(
          "Сейчас на секундомере " +
            duration(elapsed(store().timer)) +
            ". Эту попытку ещё можно сохранить.",
        ) +
          U.btn(
            "Сбросить отсчёт",
            "d-timer-discard",
            "",
            "danger",
            "rotate-ccw",
          ) +
          U.btn("Вернуться к попытке", "d-cancel", "", "secondary"),
      ),
    );
  A["d-timer-discard"] = () => {
    store().timer = { elapsed: 0, started: 0 };
    U.closeSheet();
    U.paint();
  };
  A["d-timer-save"] = () => {
    const d = store(),
      t = d.timer;
    if (t.started) return;
    const seconds = Math.floor(t.elapsed / 1000);
    if (seconds < 1) {
      U.notify("Для записи нужна хотя бы одна секунда");
      return;
    }
    d.entries.push({
      id: uid(),
      kind: "plank",
      time: clock(),
      value: seconds,
      day: d.activityDay,
      variant: "",
    });
    const g = d.plankGoal;
    raiseGoal(seconds);
    d.timer = { elapsed: 0, started: 0 };
    U.paint();
    U.notify(
      g !== d.plankGoal
        ? "Результат сохранён. Следующая цель " + d.plankGoal + " с"
        : "Результат сохранён · " + seconds + " с",
    );
  };
  A["d-plank-goal"] = () =>
    U.sheet(
      "Цель планки",
      wrap(
        numberField(
          "Время ровной планки, секунд",
          "goal",
          store().plankGoal,
          1,
          1,
          86400,
        ) +
          empty(
            "После сохранённой попытки с достигнутой целью появится следующая ступень.",
          ) +
          errorArea() +
          U.btn("Сохранить цель", "d-plank-goal-save", "", "primary", "check"),
      ),
    );
  A["d-plank-goal-save"] = () => {
    const value = getNum("goal", 1, 86400, true);
    if (!value) {
      formError("Укажите время в секундах.");
      return;
    }
    store().plankGoal = value;
    done("Цель планки обновлена");
  };
  function userSets(w) {
    return (w.sets || []).filter((s) => s.person === (S.profile || "Я"));
  }
  V.stats = function () {
    const d = store(),
      all = workouts(),
      start = rangeStart(d.statsPeriod, today(), ordered(all)[0]?.day),
      ws = all.filter((w) => w.day >= start && w.day <= today()),
      used = Array.from(
        new Set(all.flatMap((w) => userSets(w).map((x) => x.exercise))),
      );
    if (!used.includes(d.exercise) && used.length) d.exercise = used[0];
    const sessions = ws
      .map((w) => ({
        w,
        sets: userSets(w).filter((s) => s.exercise === d.exercise),
      }))
      .filter((x) => x.sets.length);
    const setRows = sessions.flatMap(({ w, sets }) =>
      sets.map((s) => ({ day: w.day, value: s.kg, reps: s.reps, id: w.id })),
    );
    const useReps = setRows.length > 0 && setRows.every((r) => r.value === 0);
    const points = daysOf(
      setRows.map((s) => ({ ...s, value: useReps ? s.reps : s.value })),
      (vs) => Math.max(...vs),
    );
    const unit = useReps ? "повт." : "кг",
      record = points.length ? Math.max(...points.map((p) => p.value)) : null;
    return wrap(
      U.heading("Дневник", "Прогресс", "") +
        chips(
          { week: "7 дней", month: "Месяц", quarter: "3 месяца", all: "Всё" },
          d.statsPeriod,
          "d-stats-period",
        ) +
        '<div class="d-numbers"><div class="d-mini"><span class="d-over">Силовые</span><b>' +
        ws.filter((w) => w.mode !== "morning").length +
        "</b></div>" +
        '<div class="d-mini"><span class="d-over">Утренние</span><b>' +
        ws.filter((w) => w.mode === "morning").length +
        "</b></div></div>" +
        panel(
          '<div class="d-split">' +
            title("Прогресс упражнения") +
            U.btn("Выбрать", "d-choose-ex", "", "ghost", "chevron-down") +
            "</div>" +
            "<div><b>" +
            E(d.exercise) +
            '</b><p class="d-quiet">' +
            (useReps
              ? "Лучший результат в повторениях"
              : "Наибольший рабочий вес") +
            " за тренировочный день</p></div>" +
            (record !== null
              ? '<div class="d-big">' +
                num(record) +
                '<span class="d-unit"> ' +
                unit +
                "</span></div>"
              : "") +
            graph(points, start, today(), unit, d.exercise) +
            (points.length > 1
              ? empty(
                  "От " +
                    num(points[0].value) +
                    " до " +
                    num(points[points.length - 1].value) +
                    " " +
                    unit +
                    " между " +
                    dd(points[0].day) +
                    " и " +
                    dd(points[points.length - 1].day) +
                    ".",
                )
              : ""),
        ) +
        panel(
          title("История упражнения") +
            (sessions.length
              ? sessions
                  .map(({ w, sets }) => {
                    const top = sets.reduce((a, b) =>
                      (
                        useReps
                          ? b.reps > a.reps
                          : b.kg > a.kg || (b.kg === a.kg && b.reps > a.reps)
                      )
                        ? b
                        : a,
                    );
                    return line(
                      "w-history",
                      w.id,
                      "dumbbell",
                      w.title || w.name,
                      titleDate(w.day),
                      useReps
                        ? top.reps + " повт."
                        : num(top.kg) + " × " + top.reps,
                    );
                  })
                  .join("")
              : empty("Сохранённые подходы появятся здесь.")),
        ),
    );
  };
  A["d-stats-period"] = (v) => {
    store().statsPeriod = v;
    U.paint();
  };
  A["d-choose-ex"] = () => {
    const names = Array.from(
      new Set(workouts().flatMap((w) => userSets(w).map((s) => s.exercise))),
    );
    U.sheet(
      "Упражнение для сравнения",
      wrap(
        names.length
          ? panel(
              names
                .map((s) =>
                  line(
                    "d-set-ex",
                    s,
                    "dumbbell",
                    s,
                    "",
                    s === store().exercise ? "Выбрано" : "›",
                  ),
                )
                .join(""),
            )
          : empty("Пока нет сохранённых упражнений."),
      ),
    );
  };
  A["d-set-ex"] = (name) => {
    store().exercise = name;
    U.closeSheet();
    U.paint();
  };
})(window.FitUI);

// Shared navigation for the offline design prototype. All account and network states are simulated.
(function () {
  "use strict";
  const root = document.getElementById("fitdiary-studio");
  const esc = (x) =>
    String(x ?? "").replace(
      /[&<>"']/g,
      (c) =>
        ({
          "&": "&amp;",
          "<": "&lt;",
          ">": "&gt;",
          '"': "&quot;",
          "'": "&#39;",
        })[c],
    );
  const groups = [
    [
      "Сегодня",
      [
        ["today", "Сегодня"],
        ["activity", "Домашние подходы"],
        ["plank", "Секундомер планки"],
        ["walk", "Ходьба на дорожке"],
      ],
    ],
    [
      "Программы и зал",
      [
        ["programs", "Мои программы"],
        ["inbox", "Входящие планы"],
        ["program", "Карточка программы"],
        ["editor", "Редактор программы"],
        ["schedule", "Расписание"],
        ["people", "Выбор участников"],
        ["workout", "Занятие"],
        ["exercise", "Запись подхода"],
        ["catalog", "Упражнения"],
        ["replace", "Замена упражнения"],
        ["guide", "Техника и тренажёр"],
      ],
    ],
    [
      "Питание",
      [
        ["food", "Дневник питания"],
        ["meal", "Запись еды"],
        ["nutrition-goals", "Цели питания"],
        ["nutrition-estimate", "Оценка питания"],
      ],
    ],
    [
      "Дневник",
      [
        ["journal", "Календарь и лента"],
        ["body", "Вес и замеры"],
        ["stats", "Прогресс в зале"],
        ["history-detail", "Завершённое занятие"],
      ],
    ],
    [
      "Профиль и сервис",
      [
        ["account", "Профиль"],
        ["profiles", "Участники дневника"],
        ["connection", "Вход в аккаунт"],
        ["sync", "Синхронизация"],
        ["reports", "Разборы"],
        ["estimate-source", "Источник оценок питания"],
        ["backup", "Копия и экспорт"],
        ["updates", "Обновление приложения"],
      ],
    ],
  ];

  const tabs = [
    ["today", "Сегодня", "sun"],
    ["programs", "Программы", "layers"],
    ["food", "Питание", "utensils"],
    ["journal", "Дневник", "book-open"],
  ];
  const clone = (o) => JSON.parse(JSON.stringify(o));
  const S = {
    todayDate: "2026-12-07",
    profile: "Я",
    participant: "Я",
    network: "online",
    activeParticipants: ["Я", "Саша", "Миша"],
    mode: "solo",
    hasWorkout: false,
    activeProgram: "Силовая A",
    programs: ["Силовая A", "Силовая B", "Силовая C"],
    scheduleWeek: { Пн: "Силовая A", Ср: "Силовая B", Пт: "Силовая C" },
    inboxReady: false,
    inboxAccepted: false,
    weekday: 0,
  };
  let route = "today",
    stack = [],
    savedFocus = null,
    toastTimer,
    syncTimer,
    hasStarted = false,
    rememberedProfiles = Object.create(null),
    baseState,
    people = ["Я", "Саша", "Миша"],
    archived = [];
  S.signedIn = true;
  const net = {
    kind: "online",
    automatic: true,
    phase: "idle",
    time: "",
    attempt: 0,
  };
  const $ = (s) => root.querySelector(s);
  const U = (window.FitUI = {
    state: S,
    views: {},
    actions: {},
    root,
    groups,
    esc,
    current: () => route,
  });
  U.profileNames = () => people.slice();
  U.archivedNames = () => archived.slice();
  const allowedName = (n) =>
    typeof n === "string" &&
    n.trim() === n &&
    n.length > 0 &&
    n.length <= 28 &&
    !(n in Object.prototype);
  U.renameProfile = (old, next) => {
    if (
      old === "Я" ||
      !people.includes(old) ||
      !allowedName(next) ||
      [...people, ...archived].includes(next)
    )
      return false;
    people = people.map((p) => (p === old ? next : p));
    if (rememberedProfiles[old]) {
      rememberedProfiles[next] = rememberedProfiles[old];
      delete rememberedProfiles[old];
    }
    for (const s of [S, ...Object.values(rememberedProfiles)]) {
      if (s.profile === old) s.profile = next;
      if (s.participant === old) s.participant = next;
      if (s.fdNutrition?.[old]) {
        s.fdNutrition[next] = s.fdNutrition[old];
        delete s.fdNutrition[old];
      }
      if (s.activeParticipants)
        s.activeParticipants = s.activeParticipants.map((p) =>
          p === old ? next : p,
        );
      if (s.gym?.people)
        s.gym.people = s.gym.people.map((p) => (p === old ? next : p));
    }
    return true;
  };
  U.archiveProfile = (n) => {
    if (
      n === "Я" ||
      n === S.profile ||
      !people.includes(n) ||
      (S.hasWorkout && S.activeParticipants.includes(n))
    )
      return false;
    people = people.filter((p) => p !== n);
    archived.push(n);
    return true;
  };
  U.restoreProfile = (n) => {
    if (!archived.includes(n)) return false;
    archived = archived.filter((p) => p !== n);
    people.push(n);
    return true;
  };
  U.captureDemoDiary = () =>
    clone({ current: S, remembered: rememberedProfiles, people, archived });
  U.restoreDemoDiary = (snap) => {
    if (
      !snap?.current ||
      !Array.isArray(snap.people) ||
      !snap.people.includes("Я") ||
      !snap.people.includes(snap.current.profile)
    )
      return false;
    const d = clone(snap),
      session = S.signedIn;
    people = d.people;
    archived = d.archived || [];
    rememberedProfiles = Object.assign(Object.create(null), d.remembered);
    for (const k of Object.keys(S)) delete S[k];
    Object.assign(S, d.current, { signedIn: session, network: net.kind });
    if (!session) S.inboxReady = false;
    check();
    return true;
  };
  U.icon = (name) => {
    const shape = window.FitIcons?.[name];
    return shape
      ? '<svg class="ico" viewBox="0 0 24 24" aria-hidden="true">' +
          shape +
          "</svg>"
      : '<span class="icofallback" aria-hidden="true">·</span>';
  };
  U.workoutArt = window.FitArt || {};
  U.btn = (label, action, value = "", kind = "primary", icon = "") =>
    '<button type="button" class="' +
    esc(kind) +
    '" data-action="' +
    esc(action) +
    '" data-value="' +
    esc(value) +
    '">' +
    (icon ? U.icon(icon) : "") +
    esc(label) +
    "</button>";
  U.link = (label, screen, icon = "arrow-right", detail = "") =>
    '<button type="button" class="rowlink" data-go="' +
    esc(screen) +
    '">' +
    U.icon(icon) +
    "<span>" +
    esc(label) +
    (detail ? "<small>" + esc(detail) + "</small>" : "") +
    "</span>" +
    U.icon("chevron-right") +
    "</button>";
  U.heading = (kicker, title, subtitle = "") =>
    '<div class="page-heading">' +
    (kicker ? '<span class="eyebrow">' + esc(kicker) + "</span>" : "") +
    "<h1>" +
    esc(title) +
    "</h1>" +
    (subtitle ? "<p>" + esc(subtitle) + "</p>" : "") +
    "</div>";
  U.notify = (msg) => {
    const t = $(".toast");
    t.textContent = msg;
    t.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => (t.hidden = true), 2300);
  };
  U.closeSheet = () => {
    const layer = $(".sheet-layer");
    if (layer.hidden) return;
    layer.hidden = true;
    layer.innerHTML = "";
    $(".screen").inert = false;
    $(".appbar").inert = false;
    $(".tabbar").inert = false;
    if (savedFocus?.isConnected) savedFocus.focus({ preventScroll: true });
    savedFocus = null;
  };
  U.sheet = (title, html) => {
    const layer = $(".sheet-layer");
    if (layer.hidden) savedFocus = document.activeElement;
    layer.hidden = false;
    $(".screen").inert = true;
    $(".appbar").inert = true;
    $(".tabbar").inert = true;
    layer.innerHTML =
      '<section class="sheet-box" role="dialog" aria-modal="true" aria-label="' +
      esc(title) +
      '"><header class="sheet-head"><h2>' +
      esc(title) +
      '</h2><button type="button" aria-label="Закрыть" data-action="close-sheet">' +
      U.icon("x") +
      "</button></header>" +
      html +
      "</section>";
    layer.querySelector("button").focus({ preventScroll: true });
  };
  const activeTab = () =>
    tabs.find((t) => t[0] === route)?.[0] ||
    (["activity", "plank", "walk"].includes(route)
      ? "today"
      : groups[1][1].some(([id]) => id === route)
        ? "programs"
        : groups[2][1].some(([id]) => id === route)
          ? "food"
          : groups[3][1].some(([id]) => id === route)
            ? "journal"
            : "");
  U.paint = () => {
    if (!hasStarted) return;
    const tab = activeTab(),
      nested = !tabs.some((t) => t[0] === route);
    $(".appbar").innerHTML =
      (nested
        ? '<button class="iconbut" data-action="back" aria-label="Назад">' +
          U.icon("arrow-left") +
          "</button>"
        : '<span class="app-brand"><span class="brand-swash" aria-hidden="true">f.</span>FitDiary</span>') +
      '<div class="appbar-right"><button class="iconbut" data-go="sync" aria-label="Состояние синхронизации">' +
      U.icon(
        net.phase === "busy"
          ? "refresh-cw"
          : net.phase === "dns" || net.phase === "offline"
            ? "cloud-off"
            : "cloud",
      ) +
      ((S.inboxReady && !S.inboxAccepted) ||
      ["dns", "offline"].includes(net.phase)
        ? '<span class="statusdot ' +
          (["dns", "offline"].includes(net.phase) ? "bad" : "") +
          '"></span>'
        : "") +
      '</button><button class="avatar" data-go="account" aria-label="Профиль ' +
      esc(S.profile) +
      '">' +
      esc(S.profile.slice(0, 1)) +
      "</button></div>";
    $(".tabbar").innerHTML = tabs
      .map(
        ([id, name, i]) =>
          '<button data-action="tab" data-value="' +
          id +
          '" class="' +
          (tab === id ? "active" : "") +
          '" ' +
          (tab === id ? 'aria-current="page"' : "") +
          ">" +
          U.icon(i) +
          "<span>" +
          name +
          "</span></button>",
      )
      .join("");
    $(".rail-routes").innerHTML = [
      ...tabs,
      ["body", "Вес и замеры", "scale"],
      ["account", "Профиль", "user-round"],
    ]
      .map(
        ([id, name, i]) =>
          '<button data-go="' +
          id +
          '" class="' +
          (id === route ? "active" : "") +
          '">' +
          U.icon(i) +
          name +
          "</button>",
      )
      .join("");
    $(".screen").innerHTML = U.views[route]();
  };
  function move(id, push = true) {
    if (!U.views[id]) {
      U.notify("Этот экран недоступен");
      return;
    }
    if (push && id !== route)
      stack.push({ id: route, y: $(".screen").scrollTop });
    U.closeSheet();
    const previous = route;
    route = id;
    if (previous !== id)
      root.dispatchEvent(
        new CustomEvent("fit-route", { detail: { from: previous, to: id } }),
      );
    U.paint();
    $(".screen").scrollTop = 0;
  }
  U.go = (id) => move(id);
  U.back = () => {
    if (!$(".sheet-layer").hidden) {
      U.closeSheet();
      return;
    }
    const last = stack.pop();
    move(last?.id || "today", false);
    if (last) $(".screen").scrollTop = last.y;
  };
  U.actions["close-sheet"] = U.closeSheet;
  U.actions.back = U.back;
  U.actions.tab = (id) => {
    stack = [];
    move(id, false);
  };
  U.actions.map = () =>
    U.sheet(
      "Все экраны",
      '<div class="atlas-list">' +
        groups
          .map(
            ([group, pages]) =>
              "<details " +
              (pages.some(([id]) => id === route) ? "open" : "") +
              "><summary>" +
              esc(group) +
              "</summary>" +
              pages
                .map(([id, label]) => U.link(label, id, "arrow-up-right"))
                .join("") +
              "</details>",
          )
          .join("") +
        "<details><summary>Проверить состояния</summary>" +
        [
          ["voice", "Демо записи голоса"],
          ["dns", "Ошибка связи"],
          ["sync", "Получение плана"],
          ["group", "Тренировка втроём"],
        ]
          .map(([id, name]) => U.btn(name, "scenario", id, "secondary"))
          .join("") +
        "</details></div>",
    );
  function refreshAffected() {
    if (
      ["today", "inbox", "sync", "account", "programs"].includes(route) &&
      $(".sheet-layer").hidden
    )
      U.paint();
  }
  function localClock() {
    return new Date().toLocaleTimeString("ru-RU", {
      hour: "2-digit",
      minute: "2-digit",
    });
  }
  function eligible() {
    return S.profile === "Я";
  }
  function check(manual = false) {
    clearTimeout(syncTimer);
    net.attempt++;
    S.network = net.kind;
    if (!S.signedIn) {
      net.phase = "signedout";
      refreshAffected();
      return;
    }
    if (!net.automatic && !manual) {
      net.phase = "paused";
      refreshAffected();
      return;
    }
    if (net.kind === "offline" || net.kind === "wifi") {
      net.phase = net.kind;
      refreshAffected();
      return;
    }
    net.phase = "busy";
    refreshAffected();
    const attempt = net.attempt;
    syncTimer = setTimeout(() => {
      if (attempt !== net.attempt) return;
      if (net.kind === "dns") {
        net.phase = "dns";
      } else {
        net.phase = "ok";
        net.time = localClock();
        if (eligible()) S.inboxReady = true;
        else if (rememberedProfiles["Я"])
          rememberedProfiles["Я"].inboxReady = true;
      }
      refreshAffected();
    }, 1650);
  }
  function netStatus() {
    return {
      signedout: ["Аккаунт не подключён", "user-round"],
      busy: ["Ищем новые планы…", "refresh-cw"],
      dns: ["Не удалось найти сервер", "cloud-alert"],
      offline: ["Нет интернета", "wifi-off"],
      wifi: ["Ожидаем Wi-Fi", "wifi"],
      paused: ["Автообновление выключено", "pause"],
      ok: ["Проверено в " + net.time, "circle-check"],
      idle: ["Ожидаем подключения", "cloud"],
    }[net.phase];
  }
  function netDetail() {
    return {
      signedout: "Подключи аккаунт для автоматической доставки новых программ.",
      busy: "Проверяем входящие программы.",
      dns: "Не удалось определить адрес сервера. Сохранённые программы доступны. Повторим при восстановлении связи.",
      offline:
        "Можно тренироваться по сохранённым программам. Проверим новые при подключении.",
      wifi: "Включён режим «Только Wi-Fi». Проверка продолжится при подключении к Wi-Fi.",
      paused: "Проверка доступна вручную.",
      ok: "Новые программы появляются здесь автоматически.",
      idle: "Подготовка синхронизации.",
    }[net.phase];
  }
  function notice() {
    const unread = eligible() && S.inboxReady && !S.inboxAccepted;
    const [text, ic] = netStatus();
    const bad = ["dns", "offline", "wifi"].includes(net.phase);
    return (
      '<button class="notice ' +
      (bad ? "warn " : "") +
      (net.phase === "busy" ? "processing" : "") +
      '" data-go="' +
      (net.phase === "signedout"
        ? "connection"
        : bad || net.phase === "paused" || route === "inbox"
          ? "sync"
          : "inbox") +
      '">' +
      U.icon(!bad && unread ? "inbox" : ic) +
      "<span>" +
      esc(
        bad || net.phase === "busy"
          ? text
          : unread
            ? "Новый план из аккаунта"
            : text,
      ) +
      "</span>" +
      U.icon("chevron-right") +
      (net.phase === "busy"
        ? '<span class="meter" role="progressbar" aria-label="Проверка планов"></span>'
        : "") +
      "</button>"
    );
  }
  U.syncNotice = notice;
  U.actions.check = () => check(true);
  U.actions["set-session"] = (v) => {
    const on = v === "on";
    S.signedIn = on;
    if (!on) {
      S.inboxReady = false;
      for (const record of Object.values(rememberedProfiles))
        record.inboxReady = false;
    }
    U.closeSheet();
    check();
    U.paint();
  };
  U.actions["network-state"] = (val) => {
    net.kind = val;
    S.network = val;
    U.closeSheet();
    check();
    if (!["today", "inbox", "sync", "account", "programs"].includes(route))
      U.paint();
  };
  U.actions["choose-network"] = () =>
    U.sheet(
      "Условия демопроверки",
      '<div class="stack">' +
        [
          ["online", "Интернет доступен"],
          ["offline", "Нет сети"],
          ["dns", "Адрес не определяется"],
          ["wifi", "Ожидание Wi-Fi"],
        ]
          .map(([v, l]) =>
            U.btn(
              l,
              "network-state",
              v,
              net.kind === v ? "primary" : "secondary",
            ),
          )
          .join("") +
        "</div>",
    );
  U.actions.auto = () => {
    net.automatic = !net.automatic;
    check();
  };
  U.actions.scenario = (which) => {
    U.closeSheet();
    if (which === "voice") {
      U.actions["food-new"]("voice");
      return;
    }
    if (which === "group") {
      U.actions.start("group");
      return;
    }
    if (which === "sync" || which === "dns") {
      net.kind = which === "dns" ? "dns" : "online";
      net.automatic = true;
      U.go(which === "dns" ? "sync" : "inbox");
      check();
    }
  };
  U.actions["accept-inbox"] = () => {
    if (!S.signedIn || !eligible() || !S.inboxReady) return;
    if (!S.programs.includes("Сила · декабрь"))
      S.programs.push("Сила · декабрь");
    S.inboxAccepted = true;
    U.paint();
    U.notify("План добавлен в «Программы»");
  };
  U.views.inbox = () => {
    const present = S.signedIn && eligible() && S.inboxReady;
    return (
      U.heading(
        "Программы",
        "Входящие планы",
        "Полученные программы можно сохранить одним нажатием.",
      ) +
      '<div class="stack">' +
      notice() +
      (present
        ? '<article class="panel stack"><div class="between"><span class="eyebrow">Из аккаунта · 7 декабря</span><span class="tag">' +
          (S.inboxAccepted ? "Добавлен" : "Новый") +
          '</span></div><h2>Сила · декабрь</h2><p class="minor">Силовая тренировка · профиль «Я»</p><div class="list"><div class="entry">Жим штанги лёжа</div><div class="entry">Тяга верхнего блока</div><div class="entry">Жим ногами</div></div>' +
          (S.inboxAccepted
            ? U.btn(
                "Начать по программе",
                "start",
                "Сила · декабрь",
                "primary",
                "play",
              )
            : U.btn(
                "Добавить в мои программы",
                "accept-inbox",
                "",
                "primary",
                "plus",
              )) +
          "</article>"
        : '<div class="panel"><h3>' +
          (!eligible()
            ? "Для этого профиля планов пока нет"
            : net.phase === "busy"
              ? "Проверяем поступления"
              : "Пока нет полученных планов") +
          '</h3><p class="minor">Сохранённые тренировки доступны во вкладке «Программы».</p></div>') +
      U.link("Состояние синхронизации", "sync", "cloud") +
      "</div>"
    );
  };
  U.views.sync = () => {
    const [label, icon] = netStatus();
    const bad = ["dns", "offline", "wifi"].includes(net.phase);
    return (
      U.heading("Аккаунт", "Синхронизация") +
      '<div class="stack"><div class="panel stack status-card ' +
      (bad ? "warn" : "") +
      '" role="status" aria-live="polite"><div class="row">' +
      U.icon(icon) +
      "<strong>" +
      esc(label) +
      "</strong></div>" +
      (net.phase === "busy"
        ? '<div class="meter" role="progressbar" aria-label="Идёт проверка сервера"></div>'
        : "") +
      '<p class="help">' +
      netDetail() +
      "</p>" +
      (net.phase === "signedout"
        ? U.link("Подключить аккаунт", "connection", "user-round")
        : net.phase === "busy"
          ? ""
          : U.btn("Проверить сейчас", "check", "", "secondary", "refresh-cw")) +
      '</div><div class="panel stack"><div class="between"><strong>Автообновление планов</strong>' +
      U.btn(
        net.automatic ? "Включено" : "Выключено",
        "auto",
        "",
        "chip " + (net.automatic ? "selected" : ""),
      ) +
      "</div><small>При открытии дневника и после восстановления связи.</small></div>" +
      U.link("Входящие планы", "inbox", "inbox") +
      U.link("Разборы дневника", "reports", "message-square") +
      U.btn(
        "Условия демопроверки",
        "choose-network",
        "",
        "ghost",
        "sliders-horizontal",
      ) +
      "</div>"
    );
  };
  U.views.today = () => {
    const days = ["Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"],
      i = S.weekday || 0,
      plan = S.scheduleWeek?.[days[i]],
      summary = U.diarySummary?.();
    const title = S.hasWorkout ? "Занятие идёт" : plan || "Свободный день";
    const done = S.hasWorkout;
    const art = U.workoutArt.barbell_bench_press;
    return (
      U.heading(
        i === 0 ? "Понедельник, 7 декабря" : "Расписание недели",
        i === 0 ? "Сегодня" : days[i] + ", " + (7 + i) + " декабря",
      ) +
      '<div class="weekstrip" aria-label="Расписание на неделю">' +
      days
        .map(
          (d, n) =>
            '<button type="button" aria-pressed="' +
            (i === n) +
            '" class="' +
            (i === n ? "sel " : "") +
            (S.scheduleWeek?.[d] ? "" : "rest") +
            '" data-action="pick-day" data-value="' +
            n +
            '"><small>' +
            d +
            "</small>" +
            (7 + n) +
            "<i></i></button>",
        )
        .join("") +
      '</div><div class="stack"><div class="hero"><span class="eyebrow">' +
      (done ? "Текущее занятие" : "Твой план") +
      "</span><h2>" +
      esc(title) +
      "</h2><p>" +
      esc(
        done
          ? S.activeProgram
          : plan
            ? U.programSummary(plan)
            : "Ходьба или домашние подходы",
      ) +
      "</p>" +
      (art ? '<img class="hero-art" src="' + art + '" alt="">' : "") +
      (done
        ? U.btn("Продолжить тренировку", "resume", "", "primary", "play")
        : plan
          ? U.btn("Начать по программе", "start", plan, "primary", "play")
          : U.btn(
              "Начать утреннюю ходьбу",
              "start",
              "morning",
              "primary",
              "footprints",
            )) +
      "</div>" +
      notice() +
      '<div class="between"><h2 class="sectiontitle">Быстрая запись</h2></div><div class="quick-grid"><button class="quick" data-action="food-new" data-value="voice">' +
      U.icon("mic") +
      'Еда голосом<small>Запись и расшифровка</small></button><button class="quick" data-go="activity">' +
      U.icon("activity") +
      "Домашний подход<small>" +
      esc(
        summary
          ? summary.pushups + " / " + summary.pushGoal + " отжиманий"
          : "Турник, отжимания, планка",
      ) +
      '</small></button></div><div class="quick-entry"><button data-action="start" data-value="group">' +
      U.icon("users") +
      'Вместе</button><button data-action="start" data-value="morning">' +
      U.icon("footprints") +
      'Утренний зал</button><button data-action="start" data-value="free">' +
      U.icon("plus") +
      "Без программы</button></div>" +
      U.link("Расписание тренировок", "schedule", "calendar-days") +
      "</div>"
    );
  };
  U.actions["pick-day"] = (v) => {
    S.weekday = Number(v);
    U.paint();
  };
  U.actions.resume = () => U.go("workout");
  U.actions["open-profiles"] = () => U.go("profiles");
  U.actions["new-profile"] = () =>
    U.sheet(
      "Новый участник",
      '<div class="stack"><label class="field">Имя<input id="fd-person-name" maxlength="28" autocomplete="off"></label>' +
        U.btn("Добавить", "save-profile") +
        "</div>",
    );
  U.actions["save-profile"] = () => {
    const n = $("#fd-person-name").value.trim();
    if (!allowedName(n) || people.includes(n) || archived.includes(n))
      return U.notify("Укажи новое имя");
    people.push(n);
    U.closeSheet();
    U.paint();
    U.notify("Участник добавлен");
  };
  U.actions["set-profile"] = (n) => {
    if (!people.includes(n)) return;
    if (n !== S.profile) {
      const session = S.signedIn;
      rememberedProfiles[S.profile] = clone(S);
      const next = clone(rememberedProfiles[n] || baseState);
      for (const key of Object.keys(S)) delete S[key];
      Object.assign(S, next, {
        profile: n,
        network: net.kind,
        signedIn: session,
      });
      if (!rememberedProfiles[n]) S.participant = n;
      root.dispatchEvent(new CustomEvent("fit-profile"));
    }
    stack = [];
    move("today", false);
    check();
  };
  root.addEventListener("click", (e) => {
    const el = e.target.closest("[data-action],[data-go]");
    if (!el) {
      if (e.target === $(".sheet-layer")) U.closeSheet();
      return;
    }
    if (el.disabled || !root.contains(el)) return;
    if (el.dataset.action) {
      const fn = U.actions[el.dataset.action];
      if (fn) fn(el.dataset.value ?? "", el);
    } else U.go(el.dataset.go);
  });
  root.addEventListener("keydown", (e) => {
    if (e.key === "Escape") {
      U.back();
      e.preventDefault();
    }
    if (e.key === "Tab" && !$(".sheet-layer").hidden) {
      const nodes = Array.from(
        $(".sheet-box").querySelectorAll(
          "button:not([disabled]),input,select,textarea,summary,a[href]",
        ),
      ).filter((n) => n.offsetParent !== null);
      if (!nodes.length) return;
      if (e.shiftKey && document.activeElement === nodes[0]) {
        e.preventDefault();
        nodes.at(-1).focus();
      } else if (!e.shiftKey && document.activeElement === nodes.at(-1)) {
        e.preventDefault();
        nodes[0].focus();
      }
    }
  });
  // Deep links let the visual atlas open the same state that its thumbnail depicts.
  U.openPreview = (id) => {
    if (!id) return;
    if (id === "demo-busy" || id === "demo-dns") {
      U.actions.scenario(id === "demo-dns" ? "dns" : "sync");
      return;
    }
    if (["demo-voice", "demo-transcribing", "demo-transcript"].includes(id)) {
      U.actions["food-new"]("voice");
      if (id !== "demo-voice") {
        U.actions["food-stop"]();
        U.actions["food-set-method"]("offline");
        U.actions["food-transcribe"]();
      }
      return;
    }
    if (id === "exercise") {
      U.actions.start("group");
      U.actions["w-group-start"]();
      U.actions["w-exercise"]("bench");
      return;
    }
    if (id === "workout") {
      U.actions.start("Силовая A");
      return;
    }
    if (id === "walk") {
      U.actions.start("morning");
      U.go("walk");
      return;
    }
    if (U.views[id]) U.go(id);
  };
  U.init = () => {
    baseState = clone(S);
    hasStarted = true;
    U.paint();
    check();
    setInterval(() => {
      if (
        root.isConnected &&
        document.visibilityState === "visible" &&
        net.automatic &&
        S.signedIn &&
        net.kind === "online" &&
        net.phase !== "busy"
      )
        check();
    }, 60000);
    document.addEventListener("visibilitychange", () => {
      if (document.visibilityState === "visible" && net.automatic) check();
    });
    if (globalThis.Tweak) {
      const holder = $(".device"),
        opt = { week: true };
      const t = new globalThis.Tweak({
        container: holder,
        onChange: () => root.classList.toggle("hide-week", !opt.week),
      });
      t.addToggle(opt, "week", { label: "Показывать неделю на главной" });
    }
    U.openPreview(location.hash.slice(1));
  };
})();

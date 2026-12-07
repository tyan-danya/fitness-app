(function (U) {
  "use strict";
  const S = U.state,
    V = U.views,
    A = U.actions;
  const TODAY = "2026-12-07";
  const DAYS = ["Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"];
  const PEOPLE = ["Я", "Саша", "Миша"];
  const E = U.esc;
  const self = () => S.profile || "Я";
  const roster = () => [
    ...new Set([self(), ...(U.profileNames?.() || PEOPLE)]),
  ];
  const teamCopies = new Map();
  const exercises = {
    bench: [
      "Жим штанги лёжа",
      "Грудь",
      "Штанга",
      "barbell_bench_press",
      "Горизонтальная скамья со стойками для штанги.",
      "Ляг на скамью, поставь стопы на пол. Сними гриф со стоек, опусти к груди и выжми вверх.",
      45,
      8,
    ],
    legs: [
      "Жим ногами",
      "Ноги",
      "Тренажёр",
      "leg_press",
      "Наклонная платформа с сиденьем и опорой для спины.",
      "Прижми спину к сиденью. Поставь стопы на платформу, согни ноги в удобной амплитуде и плавно выжми платформу.",
      75,
      10,
    ],
    row: [
      "Тяга нижнего блока",
      "Спина",
      "Блок",
      "seated_cable_row",
      "Низкий блок с сиденьем, упорами для стоп и тросом с рукоятью.",
      "Сядь лицом к тросу. С ровным корпусом подтяни рукоять к животу, затем плавно отпусти.",
      35,
      10,
    ],
    curl: [
      "Сгибание ног сидя",
      "Ноги",
      "Тренажёр",
      "seated_leg_curl",
      "Сиденье с верхним фиксатором бёдер и подвижным валиком у голеней.",
      "Совмести колени с осью вращения. Согни ноги, опуская валик, затем вернись в исходное положение.",
      30,
      12,
    ],
    lat: [
      "Тяга верхнего блока",
      "Спина",
      "Блок",
      "lat_pulldown",
      "Вертикальная стойка с верхним тросом, сиденьем и упорами для бёдер.",
      "Закрепи бёдра под валиками и тяни рукоять перед собой к верху груди. Плавно верни её вверх.",
      40,
      10,
    ],
    triceps: [
      "Разгибание рук на блоке",
      "Трицепс",
      "Блок",
      "triceps_pushdown",
      "Верхний блок с канатом или короткой рукоятью.",
      "Встань лицом к блоку. Держи локти у боков, разогни руки и плавно верни рукоять вверх.",
      15,
      12,
    ],
    pull: [
      "Подтягивания",
      "Спина",
      "Турник",
      "pullup",
      "Неподвижная горизонтальная перекладина.",
      "Повисни на перекладине. Подтянись без раскачивания и опустись контролируемо.",
      0,
      4,
    ],
    raise: [
      "Махи гантелями в стороны",
      "Плечи",
      "Гантели",
      "lateral_raise",
      "Пара гантелей и свободное место для разведения рук.",
      "Слегка согни локти и подними руки в стороны в комфортной амплитуде. Опусти гантели под контролем.",
      6,
      12,
    ],
    biceps: [
      "Сгибание рук с гантелями",
      "Бицепс",
      "Гантели",
      "dumbbell_curl",
      "Пара свободных гантелей. В этом примере записан вес одной гантели.",
      "Держи локти у корпуса. Согни руки, затем плавно опусти гантели.",
      10,
      10,
    ],
  };
  const base = {
    "Силовая A": ["bench", "legs", "row", "triceps"],
    "Силовая B": ["lat", "curl", "raise", "biceps"],
    "Силовая C": ["legs", "pull", "bench", "curl"],
    "Сила · декабрь": ["bench", "lat", "legs"],
  };
  function sample(id, day, kg) {
    const sets = [{ person: "Я", exercise: exercises.bench[0], kg, reps: 8 }];
    if (id === "wk-demo")
      sets.push(
        { person: "Я", exercise: exercises.row[0], kg: 35, reps: 10 },
        { person: "Я", exercise: exercises.legs[0], kg: 75, reps: 10 },
      );
    return {
      id,
      title: "Силовая A",
      day,
      mode: "solo",
      participants: ["Я"],
      sets,
      walks: [],
    };
  }
  function ready() {
    S.programs ||= ["Силовая A", "Силовая B", "Силовая C"];
    S.activeProgram ||= S.programs[0];
    S.participant ||= "Я";
    S.scheduleWeek ||= { Пн: "Силовая A", Ср: "Силовая B", Пт: "Силовая C" };
    S.workoutHistory ||=
      self() === "Я"
        ? [
            sample("wk-demo", "2026-12-06", 45),
            sample("wk-prev", "2026-11-30", 42.5),
            sample("wk-first", "2026-11-23", 40),
          ]
        : [];
    S.gym ||= {
      routines: {},
      order: [...base["Силовая A"]],
      exercise: "bench",
      sets: [],
      walks: [],
      drafts: {},
      people: roster(),
      chosenDay: "Пн",
      query: "",
      filter: "Все",
      historyId: "wk-demo",
      guide: "bench",
      editor: null,
    };
    S.gym.received ||= [];
    for (const w of teamCopies.get(self()) || []) {
      if (!S.gym.received.includes(w.id)) {
        S.gym.received.push(w.id);
        S.workoutHistory.unshift(JSON.parse(JSON.stringify(w)));
      }
    }
    return S.gym;
  }
  U.workoutReady = ready;
  const ex = (id) => exercises[id] || exercises.bench;
  const initialIds = (title) => [
    ...(ready().routines[title] || base[title] || base["Силовая A"]),
  ];
  U.programSummary = (name) => {
    if (name === "Утреннее занятие") return "Дорожка и лёгкая разминка";
    if (name === "Свободная тренировка") return "Упражнения на твой выбор";
    const ids = ready().routines[name] || base[name];
    if (!ids?.length) return "";
    const count = ids.length;
    const ending =
      count % 10 === 1 && count % 100 !== 11
        ? "упражнение"
        : count % 10 >= 2 &&
            count % 10 <= 4 &&
            (count % 100 < 12 || count % 100 > 14)
          ? "упражнения"
          : "упражнений";
    const groups = [...new Set(ids.map((id) => ex(id)[1].toLowerCase()))].slice(
      0,
      2,
    );
    return count + " " + ending + " · " + groups.join(", ");
  };
  const field = (label, id, value, unit = "", type = "number", extra = "") =>
    `<label class="field"><span>${E(label)}</span><input id="${id}" type="${type}" value="${E(String(value))}" ${extra}>${unit ? `<small>${E(unit)}</small>` : ""}</label>`;
  const val = (id) => U.root.querySelector("#" + id)?.value ?? "";
  const num = (id) => {
    const raw = val(id).trim().replace(",", ".");
    return raw === "" ? NaN : Number(raw);
  };
  const f = (n) =>
    Number(n).toLocaleString("ru-RU", { maximumFractionDigits: 2 });
  const date = (iso) =>
    new Date(iso + "T12:00:00").toLocaleDateString("ru-RU", {
      day: "numeric",
      month: "long",
    });
  const b = (label, a, v = "", kind = "secondary", icon = "") =>
    U.btn(label, a, v, kind, icon);
  const title = (k, h, sub = "") => U.heading(k, h, sub);
  const cap = (text) => `<h3 class="sectiontitle">${E(text)}</h3>`;
  const chip = (label, a, v, on) =>
    `<button type="button" class="chip ${on ? "selected" : ""}" aria-pressed="${on ? "true" : "false"}" data-action="${a}" data-value="${E(v)}">${E(label)}</button>`;
  const item = (h, sub, a, v, ic = "chevron-right") =>
    `<button class="rowlink" type="button" data-action="${a}" data-value="${E(v)}"><span style="flex:1;min-width:0"><strong>${E(h)}</strong>${sub ? `<small style="display:block">${E(sub)}</small>` : ""}</span>${U.icon(ic)}</button>`;
  const panel = (body) => `<div class="panel stack">${body}</div>`;
  const selectedProgram = () =>
    ready().viewProgram || S.activeProgram || S.programs[0];
  const group = () =>
    S.mode === "group" ||
    (S.mode === "morning" && (S.activeParticipants || []).length > 1);
  const activePeople = () =>
    group()
      ? S.activeParticipants?.length
        ? S.activeParticipants
        : roster()
      : [self()];
  const who = () => (group() ? S.participant || activePeople()[0] : self());
  const order = () => {
    const d = ready();
    if (!group()) return d.order;
    d.byPerson ||= {};
    return (d.byPerson[who()] ||= [...d.order]);
  };
  const statusOf = (id) => ready().sessionMarks?.[draftKey(who(), id)] || "";
  const markName = (mark) =>
    mark === "done" ? "Выполнено" : mark === "skip" ? "Пропущено" : "";
  const pref = (id) =>
    ready().preferences?.[draftKey(S.hasWorkout ? who() : self(), id)] || "";
  const bodyweight = (id) => id === "pull" || ex(id)[2] === "Свой вес";
  const prev = (id, p) =>
    S.workoutHistory
      .flatMap((w) => w.sets || [])
      .find((x) => x.person === p && x.exercise === ex(id)[0]);
  const numberLine = (row) =>
    (row.kg > 0 ? f(row.kg) + " кг × " : "") + row.reps + " повт.";
  const target = (id) => "3 подхода · " + ex(id)[7] + " повт.";
  const nextId = () =>
    "w-" +
    Date.now().toString(36) +
    "-" +
    Math.random().toString(36).slice(2, 6);
  function photo(id, large = false) {
    const data = U.workoutArt?.[ex(id)[3]];
    if (!data) return "";
    const image = `<img alt="${E(ex(id)[0])}" src="${E(data)}" style="display:block;max-height:100%;max-width:100%;object-fit:contain">`;
    return `<div style="display:flex;align-items:center;justify-content:center;background:#202b28;border-radius:16px;overflow:hidden;box-sizing:border-box;${large ? "height:190px;width:100%;padding:12px" : "height:88px;width:92px;flex:0 0 92px;padding:7px"}">${image}</div>`;
  }
  function artCredit() {
    return '<small class="minor">Иллюстрация · <a href="https://github.com/bryllim/workout-guide/tree/aac599224bb9780305239607ef98540b7e0ce389" target="_blank" rel="noopener">Greg Priday, Everkinetic / Bryl Lim, Workout Guide</a> · <a href="https://creativecommons.org/licenses/by-sa/4.0/" target="_blank" rel="noopener">CC BY-SA 4.0</a></small>';
  }
  function members(a = "w-who") {
    return group()
      ? `<div class="stack"><div class="eyebrow">Участник подхода</div><div class="chips">${activePeople()
          .map((p) => chip(p, a, p, p === who()))
          .join("")}</div></div>`
      : "";
  }
  function sessionTitle() {
    return S.mode === "morning"
      ? "Утреннее занятие"
      : S.activeProgram || "Свободная тренировка";
  }

  function programPlay(name, hero = false) {
    const label = S.hasWorkout ? "Продолжить текущую тренировку" : "Начать по программе: " + name;
    return `<button type="button" class="program-play ${hero ? "is-featured" : ""}" aria-label="${E(label)}" data-action="start" data-value="${E(name)}">${U.icon("play")}</button>`;
  }

  V.programs = () => {
    ready();
    const scheduled = S.scheduleWeek["Пн"],
      next = S.hasWorkout ? sessionTitle() : scheduled || S.programs[0];
    const chosen = S.hasWorkout ? order() : initialIds(next);
    return (
      '<div class="program-view">' + title("Зал", "Программы") +
      panel(
        `<div class="eyebrow">${S.hasWorkout ? "Сейчас в зале" : scheduled ? "По расписанию · сегодня" : "Быстрый старт"}</div><div class="program-line"><div class="stack"><h2>${E(next)}</h2><p class="minor">${E(
          chosen
            .slice(0, 2)
            .map((id) => ex(id)[0])
            .join(" · "),
        )}</p></div>${programPlay(next, true)}</div>`,
      ) +
      U.syncNotice() +
      cap("Мои программы") +
      panel(
        S.programs
          .map(
            (name) =>
              `<div class="program-line library-line">${item(name, "Упражнений: " + initialIds(name).length + " · " + (DAYS.find((day) => S.scheduleWeek[day] === name) || "Без расписания"), "w-program", name)}${programPlay(name)}</div>`,
          )
          .join(""),
      ) +
      b("Создать программу", "w-edit-new", "", "secondary", "plus") +
      `<div class="list">${U.link("Расписание", "schedule", "calendar-days", "Перенести день или сменить программу")}${item("Импорт из файла", "Готовый локальный шаблон JSON", "w-import", "", "file-up")}</div></div>`
    );
  };
  A["w-program"] = (v) => {
    ready().viewProgram = v;
    U.go("program");
  };
  V.program = () => {
    ready();
    const name = selectedProgram(),
      ids = initialIds(name);
    return (
      '<div class="program-view">' +
      '<div class="program-line">' + title("Моя программа", name, "Упражнений: " + ids.length) + programPlay(name, true) + '</div>' +
      panel(
        ids
          .map((id, i) =>
            item(
              ex(id)[0],
              i + 1 + " / " + ids.length + " · " + target(id),
              "w-guide",
              id,
              "book-open",
            ),
          )
          .join(""),
      ) +
      b("Тренироваться вместе", "w-people", name, "secondary", "users") +
      b("Изменить программу", "w-edit", name, "ghost", "pencil") +
      U.link("Расписание", "schedule", "calendar-days") +
      b("Экспорт в файл", "w-export", name, "ghost", "download") + "</div>"
    );
  };
  const importName = "Спина и руки",
    importIds = ["lat", "row", "biceps"];
  A["w-import"] = () =>
    U.sheet(
      "Файлы на устройстве",
      '<p class="minor">Пример окна выбора Android</p>' +
        item(
          "spina-i-ruki.json",
          "Загрузки · шаблон программы",
          "w-import-preview",
          "",
          "file-text",
        ),
    );
  A["w-import-preview"] = () =>
    U.sheet(
      "Проверить программу",
      panel(
        '<span class="eyebrow">Из файла · профиль ' +
          E(self()) +
          "</span><h3>" +
          importName +
          "</h3>" +
          importIds.map((id) => "<div>" + E(ex(id)[0]) + "</div>").join(""),
      ) +
        b(
          S.programs.includes(importName)
            ? "Открыть программу"
            : "Добавить в мои программы",
          "w-import-add",
          "",
          "primary",
          "plus",
        ),
    );
  A["w-import-add"] = () => {
    const d = ready();
    if (!S.programs.includes(importName)) {
      S.programs.push(importName);
      d.routines[importName] = [...importIds];
    }
    d.viewProgram = importName;
    U.closeSheet();
    U.go("program");
  };
  A["w-export"] = (name) =>
    U.sheet(
      "Экспорт программы",
      panel(
        "<strong>" +
          E(name) +
          "</strong><div>Упражнений: " +
          initialIds(name).length +
          " · JSON</div>",
      ) + b("Выбрать папку", "w-export-folder", name, "primary", "folder-open"),
    );
  A["w-export-folder"] = (name) =>
    U.sheet(
      "Сохранение на устройстве",
      panel(
        '<span class="eyebrow">Пример системного окна</span><strong>Загрузки</strong><p>' +
          E(name) +
          ".json</p><small>В прототипе файл не записывается.</small>",
      ) + b("Готово", "w-close", "", "primary", "check"),
    );
  function editNew(name, ids, original = "") {
    ready().editor = { name, ids: [...ids], original };
    U.go("editor");
  }
  A["w-edit-new"] = () => editNew("", []);
  A["w-edit"] = (v) => editNew(v, initialIds(v), v);
  function editor() {
    const d = ready();
    return (d.editor ||= { name: "", original: "", ids: [] });
  }
  function holdName() {
    const input = U.root.querySelector("#rw-name");
    if (input) editor().name = input.value;
  }
  V.editor = () => {
    const ed = editor();
    return (
      title(
        "Конструктор",
        ed.original ? "Изменить программу" : "Новая программа",
      ) +
      panel(
        field(
          "Название",
          "rw-name",
          ed.name,
          "",
          "text",
          'maxlength="60" placeholder="Например, Ноги и плечи"',
        ),
      ) +
      cap("Порядок упражнений") +
      (ed.ids.length
        ? panel(
            ed.ids
              .map(
                (id, i) =>
                  `<div class="stack"><strong>${i + 1}. ${E(ex(id)[0])}</strong><div class="row">${i > 0 ? b("Выше", "w-up", String(i), "ghost", "arrow-up") : ""}${b("Убрать", "w-remove-ex", String(i), "ghost", "x")}</div></div>`,
              )
              .join(""),
          )
        : '<p class="minor">Добавь первое упражнение из каталога.</p>') +
      b("Добавить упражнение", "w-catalog", "editor", "secondary", "plus") +
      b("Сохранить программу", "w-save-prog", "", "primary", "check")
    );
  };
  A["w-up"] = (v) => {
    holdName();
    const a = editor().ids,
      i = Number(v);
    if (i > 0 && i < a.length) [a[i - 1], a[i]] = [a[i], a[i - 1]];
    U.paint();
  };
  A["w-remove-ex"] = (v) => {
    holdName();
    editor().ids.splice(Number(v), 1);
    U.paint();
  };
  A["w-save-prog"] = () => {
    holdName();
    const ed = editor(),
      name = ed.name.trim(),
      d = ready();
    if (!name || !ed.ids.length) {
      U.notify("Нужны название и хотя бы одно упражнение");
      return;
    }
    if (
      S.programs.some(
        (n) => n.toLowerCase() === name.toLowerCase() && n !== ed.original,
      )
    ) {
      U.notify("Программа с таким названием уже есть");
      return;
    }
    if (ed.original) {
      S.programs = S.programs.map((n) => (n === ed.original ? name : n));
      Object.keys(S.scheduleWeek).forEach((k) => {
        if (S.scheduleWeek[k] === ed.original) S.scheduleWeek[k] = name;
      });
    } else S.programs.push(name);
    d.routines[name] = [...ed.ids];
    d.viewProgram = name;
    d.editor = null;
    U.go("program");
    U.notify("Программа сохранена");
  };
  V.schedule = () => {
    const d = ready(),
      chosen = d.chosenDay || "Пн";
    return (
      title("Мои программы", "Расписание", "7–13 декабря") +
      panel(
        DAYS.map(
          (day, i) =>
            `<button class="rowlink" type="button" data-action="w-day" data-value="${day}"><span class="tag">${day} · ${7 + i}</span><span style="flex:1"><strong>${E(S.scheduleWeek[day] || "Без силовой")}</strong></span>${U.icon("calendar-days")}</button>`,
        ).join(""),
      ) +
      b("Вернуться к программам", "w-programs", "", "secondary")
    );
  };
  A["w-programs"] = () => U.go("programs");
  A["w-day"] = (day) => {
    ready().chosenDay = day;
    const name = S.scheduleWeek[day];
    U.sheet(
      day + " · " + (name || "Свободный день"),
      (name
        ? cap("Перенести на другой день") +
          '<div class="chips">' +
          DAYS.filter((k) => k !== day)
            .map((k) => b(k, "w-move-day", k, "secondary"))
            .join("") +
          '</div><p class="minor">Если день занят, две программы поменяются местами.</p>'
        : "") +
        cap(name ? "Сменить программу" : "Назначить программу") +
        '<div class="list">' +
        S.programs.map((n) => item(n, "", "w-assign", n)).join("") +
        "</div>" +
        (name ? b("Освободить день", "w-unassign", "", "ghost") : ""),
    );
  };
  A["w-move-day"] = (to) => {
    const from = ready().chosenDay,
      tmp = S.scheduleWeek[to];
    S.scheduleWeek[to] = S.scheduleWeek[from];
    if (tmp) S.scheduleWeek[from] = tmp;
    else delete S.scheduleWeek[from];
    U.closeSheet();
    U.paint();
    U.notify("Расписание обновлено");
  };
  A["w-assign"] = (v) => {
    S.scheduleWeek[ready().chosenDay] = v;
    U.closeSheet();
    U.paint();
    U.notify("Программа назначена");
  };
  A["w-unassign"] = () => {
    delete S.scheduleWeek[ready().chosenDay];
    U.closeSheet();
    U.paint();
  };

  function begin(name, mode, people) {
    const d = ready();
    S.mode = mode;
    S.activeProgram = name;
    S.hasWorkout = true;
    S.participant = people[0];
    S.activeParticipants = [...people];
    d.order =
      mode === "morning" || name === "Свободная тренировка"
        ? []
        : initialIds(name);
    d.exercise = d.order[0] || "bench";
    d.sets = [];
    d.walks = [];
    d.drafts = {};
    d.byPerson = {};
    d.sessionMarks = {};
    U.go("workout");
  }
  A.start = (v) => {
    const d = ready();
    if (S.hasWorkout) {
      U.go("workout");
      U.notify("Открыто текущее занятие");
      return;
    }
    if (v === "group") {
      A["w-people"](S.scheduleWeek["Пн"] || S.programs[0]);
      return;
    }
    const name =
      v === "morning"
        ? "Утреннее занятие"
        : v === "free"
          ? "Свободная тренировка"
          : v || S.programs[0];
    begin(name, v === "morning" ? "morning" : "solo", [self()]);
  };
  A["w-people"] = (v) => {
    const d = ready();
    if (S.hasWorkout) {
      U.go("workout");
      U.notify("Уже есть открытое занятие");
      return;
    }
    d.groupName = v;
    d.people = roster();
    d.groupMorning = false;
    U.go("people");
  };
  V.people = () => {
    const d = ready();
    return (
      title("Групповая тренировка", "Кто сегодня в зале?") +
      panel(
        roster()
          .map((p) =>
            item(
              p,
              p === self() ? "Выбранный профиль" : "Профиль на этом телефоне",
              "w-pick-person",
              p,
              d.people.includes(p) ? "circle-check" : "circle",
            ),
          )
          .join(""),
      ) +
      cap("Занятие") +
      '<div class="chips">' +
      chip("Силовая", "w-group-type", "solo", !d.groupMorning) +
      chip("Утренняя", "w-group-type", "morning", d.groupMorning) +
      "</div>" +
      b(
        "Начать · " + d.people.length + " чел.",
        "w-group-start",
        "",
        "primary",
        "play",
      )
    );
  };
  A["w-group-type"] = (v) => {
    ready().groupMorning = v === "morning";
    U.paint();
  };
  A["w-pick-person"] = (v) => {
    const d = ready();
    if (v === self()) {
      U.notify("Твой профиль уже выбран");
      return;
    }
    if (d.people.includes(v)) {
      d.people = d.people.filter((p) => p !== v);
    } else d.people = roster().filter((p) => d.people.includes(p) || p === v);
    U.paint();
  };
  A["w-group-start"] = () => {
    const d = ready();
    if (S.hasWorkout) {
      U.go("workout");
      return;
    }
    begin(
      d.groupMorning ? "Утреннее занятие" : d.groupName || S.programs[0],
      d.groupMorning ? "morning" : "group",
      d.people,
    );
  };

  function activeSets(id, p = who()) {
    return ready().sets.filter(
      (x) => x.person === p && x.exercise === ex(id)[0],
    );
  }
  V.workout = () => {
    const d = ready(),
      p = who(),
      ids = order();
    const done = d.sets.filter((x) => x.person === p).length,
      first = ids.find((id) => !statusOf(id) && activeSets(id).length < 3);
    const count = (d.walks || []).filter((w) => w.person === p).length;
    return (
      title(
        S.mode === "morning"
          ? "Дорожка и разминка"
          : group()
            ? "Тренировка вместе"
            : "Тренировка в зале",
        sessionTitle(),
      ) +
      members() +
      (S.mode === "morning"
        ? panel(
            `<div class="eyebrow">Дорожка</div><strong>${count ? count + " отр. ходьбы" : "Ходьба"}</strong>${b(count ? "Добавить отрезок" : "Записать ходьбу", "w-walk", "", "primary", "footprints")}`,
          )
        : "") +
      (first
        ? panel(
            `<div class="row between"><div class="stack"><div class="eyebrow">${done ? "Продолжить" : "Первое упражнение"}</div><h2 style="margin:0">${E(ex(first)[0])}</h2><span class="minor">${E(target(first))}</span></div>${photo(first)}</div>${b("Записать подход", "w-exercise", first, "primary", "plus")}`,
          )
        : "") +
      cap("Упражнения · " + ids.length) +
      (ids.length
        ? panel(
            ids
              .map((id) =>
                item(
                  ex(id)[0],
                  (markName(statusOf(id)) ||
                    activeSets(id).length + " / 3 подходов") +
                    " · " +
                    p,
                  "w-exercise",
                  id,
                ),
              )
              .join(""),
          )
        : '<p class="minor">Добавляй упражнения по ходу занятия.</p>') +
      b("Добавить упражнение", "w-catalog", "workout", "secondary", "plus") +
      (S.mode !== "morning"
        ? b("Записать ходьбу", "w-walk", "", "ghost", "footprints")
        : "") +
      b("Завершить занятие", "w-finish", "", "secondary", "check") +
      b("Отменить занятие", "w-discard", "", "ghost")
    );
  };
  A["w-walk"] = () => U.go("walk");
  A["w-exercise"] = (v) => {
    ready().exercise = v;
    U.go("exercise");
  };
  function draftKey(p, id) {
    return p + "|" + id;
  }
  function holdSet() {
    const d = ready(),
      reps = U.root.querySelector("#rw-reps");
    if (!reps) return;
    d.drafts[draftKey(who(), d.exercise)] = {
      kg: U.root.querySelector("#rw-kg")?.value || "0",
      reps: reps.value,
    };
  }
  A["w-who"] = (v) => {
    if (!activePeople().includes(v)) return;
    holdSet();
    S.participant = v;
    U.paint();
  };
  V.exercise = () => {
    const d = ready(),
      id = d.exercise,
      p = who(),
      last = prev(id, p),
      logged = activeSets(id, p),
      recent = logged[logged.length - 1] || last;
    const draft = d.drafts[draftKey(p, id)] ||
      recent || { kg: ex(id)[6], reps: ex(id)[7] };
    return (
      title("Запись подхода", ex(id)[0], ex(id)[1] + " · " + ex(id)[2]) +
      b("Как выполнять", "w-guide", id, "ghost", "book-open") +
      panel(
        members() +
          `<div class="row between"><strong>Подход ${logged.length + 1}</strong><span class="tag">${E(p)}</span></div><div class="grid2">${bodyweight(id) ? '<div class="field"><span>Нагрузка</span><strong>Свой вес</strong></div>' : field("Вес, кг", "rw-kg", draft.kg, "", "number", 'min="0" max="999" step="0.5" inputmode="decimal"')}${field("Повторы", "rw-reps", draft.reps, "", "number", 'min="1" max="999" step="1" inputmode="numeric"')}</div>${last ? `<small class="minor">В прошлый раз · ${E(numberLine(last))}</small>` : ""}${b("Сохранить подход", "w-log", "", "primary", "check")}`,
      ) +
      (logged.length
        ? cap("Подходы · " + p) +
          panel(
            logged
              .map(
                (x, i) =>
                  `<div class="row between"><span>Подход ${i + 1}</span><strong>${E(numberLine(x))}</strong></div>`,
              )
              .join(""),
          )
        : "") +
      (statusOf(id)
        ? b(
            markName(statusOf(id)) + " · вернуть в план",
            "w-mark",
            "",
            "secondary",
            "rotate-ccw",
          )
        : b("Выполнено, дальше", "w-mark", "done", "secondary", "check")) +
      b("Заменить упражнение", "w-catalog", "replace", "secondary", "replace") +
      (statusOf(id) ? "" : b("Пропустить сегодня", "w-mark", "skip", "ghost")) +
      b("К занятию", "w-session", "", "ghost", "arrow-left")
    );
  };
  A["w-session"] = () => {
    holdSet();
    U.go("workout");
  };
  A["w-mark"] = (v) => {
    holdSet();
    const d = ready();
    d.sessionMarks ||= {};
    d.sessionMarks[draftKey(who(), d.exercise)] = v;
    if (v) {
      const next = order().find(
        (id) => id !== d.exercise && !statusOf(id) && activeSets(id).length < 3,
      );
      if (next) {
        d.exercise = next;
        U.paint();
      } else U.go("workout");
    } else U.paint();
    U.notify(v ? who() + " · " + markName(v) : "Упражнение снова в плане");
  };
  A["w-log"] = () => {
    const d = ready(),
      id = d.exercise,
      p = who(),
      kg = bodyweight(id) ? 0 : num("rw-kg"),
      reps = num("rw-reps");
    if (
      !Number.isFinite(kg) ||
      kg < 0 ||
      kg > 999 ||
      !Number.isInteger(reps) ||
      reps < 1 ||
      reps > 999
    ) {
      U.notify("Проверь вес и целое число повторов");
      return;
    }
    if (!S.hasWorkout) {
      S.hasWorkout = true;
      S.activeProgram ||= S.programs[0];
    }
    if (!order().includes(id)) order().push(id);
    d.sets.push({ person: p, exercise: ex(id)[0], kg, reps });
    d.drafts[draftKey(p, id)] = { kg, reps };
    U.paint();
    U.notify(p + " · подход сохранён");
  };
  A["w-catalog"] = (source) => {
    if (source === "editor") holdName();
    if (source === "replace") holdSet();
    const d = ready();
    d.catalog = source;
    d.query = "";
    d.filter = "Все";
    U.go(source === "replace" ? "replace" : "catalog");
  };
  function filtered() {
    const d = ready();
    return Object.keys(exercises).filter(
      (id) =>
        (d.filter === "Все" ||
          ex(id)[2] === d.filter ||
          (d.filter === "Избранное" && pref(id) === "fav")) &&
        ex(id)
          .slice(0, 3)
          .join(" ")
          .toLowerCase()
          .includes(d.query.toLowerCase()) &&
        (d.catalog !== "replace" || id !== d.exercise),
    );
  }
  function catalog(replace) {
    const d = ready();
    if (replace) d.catalog = "replace";
    else if (d.catalog === "replace") d.catalog = "browse";
    const rows = filtered();
    return (
      title(
        replace ? "Замена упражнения" : "Упражнения",
        replace ? "Выбери замену" : "Каталог",
        replace ? "Вместо «" + ex(d.exercise)[0] + "»" : "",
      ) +
      panel(
        field(
          "Название или мышца",
          "rw-search",
          d.query,
          "",
          "search",
          'placeholder="Например, жим"',
        ) + b("Найти", "w-search", "", "secondary", "search"),
      ) +
      `<div class="chips">${["Все", "Избранное", "Тренажёр", "Блок", "Штанга", "Гантели", "Турник"].map((k) => chip(k, "w-filter", k, k === d.filter)).join("")}</div>` +
      (rows.length
        ? panel(
            rows
              .map(
                (id) =>
                  `<div style="display:grid;grid-template-columns:minmax(0,1fr) auto;align-items:center;gap:4px">${item(ex(id)[0], ex(id)[1] + " · " + ex(id)[2], "w-choose", id, replace ? "replace" : "chevron-right")}<button class="iconbut" type="button" data-action="w-fav" data-value="${id}" aria-pressed="${pref(id) === "fav"}" aria-label="${pref(id) === "fav" ? "Убрать из избранного" : "В избранное"} · ${E(ex(id)[0])}" style="color:${pref(id) === "fav" ? "var(--green)" : "var(--quiet)"}">${U.icon(pref(id) === "fav" ? "circle-check" : "star")}</button></div>`,
              )
              .join(""),
          )
        : '<div class="empty">' +
          (d.filter === "Избранное"
            ? "В избранном пока нет подходящих упражнений."
            : "Упражнений по запросу нет.") +
          "</div>") +
      b("Создать упражнение", "w-new-ex", "", "secondary", "plus")
    );
  }
  V.catalog = () => catalog(false);
  V.replace = () => catalog(true);
  A["w-search"] = () => {
    ready().query = val("rw-search").trim();
    U.paint();
  };
  A["w-filter"] = (v) => {
    const d = ready();
    d.query = val("rw-search").trim();
    d.filter = v;
    U.paint();
  };
  A["w-fav"] = (id) => {
    const d = ready(),
      key = draftKey(S.hasWorkout ? who() : self(), id);
    d.preferences ||= {};
    d.preferences[key] = pref(id) === "fav" ? "" : "fav";
    d.query = val("rw-search").trim();
    U.paint();
    U.notify(
      d.preferences[key] ? "Добавлено в избранное" : "Убрано из избранного",
    );
  };
  A["w-new-ex"] = () =>
    U.sheet(
      "Новое упражнение",
      panel(
        field(
          "Название",
          "rw-custom",
          val("rw-search"),
          "",
          "text",
          'maxlength="60" placeholder="Название упражнения"',
        ) +
          field(
            "Мышцы",
            "rw-muscles",
            "",
            "",
            "text",
            'maxlength="40" placeholder="Например, Ноги"',
          ) +
          '<label class="field"><span>Оборудование</span><select id="rw-equipment">' +
          ["Тренажёр", "Блок", "Гантели", "Штанга", "Турник", "Свой вес"]
            .map((x) => "<option>" + x + "</option>")
            .join("") +
          "</select></label>",
      ) + b("Добавить в каталог", "w-save-ex", "", "primary", "check"),
    );
  A["w-save-ex"] = () => {
    const name = val("rw-custom").trim(),
      muscles = val("rw-muscles").trim(),
      equipment = val("rw-equipment") || "Тренажёр";
    if (!name || !muscles) {
      U.notify("Заполни название и группу мышц");
      return;
    }
    if (
      Object.values(exercises).some(
        (x) => x[0].toLowerCase() === name.toLowerCase(),
      )
    ) {
      U.notify("Такое упражнение уже есть");
      return;
    }
    const id = nextId();
    exercises[id] = [
      name,
      muscles,
      equipment,
      "",
      equipment,
      "Своё упражнение. Технику можно уточнить у тренера.",
      0,
      8,
    ];
    const d = ready();
    d.filter = "Все";
    d.query = name;
    U.closeSheet();
    U.paint();
    U.notify("Упражнение появилось в каталоге");
  };
  A["w-choose"] = (id) => {
    const d = ready();
    if (d.catalog === "editor") {
      const ed = editor();
      if (!ed.ids.includes(id)) ed.ids.push(id);
      U.back();
      return;
    }
    if (d.catalog === "replace") {
      if (order().includes(id)) {
        U.notify("Это упражнение уже есть в занятии");
        return;
      }
      d.proposed = id;
      U.sheet(
        "Где заменить упражнение?",
        `<p>${E(ex(d.exercise)[0])} → ${E(ex(id)[0])}</p>${b("Только сегодня · " + who(), "w-apply-replace", "session", "primary")}${who() === self() && S.programs.includes(S.activeProgram) ? b("Сегодня и в программе", "w-apply-replace", "routine", "secondary") : ""}`,
      );
      return;
    }
    if (d.catalog === "workout") {
      if (!order().includes(id)) order().push(id);
      d.exercise = id;
      U.go("exercise");
      return;
    }
    A["w-guide"](id);
  };
  A["w-apply-replace"] = (scope) => {
    const d = ready(),
      before = d.exercise,
      after = d.proposed;
    if (!exercises[after]) return;
    const ids = order(),
      i = ids.indexOf(before);
    if (i < 0) ids.push(after);
    else ids[i] = after;
    if (scope === "routine" && who() === self())
      d.routines[S.activeProgram] = initialIds(S.activeProgram).map((k) =>
        k === before ? after : k,
      );
    d.exercise = after;
    d.catalog = "workout";
    U.closeSheet();
    U.go("exercise");
    U.notify("Замена сохранена");
  };
  A["w-guide"] = (id) => {
    holdSet();
    ready().guide = id;
    U.go("guide");
  };
  V.guide = () => {
    const id = ready().guide || "bench",
      e = ex(id);
    return (
      title("Справочник", e[0], e[1] + " · " + e[2]) +
      panel(
        photo(id, true) +
          (U.workoutArt?.[e[3]] ? artCredit() : "") +
          cap("Как узнать оборудование") +
          "<p>" +
          E(e[4]) +
          "</p>" +
          cap("Движение") +
          "<p>" +
          E(e[5]) +
          "</p>",
      ) +
      b("Назад", "w-back", "", "secondary", "arrow-left")
    );
  };
  A["w-back"] = () => U.back();
  V.walk = () => {
    ready();
    return (
      title("Дорожка", "Записать ходьбу", "Показания с экрана дорожки") +
      panel(
        `<div class="grid2">${field("Время, мин", "rw-min", 30, "", "number", 'min="1" max="600" step="1"')}${field("Расстояние, км", "rw-km", 2.5, "", "number", 'min="0" max="90" step="0.01"')}</div>${field("Шаги", "rw-steps", "", "Необязательно", "number", 'min="0" max="99999" step="1" placeholder="Количество шагов"')}${b("Сохранить ходьбу", "w-save-walk", "", "primary", "check")}`,
      )
    );
  };
  A["w-save-walk"] = () => {
    const minutes = num("rw-min"),
      km = num("rw-km"),
      steps = val("rw-steps").trim() ? num("rw-steps") : 0;
    if (
      !Number.isFinite(minutes) ||
      minutes < 1 ||
      minutes > 600 ||
      !Number.isFinite(km) ||
      km <= 0 ||
      km > 90 ||
      !Number.isInteger(steps) ||
      steps < 0 ||
      steps > 99999
    ) {
      U.notify("Проверь время, расстояние и шаги");
      return;
    }
    if (!S.hasWorkout) {
      S.hasWorkout = true;
      S.mode = "morning";
      S.activeProgram = "Утреннее занятие";
      S.activeParticipants = [self()];
      S.participant = self();
    }
    ready().walks.push({ person: who(), minutes, km, steps });
    U.go("workout");
    U.notify("Ходьба сохранена · " + f(km) + " км");
  };
  A["w-finish"] = () => {
    const d = ready();
    if (!d.sets.length && !d.walks.length) {
      U.notify("Добавь подход или ходьбу, чтобы сохранить занятие");
      return;
    }
    U.sheet(
      "Завершить занятие?",
      `<p>Подходов: ${d.sets.length} · отрезков ходьбы: ${d.walks.length}.</p>${b("Сохранить в дневник", "w-commit", "", "primary", "check")}${b("Продолжить тренировку", "w-close", "", "ghost")}`,
    );
  };
  A["w-close"] = () => U.closeSheet();
  A["w-discard"] = () =>
    U.sheet(
      "Отменить занятие?",
      "<p>Записи этого открытого занятия будут удалены.</p>" +
        b("Удалить занятие", "w-drop", "", "danger") +
        b("Продолжить тренировку", "w-close", "", "secondary"),
    );
  A["w-drop"] = () => {
    const d = ready();
    U.closeSheet();
    S.hasWorkout = false;
    d.sets = [];
    d.walks = [];
    d.drafts = {};
    U.go("today");
    U.notify("Занятие отменено");
  };
  A["w-commit"] = () => {
    const d = ready();
    if (!S.hasWorkout || (!d.sets.length && !d.walks.length)) {
      U.closeSheet();
      return;
    }
    const w = {
      id: nextId(),
      title: sessionTitle(),
      day: TODAY,
      mode: S.mode || "solo",
      participants: [...activePeople()],
      sets: d.sets.map((x) => ({ ...x })),
      walks: d.walks.map((x) => ({ ...x })),
    };
    if (group()) {
      for (const person of w.participants) {
        const personal = {
          ...w,
          sets: w.sets.filter((x) => x.person === person),
          walks: w.walks.filter((x) => x.person === person),
        };
        if (person === self()) {
          S.workoutHistory.unshift(personal);
          d.received.push(w.id);
        } else {
          if (!teamCopies.has(person)) teamCopies.set(person, []);
          teamCopies.get(person).push(personal);
        }
      }
    } else S.workoutHistory.unshift(w);
    S.hasWorkout = false;
    d.historyId = w.id;
    d.historyFrom = "";
    d.sets = [];
    d.walks = [];
    d.drafts = {};
    U.closeSheet();
    U.go("history-detail");
    U.notify("Занятие сохранено");
  };
  const record = () => {
    const d = ready();
    return (
      S.workoutHistory.find((x) => x.id === d.historyId) || S.workoutHistory[0]
    );
  };
  A["w-history"] = (v) => {
    const d = ready();
    d.historyId = v;
    d.historyFrom = U.current?.() || "";
    U.go("history-detail");
  };
  V["history-detail"] = () => {
    const w = record();
    if (!w)
      return (
        title("Дневник", "История тренировок") +
        '<div class="empty">Сохранённых тренировок пока нет.</div>'
      );
    const sets = w.sets || [],
      walks = w.walks || [];
    return (
      title(
        "Завершённое занятие · " + date(w.day),
        w.title,
        (w.participants || ["Я"]).join(" · "),
      ) +
      (sets.length
        ? cap("Подходы · " + sets.length) +
          panel(
            sets
              .map((x, i) =>
                item(
                  x.exercise,
                  x.person + " · " + numberLine(x),
                  "w-edit-set",
                  String(i),
                  "pencil",
                ),
              )
              .join(""),
          )
        : "") +
      (walks.length
        ? cap("Дорожка") +
          panel(
            walks
              .map((x, i) =>
                item(
                  x.person + " · " + f(x.km) + " км",
                  f(x.minutes) +
                    " мин" +
                    (x.steps ? " · " + f(x.steps) + " шагов" : ""),
                  "w-edit-walk",
                  String(i),
                  "pencil",
                ),
              )
              .join(""),
          )
        : "") +
      b("Повторить занятие", "w-repeat", "", "primary", "play") +
      b(
        "Сохранить как программу",
        "w-as-template",
        "",
        "secondary",
        "list-plus",
      ) +
      b("Удалить занятие", "w-delete-history", "", "ghost", "trash-2")
    );
  };
  A["w-repeat"] = () => {
    const w = record();
    if (!w) return;
    if (S.hasWorkout) {
      U.go("workout");
      return;
    }
    const ids = [
      ...new Set(
        w.sets
          .map((x) =>
            Object.keys(exercises).find((k) => ex(k)[0] === x.exercise),
          )
          .filter(Boolean),
      ),
    ];
    begin(w.title, w.mode, [
      self(),
      ...(w.participants || []).filter(
        (p) => p !== self() && roster().includes(p),
      ),
    ]);
    const d = ready();
    d.order = ids;
    d.byPerson = {};
    d.exercise = ids[0] || "bench";
    U.paint();
  };
  A["w-as-template"] = () => {
    const w = record();
    if (!w) return;
    const ids = [
      ...new Set(
        w.sets
          .map((x) =>
            Object.keys(exercises).find((k) => ex(k)[0] === x.exercise),
          )
          .filter(Boolean),
      ),
    ];
    editNew(w.title + " · мой вариант", ids);
  };
  A["w-edit-set"] = (i) => {
    const row = record()?.sets[+i];
    if (!row) return;
    U.sheet(
      row.exercise,
      panel(
        field("Вес, кг", "rw-hkg", row.kg, "", "number", 'step="0.5" min="0"') +
          field(
            "Повторы",
            "rw-hreps",
            row.reps,
            "",
            "number",
            'min="1" step="1"',
          ),
      ) +
        b("Сохранить", "w-hsave", i, "primary", "check") +
        b("Удалить подход", "w-hconfirm", i, "ghost"),
    );
  };
  A["w-hsave"] = (i) => {
    const row = record()?.sets[+i],
      kg = num("rw-hkg"),
      reps = num("rw-hreps");
    if (!row) return;
    if (
      !Number.isFinite(kg) ||
      kg < 0 ||
      kg > 999 ||
      !Number.isInteger(reps) ||
      reps < 1 ||
      reps > 999
    ) {
      U.notify("Проверь значения");
      return;
    }
    Object.assign(row, { kg, reps });
    U.closeSheet();
    U.paint();
    U.notify("Подход исправлен");
  };
  A["w-hconfirm"] = (i) =>
    U.sheet(
      "Удалить подход?",
      b("Удалить", "w-hremove", i, "danger") +
        b("Отмена", "w-close", "", "secondary"),
    );
  A["w-hremove"] = (i) => {
    record()?.sets.splice(+i, 1);
    U.closeSheet();
    U.paint();
    U.notify("Подход удалён");
  };
  A["w-edit-walk"] = (i) => {
    const row = record()?.walks[+i];
    if (!row) return;
    U.sheet(
      "Отрезок ходьбы",
      panel(
        field("Время, мин", "rw-hmin", row.minutes, "", "number", 'min="1"') +
          field(
            "Расстояние, км",
            "rw-hkm",
            row.km,
            "",
            "number",
            'min="0" step="0.01"',
          ) +
          field("Шаги", "rw-hsteps", row.steps, "", "number", 'min="0"'),
      ) + b("Сохранить", "w-hwalk", i, "primary", "check"),
    );
  };
  A["w-hwalk"] = (i) => {
    const row = record()?.walks[+i],
      minutes = num("rw-hmin"),
      km = num("rw-hkm"),
      steps = num("rw-hsteps");
    if (!row) return;
    if (
      !Number.isFinite(minutes) ||
      minutes < 1 ||
      minutes > 600 ||
      !Number.isFinite(km) ||
      km <= 0 ||
      km > 90 ||
      !Number.isInteger(steps) ||
      steps < 0 ||
      steps > 99999
    ) {
      U.notify("Проверь показатели дорожки");
      return;
    }
    Object.assign(row, { minutes, km, steps });
    U.closeSheet();
    U.paint();
    U.notify("Ходьба исправлена");
  };
  A["w-delete-history"] = () => {
    const w = record();
    if (w)
      U.sheet(
        "Удалить занятие?",
        `<p>${E(w.title)} · ${E(date(w.day))}. Все записи занятия будут удалены.</p>${b("Удалить занятие", "w-confirm-history", w.id, "danger")}${b("Отмена", "w-close", "", "secondary")}`,
      );
  };
  A["w-confirm-history"] = (id) => {
    const d = ready();
    S.workoutHistory = S.workoutHistory.filter((x) => x.id !== id);
    U.closeSheet();
    if (d.historyFrom && d.historyFrom !== "history-detail") U.back();
    else U.go("journal");
    U.notify("Занятие удалено");
  };
})(window.FitUI);

// Device-level settings. All authorizations, files and installer screens are local examples.
(function (U) {
  "use strict";
  const s = U.state,
    a = U.actions,
    V = U.views,
    e = U.esc,
    btn = U.btn,
    link = U.link,
    h = U.heading;
  const list = (...rows) => '<div class="list">' + rows.join("") + "</div>";
  const card = (html) => '<section class="panel stack">' + html + "</section>";
  const stack = (html) => '<div class="stack">' + html + "</div>";
  const secondary = (title, action, val = "", icon = "") =>
    btn(title, action, val, "secondary", icon);
  const ghost = (title, action, val = "", icon = "") =>
    btn(title, action, val, "ghost", icon);
  const refresh = () => U.paint();
  const show = (title, html) => U.sheet(title, stack(html));
  const ready = (message) => {
    U.closeSheet();
    U.paint();
    U.notify(message);
  };
  const people = () =>
    U.profileNames ? U.profileNames() : ["Я", "Саша", "Миша"];
  const archived = () => (U.archivedNames ? U.archivedNames() : []);
  const service = {
    source: "manual",
    masked: false,
    agreed: false,
    archiveOpen: false,
    backup: null,
    notes: new Set(),
    installed: "1.16",
    stage: "idle",
    progress: 0,
    allowInstaller: false,
    updateJob: 0,
  };
  const connected = () => s.signedIn !== false;
  const online = () => s.network === "online";
  const srcName = () =>
    service.source === "manual" ? "По разбору дневника" : "Демонстрационный ИИ";
  const rowBtn = (title, detail, icon, action, val = "") =>
    '<button type="button" class="rowlink" data-action="' +
    e(action) +
    '" data-value="' +
    e(val) +
    '">' +
    U.icon(icon) +
    "<span>" +
    e(title) +
    (detail ? "<small>" + e(detail) + "</small>" : "") +
    "</span>" +
    U.icon("chevron-right") +
    "</button>";
  V.account = () =>
    h("На этом телефоне", "Профиль") +
    stack(
      card(
        '<div class="eyebrow">Выбранный участник</div><div class="between row"><h2>' +
          e(s.profile) +
          "</h2>" +
          U.icon("user-round") +
          "</div>" +
          secondary("Выбрать участника", "open-profiles", "", "users"),
      ) +
        list(
          link(
            "Участники дневника",
            "profiles",
            "users",
            "Имена, переключение и архив",
          ),
          link(
            "Учётная запись",
            "connection",
            "user-round",
            connected()
              ? "Демоаккаунт подключён"
              : "Вход и согласие на синхронизацию",
          ),
          link(
            "Синхронизация",
            "sync",
            "refresh-cw",
            "Связь, автоматическая проверка, очередь",
          ),
          link("Разборы", "reports", "notebook-pen", "Ответы по дневнику"),
        ) +
        list(
          link(
            "Источник оценки питания",
            "estimate-source",
            "utensils",
            srcName(),
          ),
          link(
            "Копия и экспорт",
            "backup",
            "archive",
            "Весь дневник или текущий участник",
          ),
          link(
            "Обновления",
            "updates",
            "download",
            "Установлена " + service.installed,
          ),
        ),
    );
  V.profiles = () =>
    h("Дневник телефона", "Участники") +
    stack(
      list(
        ...people().map((name) =>
          rowBtn(
            name,
            name === s.profile ? "Текущий профиль" : "Выбрать или изменить",
            "user-round",
            "svc-person",
            name,
          ),
        ),
      ) +
        btn("Добавить участника", "new-profile", "", "primary", "user-plus") +
        ghost(
          (service.archiveOpen ? "Скрыть архив" : "Показать архив") +
            " · " +
            archived().length,
          "svc-archive-toggle",
          "",
          "archive",
        ) +
        (service.archiveOpen
          ? card(
              archived().length
                ? archived()
                    .map((n) =>
                      rowBtn(
                        n,
                        "Вернуть в список",
                        "undo-2",
                        "svc-restore-person",
                        n,
                      ),
                    )
                    .join("")
                : '<p class="muted">В архиве пока никого нет.</p>',
            )
          : ""),
    );
  a["svc-archive-toggle"] = () => {
    service.archiveOpen = !service.archiveOpen;
    refresh();
  };
  a["svc-person"] = (name) => {
    if (!people().includes(name)) return;
    show(
      name,
      (name !== s.profile
        ? btn(
            "Выбрать участника",
            "svc-switch-person",
            name,
            "primary",
            "check",
          )
        : '<p class="tag">Выбранный участник</p>') +
        (name === "Я"
          ? ""
          : secondary("Изменить имя", "svc-rename", name, "pencil")) +
        (name === people()[0]
          ? ""
          : ghost("В архив", "svc-archive", name, "archive")),
    );
  };
  a["svc-switch-person"] = (name) => {
    U.closeSheet();
    a["set-profile"](name);
  };
  a["svc-rename"] = (name) =>
    show(
      "Имя участника",
      '<label class="field">Имя<input data-svc-name maxlength="28" autocomplete="off" value="' +
        e(name) +
        '"></label>' +
        btn("Сохранить имя", "svc-rename-save", name),
    );
  a["svc-rename-save"] = (name) => {
    const next = U.root.querySelector("[data-svc-name]")?.value.trim();
    if (
      !next ||
      (next !== name &&
        [...people(), ...archived()].some(
          (p) => p.toLocaleLowerCase() === next.toLocaleLowerCase(),
        ))
    )
      return U.notify("Введите свободное имя");
    if (
      next !== name &&
      (!U.renameProfile || U.renameProfile(name, next) === false)
    )
      return U.notify("Имя не удалось изменить");
    ready("Имя сохранено");
  };
  a["svc-archive"] = (name) =>
    show(
      "Перенести в архив?",
      "<p>Записи участника «" +
        e(name) +
        "» сохранятся. Его можно вернуть из архива.</p>" +
        btn("В архив", "svc-archive-yes", name) +
        secondary("Оставить", "close-sheet"),
    );
  a["svc-archive-yes"] = (name) => {
    if (
      name === people()[0] ||
      !U.archiveProfile ||
      U.archiveProfile(name) === false
    )
      return U.notify("Этот профиль нельзя архивировать");
    ready("Участник в архиве");
  };
  a["svc-restore-person"] = (name) => {
    if (!U.restoreProfile || U.restoreProfile(name) === false) return;
    ready("Участник возвращён");
  };
  V.connection = () =>
    h("Синхронизация", "Учётная запись") +
    stack(
      connected()
        ? card(
            '<div class="eyebrow">Подключено</div><h2>Демоаккаунт</h2><p class="help">Один аккаунт для дневника на этом телефоне и его участников.</p>' +
              link("Настроить синхронизацию", "sync", "refresh-cw") +
              ghost("Отключить аккаунт", "svc-disconnect", "", "log-out"),
          )
        : card(
            '<div class="eyebrow">Вход в демоаккаунт</div><strong>Тренировочный дневник</strong><p class="help">Синхронизируются записи всех локальных участников. Подтвердите это перед подключением.</p>' +
              '<label class="row"><input type="checkbox" data-svc-consent ' +
              (service.agreed ? "checked" : "") +
              "> Согласен подключить все профили дневника</label>" +
              btn(
                "Войти в демоаккаунт",
                "svc-connect",
                "",
                "primary",
                "user-round",
              ),
          ),
    );
  a["svc-connect"] = () => {
    service.agreed = !!U.root.querySelector("[data-svc-consent]")?.checked;
    if (!service.agreed) return U.notify("Подтвердите подключение профилей");
    if (!online()) return U.notify("Для входа требуется связь с сервером");
    a["set-session"]("on");
    refresh();
  };
  a["svc-disconnect"] = () =>
    show(
      "Отключить аккаунт?",
      "<p>Копия дневника останется на телефоне. Получение новых планов остановится до входа.</p>" +
        btn("Отключить", "svc-disconnect-yes", "", "danger") +
        secondary("Оставить", "close-sheet"),
    );
  a["svc-disconnect-yes"] = () => {
    U.closeSheet();
    service.agreed = false;
    a["set-session"]("off");
    refresh();
  };
  V["estimate-source"] = () =>
    h("Питание", "Источник оценки") +
    stack(
      card(
        '<div class="eyebrow">Способ оценки</div>' +
          rowBtn(
            "Разбор дневника",
            service.source === "manual" ? "Выбрано" : "Применить ответ вручную",
            "notebook-pen",
            "svc-source",
            "manual",
          ) +
          rowBtn(
            "Демонстрационный ИИ",
            service.source === "demo" ? "Выбрано" : "Параметры подключения",
            "sparkles",
            "svc-source",
            "demo",
          ),
      ) +
        (service.source === "demo"
          ? card(
              "<strong>Тестовое подключение</strong><p>Ключ · " +
                (service.masked ? "•••• •••• 0427" : "не подключён") +
                "</p>" +
                secondary(
                  service.masked
                    ? "Отключить тестовый ключ"
                    : "Подставить тестовый ключ",
                  "svc-mask",
                  "",
                  "key-round",
                ) +
                '<small class="muted">Используется встроенный образец. Реальный ключ вводить не нужно.</small>',
            )
          : "") +
        list(
          link(
            "Открыть оценки записей",
            "nutrition-estimate",
            "utensils",
            "Предпросмотр, конфликты и применение",
          ),
          rowBtn(
            "Импорт результата",
            "Открыть пример файла оценки",
            "file-input",
            "svc-choose-estimate",
          ),
        ),
    );
  a["svc-choose-estimate"] = () =>
    show(
      "Выбрать результат оценки",
      '<p class="eyebrow">Демонстрационный файл</p><strong>Оценка питания · выбранный день</strong><p>Сначала сравните предложения с записями дневника. Значения меняются после подтверждения.</p>' +
        btn(
          "Открыть предпросмотр",
          "svc-estimate-preview",
          "",
          "primary",
          "file-input",
        ) +
        secondary("Отмена", "close-sheet"),
    );
  a["svc-estimate-preview"] = () => {
    U.closeSheet();
    U.go("nutrition-estimate");
    a["food-estimate"]();
  };
  a["svc-source"] = (v) => {
    service.source = v === "demo" ? "demo" : "manual";
    refresh();
  };
  a["svc-mask"] = () => {
    service.masked = !service.masked;
    refresh();
  };
  V.reports = () =>
    h("Аккаунт", "Разборы") +
    stack(
      connected()
        ? list(
            rowBtn(
              "Записи питания",
              "7 декабря · " +
                (service.notes.has("food") ? "прочитано" : "новый"),
              "utensils",
              "svc-report",
              "food",
            ),
            rowBtn(
              "Тренировочная неделя",
              "5 декабря · " +
                (service.notes.has("gym") ? "прочитано" : "новый"),
              "dumbbell",
              "svc-report",
              "gym",
            ),
          )
        : card(
            "<p>Войдите в аккаунт, чтобы получать разборы.</p>" +
              link("Подключить аккаунт", "connection", "user-round"),
          ),
    );
  a["svc-report"] = (kind) => {
    service.notes.add(kind);
    refresh();
    const food = kind === "food";
    show(
      food ? "Записи питания" : "Тренировочная неделя",
      '<small class="tag">Демоответ · ' +
        (food ? "7" : "5") +
        " декабря</small><p>" +
        (food
          ? "К записи обеда приложен пример оценки. Можно посмотреть его рядом с исходной записью и применить отдельно."
          : "Подготовлено новое расписание. Откройте карточку плана, чтобы увидеть упражнения и добавить программу.") +
        "</p>" +
        link(
          food ? "Посмотреть оценку" : "Открыть планы",
          food ? "nutrition-estimate" : "inbox",
          food ? "utensils" : "layers-3",
        ),
    );
  };
  V.backup = () =>
    h("Данные телефона", "Копия и экспорт") +
    stack(
      card(
        '<div class="eyebrow">Все участники</div><h2>Копия дневника</h2><p class="help">Программы, упражнения, вложения и записи. Копия доступна в этом просмотре.</p>' +
          (service.backup
            ? '<div class="tag">Копия создана · ' +
              service.backup.count +
              " уч.</div>"
            : "") +
          btn("Создать демокопию", "svc-backup", "", "primary", "archive") +
          secondary("Восстановить из копии", "svc-restore", "", "undo-2"),
      ) +
        card(
          '<div class="eyebrow">Только участник ' +
            e(s.profile) +
            "</div><h3>Экспорт записей</h3>" +
            secondary("Выбрать формат", "demo-export", "", "download"),
        ),
    );
  a["svc-backup"] = () => {
    service.backup = {
      count: people().length,
      profile: s.profile,
      snapshot: U.captureDemoDiary?.(),
    };
    refresh();
    U.notify("Демокопия создана");
  };
  a["svc-restore"] = () => {
    const b = service.backup;
    if (!b)
      return show(
        "Выбор копии",
        "<p>В этом просмотре ещё нет демокопии.</p>" +
          btn("Создать демокопию", "svc-first-backup") +
          secondary("Закрыть", "close-sheet"),
      );
    const canRestore = !!b.snapshot && !!U.restoreDemoDiary;
    show(
      "Проверка копии",
      '<div class="tag">Проверено · тестовые данные</div><strong>' +
        b.count +
        " уч. · профиль «" +
        e(b.profile) +
        "»</strong><p>" +
        (canRestore
          ? "Замена затронет всех участников этого макета."
          : "Предпросмотр состава копии завершён. Файлы телефона остаются на месте.") +
        "</p>" +
        (canRestore
          ? btn("Заменить тестовые данные", "svc-restore-confirm", "", "danger")
          : btn("Готово", "close-sheet")) +
        (canRestore ? secondary("Отмена", "close-sheet") : ""),
    );
  };
  a["svc-first-backup"] = () => {
    U.closeSheet();
    a["svc-backup"]();
  };
  a["svc-restore-confirm"] = () => {
    if (!service.backup?.snapshot || !U.restoreDemoDiary) return;
    U.closeSheet();
    U.restoreDemoDiary(service.backup.snapshot);
    U.paint();
    U.notify("Тестовая копия восстановлена");
  };
  const statuses = {
    idle: "Автоматическая проверка включена",
    checking: "Проверяем каталог…",
    available: "Доступна демоверсия 1.17",
    downloading: "Загружаем демообновление…",
    ready: "Демопакет готов к установке",
    latest: "Установлена актуальная демоверсия",
    error: "Сервер обновлений сейчас недоступен",
  };
  function paintUpdate() {
    if (U.current() === "updates") U.paint();
  }
  function stopUpdate() {
    clearTimeout(service.updateJob);
    clearInterval(service.updateJob);
    service.updateJob = 0;
  }
  function updateError() {
    stopUpdate();
    service.stage = "error";
    paintUpdate();
  }
  V.updates = () => {
    const stage = service.stage;
    let controls = "";
    if (stage === "checking")
      controls =
        '<div class="meter" role="progressbar" aria-label="Проверяем обновления"></div>' +
        ghost("Отменить", "svc-update-cancel");
    else if (stage === "available")
      controls = btn(
        "Скачать демообновление",
        "svc-update-download",
        "",
        "primary",
        "download",
      );
    else if (stage === "downloading")
      controls =
        '<progress aria-label="Загрузка демообновления" max="100" value="' +
        service.progress +
        '" style="width:100%"></progress><strong>' +
        service.progress +
        "%</strong>" +
        ghost("Отменить загрузку", "svc-update-cancel");
    else if (stage === "ready")
      controls = btn(
        "Перейти к установке",
        "svc-update-install",
        "",
        "primary",
        "download",
      );
    else
      controls = secondary(
        stage === "error" ? "Повторить проверку" : "Проверить сейчас",
        "svc-update-check",
        "",
        "refresh-cw",
      );
    return (
      h("Приложение", "Обновления") +
      stack(
        card(
          '<div class="eyebrow">FitDiary · Android</div><h2>Версия ' +
            service.installed +
            '</h2><p role="status">' +
            statuses[stage] +
            "</p>" +
            controls,
        ) +
          '<small class="muted">Демонстрация. Загрузка и разрешения показаны внутри макета.</small>',
      )
    );
  };
  a["svc-update-check"] = () => {
    stopUpdate();
    service.stage = "checking";
    paintUpdate();
    service.updateJob = setTimeout(() => {
      if (!online()) return updateError();
      service.stage = service.installed === "1.17" ? "latest" : "available";
      paintUpdate();
    }, 1000);
  };
  a["svc-update-download"] = () => {
    stopUpdate();
    if (!online()) return updateError();
    service.stage = "downloading";
    service.progress = 0;
    paintUpdate();
    service.updateJob = setInterval(() => {
      if (!online()) return updateError();
      service.progress = Math.min(100, service.progress + 20);
      if (service.progress === 100) {
        stopUpdate();
        service.stage = "ready";
      }
      paintUpdate();
    }, 350);
  };
  a["svc-update-cancel"] = () => {
    stopUpdate();
    service.stage = service.stage === "downloading" ? "available" : "idle";
    paintUpdate();
    U.notify("Действие отменено");
  };
  a["svc-update-install"] = () => {
    if (service.stage !== "ready") return;
    show(
      service.allowInstaller
        ? "Установка демоверсии"
        : "Разрешение на установку",
      (service.allowInstaller
        ? "<p>Обновить пример FitDiary до версии 1.17?</p>" +
          btn("Установить пример", "svc-update-done")
        : "<p>Android запросит разрешение на установку приложений из этого источника.</p>" +
          btn("Разрешить в макете", "svc-install-allow")) +
        secondary("Позже", "close-sheet"),
    );
  };
  a["svc-install-allow"] = () => {
    service.allowInstaller = true;
    a["svc-update-install"]();
  };
  a["svc-update-done"] = () => {
    service.installed = "1.17";
    service.stage = "latest";
    ready("Демоверсия обновлена");
  };
})(window.FitUI);

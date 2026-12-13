const { invoke, Channel } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;

const element = (id) => document.getElementById(id);
const times = element("times");
const settings = element("settings");
const picker = element("picker");
const welcome = element("welcome");
const compass = element("compass");
const android = /Android/i.test(navigator.userAgent);
document.documentElement.classList.toggle("android", android);
const mobile = android || /iPhone|iPad/i.test(navigator.userAgent) ||
  (navigator.platform === "MacIntel" && navigator.maxTouchPoints > 1);
document.documentElement.classList.toggle("mobile", mobile);
const levels = {
  country: element("country"),
  city: element("city"),
  district: element("district"),
};
const reminderChoices = [5, 10, 15, 20, 30, 45, 60];
const lists = { country: [], city: [], district: [] };

// A newer selection invalidates any list request still in flight.
let selectionToken = 0;
let hasLocation = false;
let latestView = null;
// Where the location picker was opened from, so closing it returns there.
let pickerOrigin = times;
let compassChannel = null;
let compassOperation = Promise.resolve();
let dialRotation = 0;
let needleRotation = null;

function showScreen(screen) {
  for (const panel of [times, settings, picker, compass, welcome]) panel.hidden = panel !== screen;
  if (screen !== compass) stopCompass();
  element("mobile-nav").hidden = screen === picker || screen === welcome;
  for (const [panel, id] of [
    [times, "open-times"],
    [compass, "open-compass"],
    [settings, "mobile-settings"],
  ]) {
    if (screen === panel) element(id).setAttribute("aria-current", "page");
    else element(id).removeAttribute("aria-current");
  }
}

function setCompassStatus(message, retry = false) {
  const status = element("compass-status");
  if (status.textContent !== message) status.textContent = message;
  element("retry-compass").hidden = !retry;
}

function rotateNear(current, next) {
  return current + ((((next - current + 180) % 360) + 360) % 360) - 180;
}

function renderCompass({ heading, bearing, error }) {
  const needle = element("qibla-needle");
  const dial = element("compass-dial");
  dial.hidden = Boolean(error) || !Number.isFinite(heading);
  const hasBearing = !error && Number.isFinite(bearing);
  element("qibla-bearing").textContent = hasBearing ? `${Math.round(bearing) % 360}°` : "—";
  needle.hidden = !hasBearing || !Number.isFinite(heading);
  if (error) {
    setCompassStatus(error, true);
  } else if (!hasBearing) {
    setCompassStatus("Kıble açısı için konum izni gerekli.");
  } else if (!Number.isFinite(heading)) {
    setCompassStatus("Pusula ölçümü bekleniyor. Telefonu düz tut.");
  } else {
    setCompassStatus("Kıbleye dönmek için oku ekranın üstüyle hizala.");
  }
  if (Number.isFinite(heading)) {
    dialRotation = rotateNear(dialRotation, -heading);
    dial.style.transform = `rotate(${dialRotation}deg)`;
  }
  if (needle.hidden) {
    needleRotation = null;
  } else {
    const direction = bearing - heading;
    needleRotation = needleRotation === null ? direction : rotateNear(needleRotation, direction);
    needle.style.transform = `rotate(${needleRotation}deg)`;
  }
}

function startCompass() {
  if (!mobile || compass.hidden || document.hidden || compassChannel) return;
  setCompassStatus("Pusula başlatılıyor…");
  element("qibla-bearing").textContent = "—";
  element("compass-dial").hidden = true;
  element("qibla-needle").hidden = true;
  needleRotation = null;
  const channel = new Channel();
  compassChannel = channel;
  channel.onmessage = (reading) => {
    if (channel === compassChannel && !document.hidden) renderCompass(reading);
  };
  compassOperation = compassOperation.then(async () => {
    if (channel !== compassChannel) return;
    try {
      await invoke("plugin:compass|start", { channel });
    } catch (error) {
      if (channel === compassChannel) {
        setCompassStatus(typeof error === "string" ? error : "Pusula başlatılamadı.", true);
      }
    }
  });
}

function stopCompass() {
  if (!compassChannel) return;
  compassChannel.onmessage = () => {};
  compassChannel = null;
  compassOperation = compassOperation.then(() => invoke("plugin:compass|stop")).catch(() => {});
}

function showError(target, message) {
  target.textContent = message ?? "";
  target.hidden = !message;
}

function render(view) {
  const previous = latestView;
  latestView = view;
  if (mobile && previous && previous.next !== view.next && previous.location === view.location) {
    syncCountdown();
  }
  hasLocation = view.location !== null;
  element("location").textContent = view.location ?? "Konum seçilmedi";
  element("settings-location").textContent = view.location ?? "Seçilmedi";
  element("next").textContent = view.next ?? "";
  element("remaining").textContent = view.remaining ?? "—";

  element("rows").replaceChildren(
    ...view.rows.map((row) => {
      const item = document.createElement("li");
      item.classList.toggle("current", row.current);
      const name = document.createElement("span");
      name.textContent = row.name;
      const time = document.createElement("time");
      time.textContent = row.time;
      item.append(name, time);
      return item;
    }),
  );

  if (mobile) {
    const options = { day: "numeric", month: "long", weekday: "long" };
    try {
      element("day").textContent = new Date().toLocaleDateString("tr-TR", { ...options, timeZone: view.timezone });
    } catch {
      element("day").textContent = new Date().toLocaleDateString("tr-TR", options);
    }
    element("zone").hidden = !view.timezone_guessed;
  }
  element("zone").textContent = view.timezone_guessed
    ? `Konumun saat dilimi bulunamadı, ${mobile ? "cihazın" : "Mac'in"} saati kullanılıyor (${view.timezone}).`
    : (view.timezone ?? "");
  showError(element("error"), view.error);
  element("version").textContent = `v${view.version}`;
  element("update").hidden = !view.update;
  element("update-text").textContent = view.update ? `Yeni sürüm: ${view.update}` : "";
}

function vakitBox(row) {
  const label = document.createElement("label");
  label.className = "vakit";
  const box = document.createElement("input");
  box.type = "checkbox";
  box.dataset.key = row.key;
  box.checked = row.selected;
  box.addEventListener("change", saveSettings);
  const name = document.createElement("span");
  name.textContent = row.name;
  label.append(box, name);
  return label;
}

function fillMinutes(current) {
  const choices = reminderChoices.includes(current) ? reminderChoices : [...reminderChoices, current];
  element("minutes").replaceChildren(
    ...choices.map((minutes) => {
      const option = document.createElement("option");
      option.value = minutes;
      option.textContent = `${minutes} dk kala`;
      return option;
    }),
  );
  element("minutes").value = current;
}

async function saveSettings() {
  const vakits = [...element("vakits").querySelectorAll("input")]
    .filter((box) => box.checked)
    .map((box) => box.dataset.key);
  const settings = {
    notify: element("notify").checked,
    ask: element("ask").checked,
    minutes: Number(element("minutes").value),
    vakits,
  };
  showError(element("settings-error"), null);
  try {
    render(await invoke("set_reminder_settings", { settings }));
  } catch (message) {
    showError(element("settings-error"), message);
  }
}

function openSettings() {
  if (!latestView) return;
  showScreen(settings);
  showError(element("settings-error"), null);
  const current = latestView.reminder_settings;
  element("notify").checked = current.notify;
  element("ask").checked = current.ask;
  fillMinutes(current.minutes);
  element("vakits").replaceChildren(...latestView.reminders.map(vakitBox));
}

function closeSettings() {
  showScreen(times);
}

function fill(level, items) {
  lists[level] = items;
  levels[level].replaceChildren(
    ...items.map((item) => {
      const option = document.createElement("option");
      option.value = item.id;
      option.textContent = item.name;
      return option;
    }),
  );
}

function chosen(level) {
  return lists[level].find((item) => item.id === levels[level].value);
}

function clear(...names) {
  names.forEach((level) => fill(level, []));
}

function syncSave() {
  element("save").disabled = !(chosen("country") && chosen("city") && chosen("district"));
}

async function load(request, level) {
  const token = ++selectionToken;
  showError(element("picker-error"), null);
  try {
    const items = await request();
    if (token !== selectionToken) return false;
    fill(level, items);
    return true;
  } catch (message) {
    if (token === selectionToken) showError(element("picker-error"), message);
    return false;
  } finally {
    syncSave();
  }
}

async function loadDistricts() {
  clear("district");
  syncSave();
  const city = chosen("city");
  if (city) {
    await load(() => invoke("list_districts", { cityId: city.id }), "district");
  }
}

async function loadCities() {
  clear("city", "district");
  syncSave();
  const country = chosen("country");
  if (country) {
    const loaded = await load(() => invoke("list_cities", { countryId: country.id }), "city");
    if (loaded) await loadDistricts();
  }
}

async function openPicker(origin = times) {
  pickerOrigin = origin;
  showScreen(picker);
  element("cancel").hidden = !mobile && !hasLocation;
  if (lists.country.length === 0) {
    const loaded = await load(() => invoke("list_countries"), "country");
    if (loaded) await loadCities();
  }
  syncSave();
}

function closePicker() {
  showScreen(pickerOrigin);
}

levels.country.addEventListener("change", loadCities);
levels.city.addEventListener("change", loadDistricts);
levels.district.addEventListener("change", syncSave);
element("change").addEventListener("click", () => openPicker(times));
element("settings-change").addEventListener("click", () => openPicker(settings));
element("cancel").addEventListener("click", closePicker);

element("open-settings").addEventListener("click", openSettings);
let countdownQueue = Promise.resolve();
function syncCountdown(userInitiated = false) {
  const toggle = element("live-countdown");
  const enabled = toggle.checked;
  countdownQueue = countdownQueue.then(async () => {
    const schedule = enabled ? await invoke("countdown_schedule") : [];
    if (toggle.checked !== enabled) return;
    const result = await invoke("plugin:compass|countdown", {
      schedule: JSON.stringify(schedule), enabled, userInitiated,
    });
    element("alarm-access").hidden = !android || !enabled || result?.exact !== false;
    if (enabled && !schedule.length) throw new Error("Sayaç için önce konum seç ve vakitleri yükle.");
    showError(element("countdown-error"), null);
    return true;
  }).catch((error) => {
    element("alarm-access").hidden = true;
    const message = typeof error === "string" ? error : error?.message;
    showError(element("countdown-error"), message || (android
      ? "Sayaç başlatılamadı. Ayarlar → Uygulamalar → Ezan Vakti → Bildirimler bölümünden izin verebilirsin."
      : "Sayaç başlatılamadı. Ayarlar’dan Ezan Vakti için Canlı Etkinlikleri kontrol et."));
    return false;
  });
  return countdownQueue;
}

async function checkApk(manual) {
  const button = element("apk-check");
  if (button.disabled) return;
  button.disabled = true;
  const status = element("update-status");
  if (manual) status.textContent = "Güncelleme denetleniyor…";
  try {
    const result = await invoke("plugin:compass|update", { manual });
    if (result === "ready") {
      element("apk-ready").hidden = false;
      status.textContent = "Yeni sürüm hazır. Vakitler ekranından yükleyebilirsin.";
    } else if (manual) {
      status.textContent = result === "current" ? "En güncel sürümü kullanıyorsun." : result;
    }
  } catch (error) {
    if (manual) status.textContent = String(error);
  } finally {
    button.disabled = false;
  }
}

if (android) {
  element("apk-check").hidden = false;
  element("apk-check").onclick = () => checkApk(true);
  element("apk-install").onclick = async () => {
    const message = element("apk-message");
    try {
      const result = await invoke("plugin:compass|install");
      if (result === "permission") message.textContent = "İzin verdikten sonra Güncelle’ye tekrar dokun.";
      else if (result !== "installing") message.textContent = result;
    } catch (error) {
      message.textContent = String(error);
    }
  };
  element("alarm-access").onclick = () => invoke("plugin:compass|alarms")
    .catch((error) => showError(element("countdown-error"), String(error)));
  element("update-status").textContent = "Yeni sürümler otomatik indirilir. Kurulumu sen onaylarsın.";
  checkApk(false);
}

function offerCountdown() {
  if (!mobile || !hasLocation || localStorage.getItem("countdown-intro")) return;
  if (localStorage.getItem("live-countdown") === "on") {
    localStorage.setItem("countdown-intro", "seen");
    return;
  }
  showScreen(welcome);
  element("welcome-title").focus();
}

if (mobile) {
  const toggle = element("live-countdown");
  toggle.checked = localStorage.getItem("live-countdown") === "on";
  const enable = element("enable");
  const later = element("later");
  enable.textContent = android ? "Bildirimleri aç" : "Canlı Etkinliği aç";
  element("why").textContent = android
    ? "Uygulamayı açmadan sıradaki vakti ve kalan süreyi gör. Sayacı bildirim panelinde göstermek için iznine ihtiyacımız var."
    : "Sıradaki vakte kalan süreyi kilit ekranında ve desteklenen iPhone’larda Dynamic Island’da takip et. Bunun için Canlı Etkinliklere izin vermen gerekiyor.";
  element("detail").textContent = android
    ? "Son bir saatte hilalin yerinde bir cami simgesi belirir. İçindeki sayı, kalan dakikayı gösterir. Sayaç sessizdir. Ayarlar’dan kapatabilirsin."
    : "Yeni vakit başladığında sayacı yenilemek için uygulamayı aç. Bu özelliği Ayarlar’dan kapatabilirsin.";

  async function changeCountdown(enabled) {
    toggle.checked = enabled;
    toggle.disabled = true;
    const ok = await syncCountdown(true);
    if (!ok && enabled) {
      toggle.checked = false;
      const message = element("countdown-error").textContent;
      await syncCountdown();
      showError(element("countdown-error"), message);
    }
    localStorage.setItem("live-countdown", toggle.checked ? "on" : "off");
    toggle.disabled = false;
    return ok;
  }
  toggle.onchange = () => changeCountdown(toggle.checked);
  later.onclick = () => {
    localStorage.setItem("countdown-intro", "seen");
    showScreen(times);
  };
  enable.onclick = async () => {
    enable.disabled = later.disabled = true;
    showError(element("welcome-error"), null);
    const ok = await changeCountdown(true);
    enable.disabled = later.disabled = false;
    if (ok) later.click();
    else showError(element("welcome-error"), element("countdown-error").textContent);
  };
  element("countdown-label").textContent = android ? "Bildirimde geri sayım" : "Canlı Etkinlik";
  element("countdown-help").textContent = android
    ? "Durum çubuğunda hilal, son 60 dakikada cami ve kalan dakika görünür."
    : "Kilit ekranında ve desteklenen iPhone’larda Dynamic Island’da sıradaki vakti gösterir. Yeni vakit için uygulamayı aç.";
  if (!android) element("update-status").textContent = "TestFlight’ta Ezan Vakti’ni seçip Otomatik Güncellemeler’i açabilirsin.";
  listen("schedule-changed", () => syncCountdown());
  document.addEventListener("visibilitychange", () => {
    if (document.hidden) return;
    if (toggle.checked && !toggle.disabled) syncCountdown();
    if (android) checkApk(false);
  });
}

if (mobile) {
  element("open-times").addEventListener("click", () => showScreen(times));
  element("mobile-settings").addEventListener("click", openSettings);
  element("open-compass").addEventListener("click", () => {
    showScreen(compass);
    startCompass();
  });
  element("retry-compass").addEventListener("click", () => {
    stopCompass();
    startCompass();
  });
  const reminder = element("mobile-reminder");
  element("dismiss-reminder").addEventListener("click", () => { reminder.hidden = true; });
  listen("mobile-reminder", ({ payload }) => {
    if (document.hidden) return;
    element("mobile-reminder-text").textContent = payload.message;
    reminder.hidden = false;
  });
  document.addEventListener("visibilitychange", () => {
    if (document.hidden) {
      stopCompass();
      reminder.hidden = true;
    } else {
      startCompass();
    }
  });
  window.addEventListener("pagehide", stopCompass);
  window.addEventListener("pageshow", startCompass);
}
element("close-settings").addEventListener("click", closeSettings);
settings.addEventListener("submit", (event) => event.preventDefault());
for (const id of ["notify", "ask", "minutes"]) element(id).addEventListener("change", saveSettings);
element("test").addEventListener("click", async () => {
  try {
    await invoke("test_notification");
  } catch (message) {
    showError(element("settings-error"), message);
  }
});
element("install").addEventListener("click", async () => {
  const install = element("install");
  install.disabled = true;
  install.textContent = "Kuruluyor…";
  try {
    await invoke("install_update");
  } catch (message) {
    showError(element("error"), message);
    install.disabled = false;
    install.textContent = "Güncelle";
  }
});

picker.addEventListener("submit", async (event) => {
  event.preventDefault();
  const save = element("save");
  save.disabled = true;
  save.textContent = "Kaydediliyor…";
  showError(element("picker-error"), null);
  try {
    render(
      await invoke("set_location", {
        selection: {
          country: chosen("country"),
          city: chosen("city"),
          district: chosen("district"),
        },
      }),
    );
    closePicker();
    offerCountdown();
  } catch (message) {
    showError(element("picker-error"), message);
  } finally {
    save.textContent = "Kaydet";
    syncSave();
  }
});

listen("view-changed", (event) => render(event.payload));

invoke("get_view").then((view) => {
  render(view);
  if (mobile) {
    element("mobile-version").textContent = "Sürüm " + view.version;
    syncCountdown();
  }
  if (!hasLocation) openPicker(times);
  else offerCountdown();
}).catch((message) => showError(element("error"), message));

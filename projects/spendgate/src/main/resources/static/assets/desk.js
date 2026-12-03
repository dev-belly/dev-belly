const $ = (id) => document.getElementById(id);
const money = new Intl.NumberFormat("zh-CN", { style: "currency", currency: "CNY" });
const dateTime = new Intl.DateTimeFormat("zh-CN", {
  timeZone: "Asia/Shanghai", month: "short", day: "numeric", hour: "2-digit", minute: "2-digit",
});
const labels = { PENDING: "待审批", APPROVED: "已批准", REJECTED: "已驳回", WITHDRAWN: "已撤回", SUBMITTED: "提交申请" };

const state = {
  desk: null, selected: null, period: null, page: 1, status: "ALL",
  requestDraft: null, viewReady: false, overviewLoad: 0, detailLoad: 0,
};
const decisionDrafts = new Map();
const requestForm = $("new-form");
const decisionForm = $("decision-form");
const dialog = $("new-dialog");
const periodDialog = $("period-dialog");
const periodForm = $("period-form");
const statusFilter = $("status-filter");

function isBusy(form) {
  return form.getAttribute("aria-busy") === "true";
}

function element(tag, content, className) {
  const node = document.createElement(tag);
  if (content !== undefined) node.textContent = content;
  if (className) node.className = className;
  return node;
}

function pill(status) {
  const node = element("span", labels[status], "pill");
  node.dataset.status = status;
  return node;
}

function message(id, text = "", isError = false) {
  const node = $(id);
  node.textContent = text;
  node.hidden = !text;
  node.classList.toggle("error", isError);
}

async function api(path, body) {
  const headers = { Accept: "application/json, application/problem+json" };
  if (body) {
    headers["Content-Type"] = "application/json";
    headers[state.desk.csrf.headerName] = state.desk.csrf.token;
  }
  const response = await fetch(path, { method: body ? "POST" : "GET", headers, body: JSON.stringify(body) });
  if (response.status === 401) {
    window.location.assign("/login");
    throw new Error("登录已过期。");
  }
  if (!response.ok) {
    const problem = await response.json().catch(() => ({}));
    const hint = response.status === 403 ? "当前会话无法执行此操作，请刷新工作台。" : "操作失败，请重试。";
    throw new Error(problem.detail || hint, { cause: response.status });
  }
  return response.json();
}

function renderQueue() {
  const { page, requests } = state.desk.overview;
  $("queue-count").textContent = "符合筛选条件 " + page.matching + " 条";
  $("pagination").hidden = page.pages <= 1;
  $("page-number").textContent = "第 " + page.number + " / " + page.pages + " 页";
  $("previous-page").disabled = page.number <= 1;
  $("next-page").disabled = page.number >= page.pages;
  const list = $("request-list");
  const focused = document.activeElement?.dataset.requestId;
  list.replaceChildren();
  if (!requests.length) list.append(element("p", "当前筛选下没有申请。", "empty muted"));
  for (const request of requests) {
    const button = element("button", undefined, "request-row");
    button.type = "button";
    button.dataset.requestId = request.id;
    button.setAttribute("aria-pressed", String(request.id === state.selected));
    const identity = element("span");
    identity.append(element("strong", request.title), element("span", request.requester, "muted"));
    button.append(identity, element("span", money.format(request.cents / 100), "amount"), pill(request.status));
    button.addEventListener("click", () => select(request.id, true));
    list.append(button);
    if (focused === request.id) button.focus({ preventScroll: true });
  }
}

function monthKey(budget) {
  return budget.periodStart.slice(0, 7);
}

function nextMonth(period) {
  const [year, month] = period.split("-").map(Number);
  return month === 12 ? (year + 1) + "-01" : year + "-" + String(month + 1).padStart(2, "0");
}

function renderPeriod() {
  const { employee, overview } = state.desk;
  const { budget, periods, reconciliation } = overview;
  const period = monthKey(budget);
  const select = $("period-select");
  select.replaceChildren(...periods.map((entry) => new Option(
    monthKey(entry) + (entry.closedAt ? " · 已结账" : " · 开放"), monthKey(entry),
  )));
  select.value = period;
  $("period-note").textContent = budget.closedAt
    ? "已结账 · " + dateTime.format(new Date(budget.closedAt)) + " · " + budget.closeNote
    : "开放中 · 本月审批在该额度内扣减";

  $("reviewer-tools").hidden = !employee.reviewer;
  if (!employee.reviewer) return;
  const check = $("reconciliation");
  check.dataset.balanced = reconciliation.balanced;
  check.textContent = reconciliation.balanced
    ? "核对一致 · 已批准 " + money.format(reconciliation.approvedCents / 100)
    : "核对异常 · 审批 " + money.format(reconciliation.approvedCents / 100) +
      "，预算账面 " + money.format(reconciliation.recordedCents / 100) +
      "，事件差异 " + reconciliation.eventMismatches + " 条";
  $("export-csv").hidden = !reconciliation.balanced;
  $("close-period").hidden = Boolean(budget.closedAt);
  $("close-period").textContent = reconciliation.pending
    ? "待处理 " + reconciliation.pending + " 条后可结账" : "结账";
  $("open-period").hidden = !budget.closedAt || periods[0].periodStart !== budget.periodStart;
}

function renderDesk() {
  const { employee, overview, csrf } = state.desk;
  const { periodStart, limitCents, spentCents } = overview.budget;
  const [year, month] = periodStart.split("-");
  $("period").textContent = employee.departmentName + " · " + year + " 年 " + Number(month) + " 月";
  $("identity").textContent = employee.name + " · " + (employee.reviewer ? "审批人" : "申请人");
  $("logout-token").name = csrf.parameterName;
  $("logout-token").value = csrf.token;
  $("available").textContent = money.format((limitCents - spentCents) / 100);
  $("spent").textContent = money.format(spentCents / 100);
  $("limit").textContent = money.format(limitCents / 100);
  $("budget-progress").max = limitCents;
  $("budget-progress").value = spentCents;
  $("queue-title").textContent = employee.reviewer ? "审批队列" : "我的申请";
  $("new-request").hidden = employee.reviewer || Boolean(overview.budget.closedAt);
  for (const id of ["account", "budget", "period-tools", "desk-grid"]) $(id).hidden = false;
  renderPeriod();
}

function renderDetail({ request, events }) {
  const facts = element("div", undefined, "detail-facts");
  facts.append(pill(request.status), element("strong", money.format(request.cents / 100), "amount"));
  const timeline = element("ol", undefined, "timeline");
  for (const entry of events) {
    const item = element("li", entry.actor + " · " + labels[entry.kind] + (entry.note ? " · " + entry.note : ""));
    const time = element("time", dateTime.format(new Date(entry.at)), "muted");
    time.dateTime = entry.at;
    item.append(time);
    timeline.append(item);
  }
  $("request-detail").replaceChildren(
    facts, element("h3", request.title), element("p", request.note, "detail-copy"),
    element("h3", "处理记录"), timeline,
  );
  const reviewer = state.desk.employee.reviewer;
  const budget = state.desk.overview.budget;
  if (request.status !== "PENDING") decisionDrafts.delete(request.id);
  decisionForm.hidden = request.status !== "PENDING" || Boolean(budget.closedAt) ||
    request.periodStart !== budget.periodStart;
  decisionForm.elements.note.value = decisionDrafts.get(request.id) ?? "";
  $("note-label").textContent = reviewer ? "审批意见" : "撤回说明";
  $("approve").hidden = !reviewer;
  $("reject").hidden = !reviewer;
  $("withdraw").hidden = reviewer;
}

async function select(id, scroll = false) {
  state.selected = id;
  const ticket = ++state.detailLoad;
  renderQueue();
  decisionForm.hidden = true;
  message("decision-error");
  const panel = $("request-detail");
  if (!id) {
    panel.replaceChildren(element("p", "选择一条申请查看用途和处理记录。", "muted"));
    return;
  }
  panel.replaceChildren(element("p", "正在加载申请…", "muted"));
  try {
    const detail = await api("/api/requests/" + id);
    if (ticket !== state.detailLoad) return;
    renderDetail(detail);
    if (scroll && window.matchMedia("(max-width: 830px)").matches) $("detail").scrollIntoView({ block: "start" });
  } catch (error) {
    if (ticket === state.detailLoad) panel.replaceChildren(element("p", error.message, "notice error"));
  }
}

function syncActions() {
  const blocked = !state.viewReady;
  const reconciliation = state.desk?.overview.reconciliation;
  $("new-request").disabled = blocked;
  $("open-period").disabled = blocked;
  $("close-period").disabled = blocked || !reconciliation?.balanced || reconciliation.pending > 0;
  const download = $("export-csv");
  if (!blocked && reconciliation?.balanced) {
    download.href = "/api/periods/" + monthKey(state.desk.overview.budget) + "/export.csv";
  } else {
    download.removeAttribute("href");
  }
  for (const button of decisionForm.querySelectorAll("button")) {
    button.disabled = blocked || isBusy(decisionForm);
  }
}

async function refresh(preferredId, feedback = "", feedbackIsError = false) {
  const ticket = ++state.overviewLoad;
  state.detailLoad += 1;
  state.viewReady = false;
  syncActions();
  const params = new URLSearchParams({ page: state.page, size: 8 });
  if (state.period) params.set("period", state.period);
  if (statusFilter.value !== "ALL") params.set("status", statusFilter.value);
  try {
    const desk = await api("/api/desk?" + params);
    if (ticket !== state.overviewLoad) return;
    state.desk = desk;
    state.period = monthKey(desk.overview.budget);
    state.page = desk.overview.page.number;
    state.status = params.get("status") ?? "ALL";
    const requests = desk.overview.requests;
    const previous = preferredId ?? state.selected;
    const selected = requests.find((request) => request.id === previous) ??
      requests.find((request) => request.status === "PENDING") ?? requests[0];
    renderDesk();
    await select(selected?.id);
    if (ticket !== state.overviewLoad) return;
    state.viewReady = true;
    syncActions();
    message("notice", feedback, feedbackIsError);
  } catch (error) {
    if (ticket !== state.overviewLoad) return;
    if (state.desk) {
      state.period = monthKey(state.desk.overview.budget);
      state.page = state.desk.overview.page.number;
      $("period-select").value = state.period;
      statusFilter.value = state.status;
    }
    message("notice", [feedback, "刷新工作台失败。", error.message].filter(Boolean).join(" "), true);
  }
}

function setBusy(form, busy) {
  for (const button of form.querySelectorAll("button")) button.disabled = busy;
  for (const field of form.querySelectorAll("input, textarea")) field.readOnly = busy;
  form.setAttribute("aria-busy", String(busy));
  syncActions();
}

decisionForm.elements.note.addEventListener("input", (event) => {
  if (state.selected && event.target.value) decisionDrafts.set(state.selected, event.target.value);
  else decisionDrafts.delete(state.selected);
});

statusFilter.addEventListener("change", () => {
  state.page = 1;
  refresh();
});
$("period-select").addEventListener("change", (event) => {
  state.period = event.target.value;
  state.page = 1;
  state.selected = null;
  statusFilter.value = "ALL";
  refresh();
});
$("previous-page").addEventListener("click", () => {
  state.page = Math.max(1, state.desk.overview.page.number - 1);
  refresh();
});
$("next-page").addEventListener("click", () => {
  state.page = state.desk.overview.page.number + 1;
  refresh();
});
$("refresh").addEventListener("click", () => refresh());
$("new-request").addEventListener("click", () => {
  if (!state.viewReady) return;
  requestForm.reset();
  state.requestDraft = { submissionKey: crypto.randomUUID(), period: monthKey(state.desk.overview.budget) };
  message("submission-error");
  dialog.showModal();
});
$("close-dialog").addEventListener("click", () => dialog.close());
dialog.addEventListener("cancel", (event) => {
  if (isBusy(requestForm)) event.preventDefault();
});

requestForm.addEventListener("submit", async (event) => {
  event.preventDefault();
  if (isBusy(requestForm) || !state.viewReady) return;
  const fields = Object.fromEntries(new FormData(requestForm));
  setBusy(requestForm, true);
  message("submission-error");
  try {
    const request = await api("/api/requests", { ...state.requestDraft, ...fields });
    dialog.close();
    statusFilter.value = "ALL";
    state.page = 1;
    await refresh(request.id, "申请已提交。");
  } catch (error) {
    message("submission-error", error.message, true);
  } finally {
    setBusy(requestForm, false);
  }
});

decisionForm.addEventListener("submit", async (event) => {
  event.preventDefault();
  if (isBusy(decisionForm) || !state.viewReady) return;
  const id = state.selected;
  const outcome = event.submitter?.value;
  if (!id || !outcome) return;
  const note = new FormData(decisionForm).get("note");
  setBusy(decisionForm, true);
  message("decision-error");
  try {
    if (outcome === "WITHDRAWN") {
      await api("/api/requests/" + id + "/withdraw", { note });
    } else {
      await api("/api/requests/" + id + "/decision", { outcome, note });
    }
    decisionDrafts.delete(id);
    await refresh(state.selected, "申请" + labels[outcome] + "。");
  } catch (error) {
    if (error.cause === 409) {
      await refresh(state.selected, error.message, true);
    } else {
      message("decision-error", error.message, true);
    }
  } finally {
    setBusy(decisionForm, false);
  }
});

function showPeriodDialog(mode) {
  if (!state.viewReady) return;
  const closing = mode === "close";
  const title = closing ? "确认本月结账" : "开启下一预算期";
  periodForm.reset();
  periodDialog.dataset.mode = mode;
  const currentPeriod = monthKey(state.desk.overview.budget);
  periodDialog.dataset.period = closing ? currentPeriod : nextMonth(currentPeriod);
  $("period-dialog-title").textContent = title;
  $("period-dialog-context").textContent = state.desk.employee.departmentName + " · " + periodDialog.dataset.period;
  $("period-submit").textContent = closing ? "确认结账" : "开启预算期";
  $("close-note-field").hidden = !closing;
  $("new-limit-field").hidden = closing;
  periodForm.elements.note.disabled = !closing;
  periodForm.elements.limit.disabled = closing;
  message("period-error");
  periodDialog.showModal();
}

$("close-period").addEventListener("click", () => showPeriodDialog("close"));
$("open-period").addEventListener("click", () => showPeriodDialog("open"));
$("period-cancel").addEventListener("click", () => periodDialog.close());
periodDialog.addEventListener("cancel", (event) => {
  if (isBusy(periodForm)) event.preventDefault();
});
periodForm.addEventListener("submit", async (event) => {
  event.preventDefault();
  if (isBusy(periodForm) || !state.viewReady) return;
  const { mode, period } = periodDialog.dataset;
  const payload = Object.fromEntries(new FormData(periodForm));
  setBusy(periodForm, true);
  message("period-error");
  try {
    const budget = mode === "close"
      ? await api("/api/periods/" + period + "/close", payload)
      : await api("/api/periods", { period, ...payload });
    state.period = monthKey(budget);
    state.selected = null;
    state.page = 1;
    statusFilter.value = "ALL";
    periodDialog.close();
    await refresh(undefined, mode === "close" ? "该预算期已结账。" : "下一预算期已开启。");
  } catch (error) {
    message("period-error", error.message, true);
  } finally {
    setBusy(periodForm, false);
  }
});

refresh();

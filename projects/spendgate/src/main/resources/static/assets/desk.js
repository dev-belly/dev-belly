const $ = (id) => document.getElementById(id);
const money = new Intl.NumberFormat("zh-CN", { style: "currency", currency: "CNY" });
const dateTime = new Intl.DateTimeFormat("zh-CN", {
  timeZone: "Asia/Shanghai", month: "short", day: "numeric", hour: "2-digit", minute: "2-digit",
});
const labels = { PENDING: "待审批", APPROVED: "已批准", REJECTED: "已驳回", SUBMITTED: "提交申请" };

const state = { desk: null, selected: null, draftKey: null, overviewLoad: 0, detailLoad: 0 };
const requestForm = $("new-form");
const decisionForm = $("decision-form");
const dialog = $("new-dialog");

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
  const { counts, requests } = state.desk.overview;
  const count = counts.pending + counts.approved + counts.rejected;
  const filter = $("status-filter").value;
  const shown = requests.filter((request) => filter === "ALL" || request.status === filter);
  $("queue-count").textContent = "显示 " + shown.length + " 条，共 " + count + " 条" +
    (count > requests.length ? " · 筛选范围为最近 100 条" : "");
  const list = $("request-list");
  const focused = document.activeElement?.dataset.requestId;
  list.replaceChildren();
  if (!shown.length) list.append(element("p", "当前筛选下没有申请。", "empty muted"));
  for (const request of shown) {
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
  $("new-request").hidden = employee.reviewer;
  for (const id of ["account", "budget", "desk-grid"]) $(id).hidden = false;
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
  decisionForm.hidden = !(request.status === "PENDING" && state.desk.employee.reviewer);
}

async function select(id, scroll = false) {
  state.selected = id;
  const ticket = ++state.detailLoad;
  renderQueue();
  decisionForm.hidden = true;
  decisionForm.reset();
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

async function refresh(preferredId) {
  const ticket = ++state.overviewLoad;
  try {
    const desk = await api("/api/desk");
    if (ticket !== state.overviewLoad) return;
    state.desk = desk;
    const requests = desk.overview.requests;
    const previous = preferredId ?? state.selected;
    const selected = requests.find((request) => request.id === previous) ??
      requests.find((request) => request.status === "PENDING") ?? requests[0];
    renderDesk();
    await select(selected?.id);
    if (ticket === state.overviewLoad) message("notice");
  } catch (error) {
    if (ticket === state.overviewLoad) message("notice", error.message, true);
  }
}

function setBusy(form, busy) {
  for (const control of form.elements) control.disabled = busy;
  form.setAttribute("aria-busy", String(busy));
}

$("status-filter").addEventListener("change", renderQueue);
$("refresh").addEventListener("click", () => refresh());
$("new-request").addEventListener("click", () => {
  requestForm.reset();
  state.draftKey = crypto.randomUUID();
  message("submission-error");
  dialog.showModal();
});
$("close-dialog").addEventListener("click", () => dialog.close());
dialog.addEventListener("cancel", (event) => {
  if (requestForm.getAttribute("aria-busy") === "true") event.preventDefault();
});

requestForm.addEventListener("submit", async (event) => {
  event.preventDefault();
  const fields = Object.fromEntries(new FormData(requestForm));
  setBusy(requestForm, true);
  message("submission-error");
  try {
    const request = await api("/api/requests", { submissionKey: state.draftKey, ...fields });
    dialog.close();
    $("status-filter").value = "ALL";
    await refresh(request.id);
  } catch (error) {
    message("submission-error", error.message, true);
  } finally {
    setBusy(requestForm, false);
  }
});

decisionForm.addEventListener("submit", async (event) => {
  event.preventDefault();
  const id = state.selected;
  const outcome = event.submitter?.value;
  if (!outcome) return;
  const note = new FormData(decisionForm).get("note");
  setBusy(decisionForm, true);
  message("decision-error");
  try {
    await api("/api/requests/" + id + "/decision", { outcome, note });
    await refresh(state.selected);
  } catch (error) {
    if (error.cause === 409) {
      await refresh(state.selected);
      message("notice", error.message, true);
    } else {
      message("decision-error", error.message, true);
    }
  } finally {
    setBusy(decisionForm, false);
  }
});

refresh();

import asyncio
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory

from playwright.async_api import async_playwright, expect


BASE = os.environ.get("SPENDGATE_BROWSER_URL", "http://127.0.0.1:8080").rstrip("/")
PASSWORD = os.environ.get("SPENDGATE_DEMO_PASSWORD", "spendgate-local")
TITLE = "\u00a0超额预算申请\u202f"
NOTE = "已记录价格构成，待核对本月额度。"


async def login(page, username, name):
    await page.goto(BASE + "/login")
    await page.get_by_label("账号").fill(username)
    await page.get_by_label("密码").fill(PASSWORD)
    await page.get_by_role("button", name="登录", exact=True).click()
    await expect(page.locator("#identity")).to_contain_text(name)


async def verify_browser(browser):
    page = await browser.new_page(viewport={"width": 1320, "height": 930}, locale="zh-CN")
    findings = []
    page.on("pageerror", lambda error: findings.append(f"Page error: {error}"))

    async def check(label, assertion):
        try:
            await assertion
        except AssertionError:
            findings.append(label)

    await login(page, "lin", "林宇")
    await page.get_by_role("button", name="新建申请").click()
    await page.get_by_label("申请标题").fill(TITLE)
    await page.get_by_label("申请金额（人民币）").fill("29999.99")
    await page.get_by_label("用途说明").fill("用于验证余额不足和审批意见的保留。")
    await page.get_by_role("button", name="提交申请").click()
    await expect(page.get_by_role("heading", name="超额预算申请")).to_be_visible()
    await page.get_by_role("button", name="退出").click()
    await page.wait_for_url("**/login?logout")
    await login(page, "mei", "梅青")

    row = page.get_by_role("button", name="超额预算申请")
    request_id = await row.get_attribute("data-request-id")
    note = page.get_by_label("审批意见")
    await row.click()
    await note.fill(NOTE)
    async with page.expect_response(lambda response: response.url.endswith("/api/requests/" + request_id)):
        await page.get_by_role("button", name="刷新").click()
    await expect(note).to_be_visible()
    await check("Refreshing the queue cleared the decision draft.", expect(note).to_have_value(NOTE, timeout=1000))

    await note.fill(NOTE)
    await page.get_by_role("button", name="批准", exact=True).click()
    await expect(page.get_by_role("status")).to_contain_text("部门可用额度不足")
    await check("An insufficient-budget response cleared the draft.", expect(note).to_have_value(NOTE, timeout=1000))
    await note.fill(NOTE)

    await page.route("**/api/desk?*", lambda route: route.fulfill(
        status=503, json={"detail": "测试中模拟工作台读取失败。"},
    ), times=1)
    await page.get_by_role("button", name="驳回", exact=True).click()
    await check("A saved decision hid the failed refresh.", expect(page.get_by_role("status")).to_contain_text(
        "申请已驳回。", timeout=1000,
    ))
    await check("The status omitted the read failure.",
                expect(page.get_by_role("status")).to_contain_text("刷新工作台失败", timeout=1000))
    await check("The stale decision remained actionable.",
                expect(page.get_by_role("button", name="批准", exact=True)).to_be_disabled(timeout=1000))

    await page.get_by_role("button", name="刷新").click()
    await row.click()
    await expect(page.get_by_text("梅青 · 已驳回 · " + NOTE)).to_be_visible()
    for title in ("设计工具团队席位", "接口联调测试设备"):
        await page.get_by_role("button", name=title).click()
        await note.fill("演示数据已完成核查。")
        await page.get_by_role("button", name="驳回", exact=True).click()
        await expect(page.locator("#decision-form")).to_be_hidden()
        await expect(page.get_by_text("梅青 · 已驳回 · 演示数据已完成核查。")).to_be_visible()

    await page.get_by_role("button", name="结账", exact=True).click()
    await page.get_by_label("结账说明").fill("N" * 220)
    await page.get_by_role("button", name="确认结账").click()
    await expect(page.locator("#period-note")).to_contain_text("已结账")
    await page.get_by_role("button", name="开启下月").click()
    await page.get_by_label("预算上限（人民币）").fill("10000.00")
    await page.get_by_role("button", name="开启预算期", exact=True).click()
    period = page.get_by_label("预算期", exact=True)
    await expect(period).to_have_value("2027-01")
    empty_export = await page.request.get(BASE + "/api/periods/2027-01/export.csv")
    if not empty_export.ok:
        raise AssertionError(f"Empty-month CSV responded with {empty_export.status}")

    requested = asyncio.Event()
    release = asyncio.Event()

    async def pause_budget_read(route):
        requested.set()
        await release.wait()
        await route.continue_()

    await page.route("**/api/desk?*period=2026-12*", pause_budget_read, times=1)
    try:
        await period.select_option("2026-12")
        await asyncio.wait_for(requested.wait(), timeout=5)
        await check("While a different month loaded, the previous month's close action stayed enabled.",
                    expect(page.get_by_role("button", name="结账", exact=True)).to_be_disabled(timeout=1000))
    finally:
        release.set()
    await expect(page.locator("#period-note")).to_contain_text("已结账")
    await page.set_viewport_size({"width": 390, "height": 844})
    if not await page.evaluate("document.documentElement.scrollWidth <= innerWidth"):
        findings.append("The long close note caused horizontal overflow at 390 pixels.")

    exported = await page.request.get(BASE + "/api/periods/2026-12/export.csv")
    if not exported.ok:
        raise AssertionError(f"Monthly CSV responded with {exported.status}")
    return findings, await exported.body(), await empty_export.body()


def verify_export(raw, totals):
    datagate = Path(__file__).resolve().parents[2] / "datagate"
    with TemporaryDirectory() as directory:
        root = Path(directory)
        candidate = root / "engineering.csv"
        candidate.write_bytes(raw)
        control = root / "control.json"
        control.write_text(json.dumps({
            "version": 1, "dataset": "spendgate_monthly", "candidate_sha256": hashlib.sha256(raw).hexdigest(),
            "totals": totals,
        }), encoding="utf-8")
        release = root / "engineering.zip"
        check = subprocess.run([
            sys.executable, "-m", "datagate", "--contract", "examples/spendgate-export.toml",
            "--control", control, "--release", release, candidate,
        ], cwd=datagate, capture_output=True, check=False)
        if check.returncode != 0:
            raise AssertionError(f"Actual CSV failed DataGate (exit {check.returncode}): {check.stdout.decode()}")
        subprocess.run([sys.executable, "-m", "datagate", "verify", release], cwd=datagate, check=True)


async def main():
    async with async_playwright() as playwright:
        binary = os.environ.get("SPENDGATE_CHROMIUM")
        args = ["--disable-gpu", "--no-zygote", "--single-process"] if binary else []
        browser = await playwright.chromium.launch(executable_path=binary, args=args)
        try:
            failures, exported, empty_export = await verify_browser(browser)
        finally:
            await browser.close()
    verify_export(exported, [{"group": "Engineering", "rows": 5, "amount": "6400.00"}])
    verify_export(empty_export, [])
    if failures:
        raise AssertionError("\n".join(failures))
    print("Browser and exported CSV checks passed.")


if __name__ == "__main__":
    asyncio.run(main())

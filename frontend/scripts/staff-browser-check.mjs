import { randomInt } from "node:crypto";
import { spawn } from "node:child_process";
import assert from "node:assert/strict";
import { setTimeout as sleep } from "node:timers/promises";
import { pathToFileURL } from "node:url";

const playwrightPath = process.env.STAFF_BROWSER_PLAYWRIGHT;
const { chromium } = await import(playwrightPath ? pathToFileURL(playwrightPath).href : "playwright");
const address = "http://127.0.0.1:3000";
const server = spawn(process.execPath, ["node_modules/vite/bin/vite.js", "--mode", "staff"], { stdio: "inherit" });
let browser;

try {
  const deadline = Date.now() + 30_000;
  while (!await fetch(address).then(response => response.ok, () => false)) {
    if (server.exitCode !== null || Date.now() > deadline) throw new Error("Vite did not become ready");
    await sleep(500);
  }

  browser = await chromium.launch({ channel: "chrome" });
  const page = await browser.newPage();
  await page.goto(address);
  await page.getByLabel("Username").fill("demo-nurse");
  await page.getByLabel("Password").fill(process.env.DEMO_NURSE_PASSWORD);
  await page.getByRole("button", { name: "Sign in", exact: true }).click();

  const hospital = `DEMO-HOSP-${String(randomInt(1_000_000)).padStart(6, "0")}`;
  const government = `DEMO-GOV-${String(randomInt(100_000_000)).padStart(8, "0")}`;
  await page.getByLabel("First name", { exact: true }).fill("Demo");
  await page.getByLabel("Last name", { exact: true }).fill("Browserverification");
  await page.getByLabel("Date of birth").fill("1980-04-07");
  await page.getByLabel("Hospital patient number", { exact: true }).fill(hospital);
  await page.getByLabel("Government ID", { exact: true }).fill(government);
  await page.getByRole("button", { name: "Register patient", exact: true }).click();
  await page.getByLabel("Search by name or patient number").fill(hospital);
  await page.getByRole("button", { name: "Search", exact: true }).click();
  await page.getByRole("button", { name: new RegExp(hospital) }).click();
  await page.getByRole("button", { name: "New treatment sheet" }).click();

  const heading = page.getByRole("heading", { name: "Treatment sheet", exact: true });
  await heading.waitFor();
  await page.getByLabel("Status", { exact: true }).selectOption("IN_PROGRESS");
  await page.getByLabel("Actual start", { exact: true }).fill("2026-07-08T08:15");
  await page.getByLabel("Pre-treatment weight (kg)").fill("74.5");
  await page.getByRole("button", { name: "Save treatment sheet" }).click();
  await page.getByLabel("Status", { exact: true }).locator("option[value='COMPLETED']").waitFor({ state: "attached" });
  await page.getByLabel("Status", { exact: true }).selectOption("COMPLETED");
  await page.getByLabel("Actual end", { exact: true }).fill("2026-07-08T12:15");
  await page.getByLabel("Notes", { exact: true }).fill("Synthetic browser observation");
  await page.getByRole("button", { name: "Save treatment sheet" }).click();
  await page.getByRole("button", { name: "Sign & lock" }).click();
  await page.getByRole("button", { name: "Confirm signature" }).click();

  await page.getByText(/Signed and locked by Demo Nurse/).waitFor();
  assert.equal(await page.getByLabel("Notes", { exact: true }).inputValue(), "Synthetic browser observation");
  assert.ok(await page.getByLabel("Notes", { exact: true }).isDisabled());
  await page.getByRole("button", { name: "Sign out" }).click();
  await page.getByRole("heading", { name: "Staff sign-in" }).waitFor();
  console.log("Chrome staff workflow passed through Gateway.");
} finally {
  try {
    await browser?.close();
  } finally {
    server.kill();
  }
}

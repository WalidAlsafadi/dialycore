import { randomInt, randomUUID } from "node:crypto";
import { spawn } from "node:child_process";
import assert from "node:assert/strict";
import { setTimeout as sleep } from "node:timers/promises";
import { pathToFileURL } from "node:url";

const playwrightPath = process.env.STAFF_BROWSER_PLAYWRIGHT;
const { chromium } = await import(playwrightPath ? pathToFileURL(playwrightPath).href : "playwright");
// STAFF_BROWSER_URL targets an already served build; otherwise a Vite dev server is started.
const address = process.env.STAFF_BROWSER_URL ?? "http://127.0.0.1:3000";
const server = process.env.STAFF_BROWSER_URL ? null
  : spawn(process.execPath, ["node_modules/vite/bin/vite.js", "--mode", "staff"], { stdio: "inherit" });
let browser;

async function call(path, body, token) {
  const headers = { "Content-Type": "application/json", "Idempotency-Key": randomUUID() };
  if (token) headers.Authorization = `Bearer ${token}`;
  const response = await fetch(`${address}/api${path}`, {
    method: body === undefined ? "GET" : "POST", headers, body: body && JSON.stringify(body),
  });
  return { status: response.status, data: await response.json().catch(() => null) };
}

async function signIn(role) {
  const reply = await call("/identity/login", {
    username: `demo-${role}`, password: process.env[`DEMO_${role.toUpperCase()}_PASSWORD`], deviceLabel: "browser check",
  });
  assert.equal(reply.status, 200, `demo-${role} could not sign in`);
  return reply.data.accessToken;
}

/**
 * A deployment with the Orders service refuses to start a treatment without an issued prescription, so the
 * physician issues one and the nurse acknowledges it. Returns false where Orders is not deployed.
 */
async function prescribe(hospital) {
  const nurse = await signIn("nurse");
  const [patient] = (await call(`/patients?search=${hospital}`, undefined, nurse)).data;
  const probe = await call(`/prescriptions?patientId=${patient.patientId}`, undefined, nurse);
  if (probe.status === 404) return false;
  assert.equal(probe.status, 200, "The Orders service is deployed but did not answer");
  const physician = await signIn("physician");
  const draft = await call("/prescriptions", { patientId: patient.patientId, settings: { frequencyPerWeek: 3 } }, physician);
  assert.equal(draft.status, 201, "The prescription draft was not created");
  const version = `/prescriptions/${draft.data.versionId}`;
  assert.ok((await call(`${version}/issue`, {}, physician)).status < 300, "The prescription was not issued");
  assert.ok((await call(`${version}/acknowledgments`, {}, nurse)).status < 300, "The acknowledgment failed");
  return true;
}

try {
  const deadline = Date.now() + 30_000;
  while (!await fetch(address).then(response => response.ok, () => false)) {
    if ((server && server.exitCode !== null) || Date.now() > deadline) throw new Error("The frontend did not become ready");
    await sleep(500);
  }

  browser = await chromium.launch({ channel: "chrome" });
  const page = await browser.newPage();
  await page.goto(address);
  await page.getByLabel("Username").fill("demo-nurse");
  await page.getByLabel("Password", { exact: true }).fill(process.env.DEMO_NURSE_PASSWORD);
  await page.getByRole("button", { name: "Sign In", exact: true }).click();
  await page.getByRole("link", { name: "Patients", exact: true }).click();
  await page.getByRole("button", { name: "Add Patient" }).click();

  const hospital = `DEMO-HOSP-${String(randomInt(1_000_000)).padStart(6, "0")}`;
  const government = `DEMO-GOV-${String(randomInt(100_000_000)).padStart(8, "0")}`;
  await page.getByLabel("First name", { exact: true }).fill("Demo");
  await page.getByLabel("Last name", { exact: true }).fill("Browserverification");
  await page.getByLabel("Date of birth").fill("1980-04-07");
  await page.getByLabel("Hospital patient number", { exact: true }).fill(hospital);
  await page.getByLabel("Government ID", { exact: true }).fill(government);
  await page.getByRole("button", { name: "Save Patient", exact: true }).click();
  await page.getByText("Patient registered.").waitFor();
  await page.getByRole("button", { name: "Back to patients" }).click();
  await page.getByLabel("Search by name or patient number").fill(hospital);
  await page.getByRole("button", { name: `Details of ${hospital}` }).click();
  const prescribed = await prescribe(hospital);
  await page.getByRole("button", { name: "Dialysis Record", exact: true }).click();
  await page.getByRole("button", { name: "New treatment sheet" }).click();

  const heading = page.getByRole("heading", { name: "Treatment sheet", exact: true });
  await heading.waitFor();
  await page.getByLabel("Status", { exact: true }).selectOption("IN_PROGRESS");
  await page.getByLabel("Actual start", { exact: true }).fill("2026-07-08T08:15");
  await page.getByLabel("Pre-treatment weight (kg)").fill("74.5");
  if (prescribed) {
    await page.getByRole("button", { name: "Save treatment sheet" }).click();
    await page.getByText("An issued prescription version is required").waitFor();
    await page.getByLabel("Prescription version for starting").selectOption({ index: 1 });
  }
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
  await page.getByRole("button", { name: "Account menu" }).click();
  await page.getByRole("button", { name: "Sign out" }).click();
  await page.getByRole("heading", { name: "Welcome back" }).waitFor();
  console.log(`Chrome staff workflow passed through Gateway (${prescribed ? "with" : "without"} a prescription).`);
} finally {
  try {
    await browser?.close();
  } finally {
    server?.kill();
  }
}

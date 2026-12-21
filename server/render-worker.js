"use strict";

require("dotenv").config();
const { Pool } = require("pg");
const fs = require("node:fs");
const path = require("node:path");
const { spawn, execFile } = require("node:child_process");
const { promisify } = require("node:util");
const execFileAsync = promisify(execFile);

const pool = new Pool({
  connectionString: process.env.DATABASE_URL,
  ssl: process.env.DATABASE_SSL === "true" ? { rejectUnauthorized: true } : undefined,
  max: 3
});
const adb = process.env.ADB || "/opt/android-sdk/platform-tools/adb";
const packageId = "com.kinetic.app";
const renderRoot = path.join(process.env.CLOUD_STORAGE_DIR || "/opt/kinetic/cloud", "renders");
const pollMs = Number(process.env.RENDER_POLL_MS || 2000);
const maxJobMs = Number(process.env.RENDER_MAX_JOB_MS || 6 * 60 * 60 * 1000);
fs.mkdirSync(renderRoot, { recursive: true });

async function command(args, options = {}) {
  return execFileAsync(adb, args, { timeout: options.timeout || 30000, maxBuffer: 8 * 1024 * 1024 });
}
async function readProgress(jobId) {
  try {
    const { stdout } = await command(["exec-out", "run-as", packageId, "cat", "cache/cloud-renders/" + jobId + ".progress.json"]);
    return JSON.parse(stdout);
  } catch { return null; }
}
function pullOutput(jobId, destination) {
  return new Promise((resolve, reject) => {
    const child = spawn(adb, ["exec-out", "run-as", packageId, "cat", "cache/cloud-renders/" + jobId + ".mp4"]);
    const output = fs.createWriteStream(destination);
    child.stdout.pipe(output);
    child.once("error", reject);
    child.once("close", code => code === 0 ? resolve() : reject(new Error("Could not retrieve rendered MP4 from Android worker (adb exit " + code + ").")));
    output.once("error", reject);
  });
}
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function claimJob() {
  const client = await pool.connect();
  try {
    await client.query("BEGIN");
    const found = await client.query(
      "SELECT r.id,r.user_id,r.project_id,r.settings,cp.storage_key FROM render_jobs r JOIN cloud_projects cp ON cp.id=r.project_id AND cp.user_id=r.user_id WHERE r.status='queued' AND cp.blocked_at IS NULL ORDER BY r.created_at LIMIT 1 FOR UPDATE OF r SKIP LOCKED"
    );
    if (!found.rowCount) { await client.query("COMMIT"); return null; }
    const job = found.rows[0];
    await client.query("UPDATE render_jobs SET status='processing',progress=0,started_at=NOW(),error=NULL WHERE id=$1", [job.id]);
    await client.query("COMMIT");
    return job;
  } catch (e) { await client.query("ROLLBACK"); throw e; }
  finally { client.release(); }
}
async function setProgress(id, progress) {
  await pool.query("UPDATE render_jobs SET progress=$2 WHERE id=$1 AND status='processing'", [id, Math.max(0, Math.min(1, Number(progress) || 0))]);
}
async function finishFailed(id, error) {
  await pool.query("UPDATE render_jobs SET status='failed',error=$2,finished_at=NOW() WHERE id=$1 AND status='processing'", [id, String(error).slice(0, 2000)]);
}
async function runJob(job) {
  const id = job.id;
  const packageName = "kinetic-cloud-" + id + ".kpkg";
  const remotePackage = "/data/local/tmp/" + packageName;
  const appPackagePath = "cache/cloud-input/" + packageName;
  const outputDir = path.join(renderRoot, job.user_id);
  const outputPath = path.join(outputDir, id + ".mp4");
  const partialPath = outputPath + ".partial";
  fs.mkdirSync(outputDir, { recursive: true });
  try {
    if (!fs.existsSync(job.storage_key)) throw new Error("Cloud project package is missing from storage.");
    const settings = job.settings && typeof job.settings === "object" ? job.settings : {};
    const { width = 1920, height = 1080, fps = 30 } = settings;
    if (!Number.isInteger(width) || !Number.isInteger(height) || width < 2 || height < 2 || width > 3840 || height > 2160 || !Number.isInteger(fps) || ![24,25,30,50,60].includes(fps)) {
      throw new Error("Unsupported cloud export settings.");
    }
    await command(["shell", "am", "force-stop", packageId]).catch(() => {});
    await command(["push", job.storage_key, remotePackage], { timeout: 10 * 60 * 1000 });
    // Stage through adb-accessible storage, then copy into the app sandbox.
    // This avoids depending on /sdcard/Android being mounted on headless emulators.
    await command(["shell", "run-as", packageId, "mkdir", "-p", "cache/cloud-input"]);
    await command(["shell", "run-as", packageId, "cp", remotePackage, appPackagePath]);
    const encoded = Buffer.from(JSON.stringify(settings)).toString("base64");
    await command(["shell", "am", "start", "-W", "-n", packageId + "/.export.CloudRenderActivity",
      "--es", "jobId", id, "--es", "projectId", job.project_id, "--es", "packageName", packageName, "--es", "settings", encoded], { timeout: 60000 });

    const started = Date.now();
    let finalProgress = null;
    while (Date.now() - started < maxJobMs) {
      await sleep(pollMs);
      const p = await readProgress(id);
      if (!p) continue;
      if (p.status === "failed") throw new Error(p.error || "Android renderer failed.");
      if (p.status === "complete") { finalProgress = p; break; }
      if (p.status === "processing") await setProgress(id, p.progress);
    }
    if (!finalProgress) throw new Error("Cloud render exceeded the maximum job duration.");
    await pullOutput(id, partialPath);
    const stat = fs.statSync(partialPath);
    if (!stat.size) throw new Error("Cloud renderer returned an empty MP4.");
    fs.renameSync(partialPath, outputPath);
    await pool.query("UPDATE render_jobs SET status='complete',progress=1,output_key=$2,error=NULL,finished_at=NOW() WHERE id=$1", [id, outputPath]);
    console.log("[render] completed", id, stat.size, "bytes");
  } catch (e) {
    if (fs.existsSync(partialPath)) fs.unlinkSync(partialPath);
    await finishFailed(id, e.message || e);
    console.error("[render] failed", id, e);
  } finally {
    await command(["shell", "rm", "-f", remotePackage]).catch(() => {});
    await command(["shell", "run-as", packageId, "rm", "-f", appPackagePath]).catch(() => {});
    await command(["shell", "run-as", packageId, "rm", "-f",
      "cache/cloud-renders/" + id + ".mp4",
      "cache/cloud-renders/" + id + ".progress.json"]).catch(() => {});
  }
}
async function main() {
  console.log("[render] Kinetic Android render worker online");
  await command(["get-state"]);
  // A restarted singleton worker owns the emulator exclusively. Requeue any interrupted job.
  await command(["shell", "am", "force-stop", packageId]).catch(() => {});
  await pool.query("UPDATE render_jobs SET status='queued',progress=0,started_at=NULL,error=NULL WHERE status='processing'");
  for (;;) {
    try {
      const job = await claimJob();
      if (job) await runJob(job);
      else await sleep(3000);
    } catch (e) {
      console.error("[render] worker loop error", e);
      await sleep(5000);
    }
  }
}
main().catch(e => { console.error(e); process.exit(1); });
process.on("SIGTERM", async () => { await pool.end(); process.exit(0); });
process.on("SIGINT", async () => { await pool.end(); process.exit(0); });

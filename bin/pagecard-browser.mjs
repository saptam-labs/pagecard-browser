#!/usr/bin/env node
// One entry point for this repository.
// Usage: npx -y github:saptam-labs/pagecard-browser sightsmith [args...]
// The desktop agent is Python, so this launcher finds Python 3 and hands over.
import { spawn } from "node:child_process";
import path from "node:path";
import { fileURLToPath } from "node:url";

const HERE = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(HERE, "..");

const COMMANDS = {
  sightsmith: { file: "sightsmith/sightsmith.py", runtime: "python" },
};

const argv = process.argv.slice(2);
const first = argv[0];

function usage(stream, code) {
  stream.write(
    "Usage: npx -y github:saptam-labs/pagecard-browser <command> [args...]\n\n" +
      "Commands:\n" +
      Object.entries(COMMANDS)
        .map(([name, c]) => `  ${name.padEnd(12)} ${c.file} (needs Python 3.9 or newer)`)
        .join("\n") +
      "\n\nExample:\n  npx -y github:saptam-labs/pagecard-browser sightsmith doctor\n\n" +
      "The Android app is not a command: it ships as an APK built by GitHub Actions.\n" +
      "Download it from the newest green android run under Actions, artifact sightsmith-debug-apk.\n"
  );
  process.exit(code);
}

if (!first || first === "-h" || first === "--help" || first === "help") usage(process.stderr, first ? 0 : 1);
if (first === "--version" || first === "-v") {
  process.stderr.write("pagecard-browser\n");
  process.exit(0);
}

const entry = COMMANDS[first];
if (!entry) {
  process.stderr.write(`Unknown command: ${first}\n\n`);
  usage(process.stderr, 1);
}

const python = process.env.PYTHON || "python3";
const child = spawn(python, [path.join(ROOT, entry.file), ...argv.slice(1)], { stdio: "inherit" });

for (const signal of ["SIGINT", "SIGTERM", "SIGHUP"]) {
  process.on(signal, () => {
    try { child.kill(signal); } catch {}
  });
}
child.on("error", (err) => {
  if (err.code === "ENOENT") {
    process.stderr.write(
      `Python 3 was not found as "${python}". This command runs a Python program, so install Python 3.9 or newer first, or set PYTHON to the interpreter to use.\n`
    );
    process.exit(127);
  }
  process.stderr.write(`Could not start sightsmith: ${err.message}\n`);
  process.exit(1);
});
child.on("exit", (code, signal) => {
  if (signal) process.kill(process.pid, signal);
  process.exit(code === null ? 1 : code);
});
